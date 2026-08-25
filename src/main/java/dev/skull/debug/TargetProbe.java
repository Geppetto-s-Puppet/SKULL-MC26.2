package dev.skull.debug;

import dev.skull.SkullMod;
import dev.skull.hunt.Census;
import dev.skull.variant.SkullVariant;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.npc.villager.Villager;

/**
 * Who the horde goes for when it has a choice.
 *
 * <p>This exists because the answer was wrong for a long time and nothing caught it. The
 * preference order was absolute -- a player anywhere in the follow range beat everything --
 * and a follow range is up to a hundred and twenty blocks, measured through walls. With one
 * player logged in that is every creature in the world, so villagers, golems and livestock
 * were never attacked by anything while anybody was online. It read as a targeting bug and
 * it was a ranking one.
 *
 * <p>What can be checked here is the half that needs no player: that a villager beats a
 * golem, that a golem beats a cow, and that a creature with all three in front of it commits
 * to the right one. The player half cannot be tested on a headless server -- there is nobody
 * to be one -- so what is checked instead is the arithmetic it turns on, directly.
 *
 * <p>Enable with SKULL_TARGETTEST.
 */
public final class TargetProbe {

    private TargetProbe() {
    }

    public static void register() {
        if (System.getenv("SKULL_TARGETTEST") == null) {
            return;
        }
        SkullMod.LOG.info("[SKULL] target probe armed");
        ServerTickEvents.END_SERVER_TICK.register(new Runner());
    }

    private static final class Runner implements ServerTickEvents.EndTick {

        private int tick = -1;
        private int failures;
        private BlockPos origin;
        private Zombie zombie;
        private Villager villager;
        private IronGolem golem;
        private Cow cow;

        @Override
        public void onEndTick(MinecraftServer server) {
            this.tick++;
            ServerLevel level = server.overworld();
            switch (this.tick) {
                case 1 -> {
                    // Nobody is logged in, so every creature here is as far from "the
                    // action" as it is possible to be and would otherwise think one tick in
                    // sixteen -- which turns a sixty tick retarget interval into a sixteen
                    // hundred tick one and makes this probe a test of the throttle instead
                    // of a test of the choice. Worth knowing that it is real: a zombie at a
                    // village a hundred blocks from any player genuinely does take the best
                    // part of a minute to notice the golem it just walked past.
                    dev.skull.SkullConfig.drowseEnabled = false;
                    ProbeArena.purgeOurs(level);
                    this.origin = ProbeArena.platform(level,
                            level.getRespawnData().pos(), 40, 20);
                }
                case 3 -> checkRanking();
                case 5 -> checkWeighting();
                case 8 -> placeCreatures(level);
                // Well past the retarget interval, which is sixty ticks and starts wherever
                // the creature happened to be born in it.
                case 140 -> checkChoice("with a villager, a golem and a cow in reach",
                        this.villager);
                case 145 -> removeVillager();
                case 280 -> checkChoice("once the villager is gone", this.golem);
                case 285 -> finish(server);
                default -> {
                }
            }
        }

        /** The order itself, asked of the one place that decides it. */
        private void checkRanking() {
            check("a player outranks a villager",
                    Census.RANK_PLAYER < Census.RANK_VILLAGER);
            check("a villager outranks a golem",
                    Census.RANK_VILLAGER < Census.RANK_GUARD);
            check("and a golem outranks livestock",
                    Census.RANK_GUARD < Census.RANK_FRIENDLY);
        }

        /**
         * The arithmetic the player half turns on: a villager three blocks away has to beat
         * a player thirty blocks away, and has to lose to one at five.
         */
        private void checkWeighting() {
            double villager = 3.0D * 3.0D * Census.reluctanceOf(Census.RANK_VILLAGER);
            check("a villager at 3 blocks beats a player at 30",
                    villager < 30.0D * 30.0D * Census.reluctanceOf(Census.RANK_PLAYER));
            check("and loses to a player at 5",
                    villager > 5.0D * 5.0D * Census.reluctanceOf(Census.RANK_PLAYER));
            check("a villager beats a cow at the same distance",
                    villager < 3.0D * 3.0D * Census.reluctanceOf(Census.RANK_FRIENDLY));
        }

        private void placeCreatures(ServerLevel level) {
            ProbeArena.clearArena(level, this.origin, 16);
            this.villager = put(level, EntityTypes.VILLAGER, this.origin.offset(3, 1, 0));
            this.golem = put(level, EntityTypes.IRON_GOLEM, this.origin.offset(0, 1, 4));
            this.cow = put(level, EntityTypes.COW, this.origin.offset(-2, 1, 0));

            this.zombie = ProbeArena.drawBreed(level, SkullVariant.RUNNER);
            if (this.zombie == null) {
                fail("could not draw a Runner");
                return;
            }
            this.zombie.snapTo(this.origin.getX() + 0.5D, this.origin.getY() + 1,
                    this.origin.getZ() + 0.5D, 0.0F, 0.0F);
            this.zombie.finalizeSpawn(level, level.getCurrentDifficultyAt(this.origin),
                    EntitySpawnReason.COMMAND, null);
            this.zombie.setPersistenceRequired();
            level.addFreshEntity(this.zombie);
        }

        @SuppressWarnings("unchecked")
        private <T extends LivingEntity> T put(ServerLevel level, EntityType<?> type, BlockPos at) {
            Entity made = type.create(level, EntitySpawnReason.COMMAND);
            if (!(made instanceof LivingEntity living)) {
                fail("could not create " + EntityType.getKey(type));
                return null;
            }
            living.snapTo(at.getX() + 0.5D, at.getY(), at.getZ() + 0.5D, 0.0F, 0.0F);
            if (living instanceof Mob mob) {
                mob.setPersistenceRequired();
                // Held still, so the test is about who is chosen and not about who wandered
                // off or, in the golem's case, started the fight itself.
                mob.setNoAi(true);
            }
            level.addFreshEntity(living);
            return (T) living;
        }

        private void removeVillager() {
            if (this.villager != null) {
                this.villager.discard();
                this.villager = null;
            }
        }

        private void checkChoice(String when, LivingEntity wanted) {
            if (this.zombie == null || !this.zombie.isAlive()) {
                fail(when + ": the zombie did not survive to be asked");
                return;
            }
            LivingEntity got = this.zombie.getTarget();
            check(when + ": it went for the " + name(wanted) + " (it has the " + name(got) + ")",
                    got != null && got == wanted);
        }

        private static String name(LivingEntity entity) {
            return entity == null ? "nothing" : entity.getType().toShortString();
        }

        private void finish(MinecraftServer server) {
            if (this.failures == 0) {
                SkullMod.LOG.info("[SKULL] target probe: ALL PASS");
            } else {
                SkullMod.LOG.error("[SKULL] target probe: {} FAILURES", this.failures);
            }
            server.halt(false);
        }

        private void check(String what, boolean ok) {
            if (ok) {
                SkullMod.LOG.info("[SKULL] target probe PASS  {}", what);
            } else {
                this.failures++;
                SkullMod.LOG.error("[SKULL] target probe FAIL  {}", what);
            }
        }

        private void fail(String what) {
            this.failures++;
            SkullMod.LOG.error("[SKULL] target probe FAIL  {}", what);
        }
    }
}
