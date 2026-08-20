package dev.skull.debug;

import dev.skull.SkullMod;
import dev.skull.variant.SkullVariant;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.BreakDoorGoal;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.EnumMap;
import java.util.Map;

/** Spawns a batch of zombies through the real spawn path and reports what SKULL did to them. */
public final class SelfTest {

    private static final int SAMPLE = 24;

    private SelfTest() {
    }

    public static void register() {
        if (System.getenv("SKULL_SELFTEST") == null) {
            return;
        }
        SkullMod.LOG.info("[SKULL] self test armed");
        ServerTickEvents.END_SERVER_TICK.register(new Runner());
    }

    /**
     * Asks each hostile type directly whether it would be allowed to spawn naturally here.
     * Watching the world and counting skeletons cannot tell a mixin that is not applying
     * from one that is applying to the wrong spawn reason.
     */
    private static void probeSpawnBlocking(ServerLevel level, BlockPos pos) {
        SkullMod.LOG.info("[SKULL] ==== natural spawn gate ====");
        for (net.minecraft.world.entity.EntityType<?> type : new net.minecraft.world.entity.EntityType<?>[]{
                EntityTypes.SKELETON, EntityTypes.CREEPER, EntityTypes.SPIDER,
                EntityTypes.WITCH, EntityTypes.ENDERMAN, EntityTypes.ZOMBIE}) {
            net.minecraft.world.entity.Entity created =
                    type.create(level, EntitySpawnReason.NATURAL);
            if (!(created instanceof net.minecraft.world.entity.Mob mob)) {
                continue;
            }
            mob.snapTo(pos.getX() + 0.5D, (double) pos.getY(), pos.getZ() + 0.5D, 0.0F, 0.0F);
            // Reporting only the full check cannot tell SKULL blocking a spawn from
            // vanilla refusing it for light or footing, so both are shown.
            boolean refusedBySkull = dev.skull.spawn.SpawnPolicy.shouldRefuse(
                    mob, level, EntitySpawnReason.NATURAL);
            boolean allowed = mob.checkSpawnRules(level, EntitySpawnReason.NATURAL);
            SkullMod.LOG.info("[SKULL] {} refusedBySkull={} fullCheckAllows={}",
                    net.minecraft.world.entity.EntityType.getKey(type), refusedBySkull, allowed);
            mob.discard();
        }
        SkullMod.LOG.info("[SKULL] ============================");
    }

    /** Ages a portion artificially and checks it passes through the stages in order. */
    private static void probeFoodExpiry(ServerLevel level) {
        SkullMod.LOG.info("[SKULL] ==== food expiry ====");
        int bucket = dev.skull.SkullConfig.foodStampBucketTicks;
        int spoil = dev.skull.SkullConfig.foodSpoilTicks;
        long now = level.getGameTime();

        for (double life : new double[]{0.0, 0.4, 0.7, 1.1}) {
            ItemStack meal = new ItemStack(net.minecraft.world.item.Items.COOKED_BEEF);
            int stamp = (int) ((now - (long) (spoil * life)) / bucket);
            net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA,
                    meal, tag -> tag.putInt("skull_stamped", stamp));
            dev.skull.food.Freshness.updateLabel(meal, level);
            var lore = meal.get(DataComponents.LORE);
            SkullMod.LOG.info("[SKULL] age={} of spoil -> {} lore={}",
                    String.format("%.0f%%", life * 100),
                    dev.skull.food.Freshness.stageOf(meal, level),
                    lore == null || lore.lines().isEmpty() ? "none" : lore.lines().getFirst().getString());
        }

        ItemStack fresh = new ItemStack(net.minecraft.world.item.Items.BREAD);
        dev.skull.food.Freshness.stampIfNew(fresh, level);
        Integer first = dev.skull.food.Freshness.stampOf(fresh);
        net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA,
                fresh, tag -> tag.putInt("skull_stamped", 0));
        dev.skull.food.Freshness.stampIfNew(fresh, level);
        SkullMod.LOG.info("[SKULL] stamp is write-once: first={} afterRestamp={} (must stay 0)",
                first, dev.skull.food.Freshness.stampOf(fresh));
        SkullMod.LOG.info("[SKULL] spoil window = {} ticks = {} MC days",
                spoil, spoil / 24000.0);
        SkullMod.LOG.info("[SKULL] =====================");
    }

    private static final class Runner implements ServerTickEvents.EndTick {
        private int tick = -1;

        @Override
        public void onEndTick(MinecraftServer server) {
            this.tick++;
            if (this.tick != 20) {
                return;
            }
            ServerLevel level = server.overworld();
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, 0, 0);
            BlockPos pos = new BlockPos(0, y, 0);

            Map<SkullVariant, Integer> counts = new EnumMap<>(SkullVariant.class);
            int strengthCount = 0;

            SkullMod.LOG.info("[SKULL] ==== self test: {} zombies ====", SAMPLE);
            for (int i = 0; i < SAMPLE; i++) {
                Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
                if (zombie == null) {
                    SkullMod.LOG.error("[SKULL] self test: could not create zombie");
                    return;
                }
                zombie.snapTo(pos.getX() + 0.5D, (double) pos.getY(), pos.getZ() + 0.5D, 0.0F, 0.0F);
                zombie.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), EntitySpawnReason.COMMAND, null);
                level.addFreshEntity(zombie);

                SkullVariant variant = SkullVariant.of(zombie);
                counts.merge(variant, 1, Integer::sum);
                boolean strength = zombie.hasEffect(MobEffects.STRENGTH);
                if (strength) {
                    strengthCount++;
                }

                ItemStack head = zombie.getItemBySlot(EquipmentSlot.HEAD);
                boolean breaksDoors = zombie.getGoalSelector().getAvailableGoals().stream()
                        .anyMatch(wrapped -> wrapped.getGoal() instanceof BreakDoorGoal);

                if (i < 10) {
                    SkullMod.LOG.info(
                            "[SKULL] {} hp={} dmg={} baby={} spd={} range={} | nav={} head={} str={} door={}",
                            variant,
                            String.format("%.1f", zombie.getHealth()),
                            String.format("%.1f", zombie.getAttributeValue(Attributes.ATTACK_DAMAGE)),
                            zombie.isBaby(),
                            String.format("%.3f", zombie.getAttributeValue(Attributes.MOVEMENT_SPEED)),
                            String.format("%.0f", zombie.getAttributeValue(Attributes.FOLLOW_RANGE)),
                            zombie.getNavigation().getClass().getSimpleName(),
                            head.get(DataComponents.CUSTOM_NAME) != null
                                    ? head.get(DataComponents.CUSTOM_NAME).getString() : "NONE",
                            strength, breaksDoors);
                }
                zombie.discard();
            }

            SkullMod.LOG.info("[SKULL] mix: RUNNER {} / CLIMBER {} / FLANKER {} of {}",
                    counts.getOrDefault(SkullVariant.RUNNER, 0),
                    counts.getOrDefault(SkullVariant.CLIMBER, 0),
                    counts.getOrDefault(SkullVariant.FLANKER, 0), SAMPLE);
            SkullMod.LOG.info("[SKULL] strength carriers among climbers: {}", strengthCount);
            SkullMod.LOG.info("[SKULL] ==============================");
            probeSpawnBlocking(level, pos);
            probeFoodExpiry(level);
        }
    }
}
