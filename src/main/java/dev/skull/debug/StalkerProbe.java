package dev.skull.debug;

import dev.skull.SkullConfig;
import dev.skull.SkullMod;
import dev.skull.goal.StalkerGoal;
import dev.skull.nav.SkullClimberNavigation;
import dev.skull.variant.SkullVariant;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;

/**
 * Checks the Stalker: that it moves like a Climber, and that it can only be seen when it
 * means to be.
 *
 * <p>The cloak is the part worth testing, because every way of getting it wrong looks
 * plausible from the code. A head left on an invisible creature is a floating head walking
 * towards the player. An invisibility without particles is a creature that is genuinely
 * nothing, which is not a fight. A mode that latches never comes back, and one that flickers
 * strobes the equipment packet at twenty hertz. None of those is visible in a diff.
 *
 * <p>Enable with SKULL_STALKERTEST.
 */
public final class StalkerProbe {

    private StalkerProbe() {
    }

    public static void register() {
        if (System.getenv("SKULL_STALKERTEST") == null) {
            return;
        }
        SkullMod.LOG.info("[SKULL] Stalker probe armed");
        ServerTickEvents.END_SERVER_TICK.register(new Runner());
    }

    private static final class Runner implements ServerTickEvents.EndTick {

        private int tick = -1;
        private int failures;
        private BlockPos origin;
        private Zombie stalker;
        private Pig prey;
        private double preyDistance = 20.0D;
        private boolean holding = true;

        @Override
        public void onEndTick(MinecraftServer server) {
            this.tick++;
            ServerLevel level = server.overworld();
            switch (this.tick) {
                case 1 -> {
                    ProbeArena.purgeOurs(level);
                    this.origin = ProbeArena.platform(level,
                            level.getRespawnData().pos(), 40, 24);
                    // Noon, and the arena has open sky. A Stalker in stealth has taken its
                    // head off, and a head is the only thing standing between a zombie and
                    // the sun -- so this is also the test for that. Through the command
                    // rather than a setter: 26.2 drives time from a world clock system and
                    // there is no longer a plain setDayTime to call.
                    server.getCommands().performPrefixedCommand(
                            server.createCommandSourceStack(), "time set noon");
                }
                case 5 -> spawn(level);
                case 10 -> checkBreed();
                case 30 -> checkStealth("with its victim out of reach");
                case 32 -> this.preyDistance = 3.0D;
                // Not immediately: non-player prey is found through the shared census, which
                // is rebuilt on a timer and so is a beat behind about where things are.
                case 55 -> checkAssault("with prey inside five blocks");
                case 57 -> this.preyDistance = 20.0D;
                case 80 -> checkStealth("once the prey has moved away again");
                case 82 -> hurtIt();
                case 90 -> checkAssault("for five seconds after being hurt");
                // The hurt window is a hundred ticks; well past it, it hides again.
                case 200 -> checkStealth("once the hurt has worn off");
                case 205 -> releaseTarget();
                case 215 -> checkAssault("with nothing left to hunt");
                case 225 -> finish(server);
                default -> hold();
            }
        }

        /**
         * Keeps the victim at a chosen distance and keeps it targeted.
         *
         * <p>Repositioned relative to the Stalker every tick rather than parked somewhere,
         * because the Stalker walks towards whatever it is hunting: leaving the bait at a
         * fixed spot means it is only briefly at the distance the test wants it at.
         */
        private void hold() {
            if (this.stalker == null || this.prey == null || !this.holding) {
                return;
            }
            if (!this.prey.isAlive() || !this.stalker.isAlive()) {
                return;
            }
            this.prey.snapTo(this.stalker.getX(), this.origin.getY() + 1,
                    this.stalker.getZ() + this.preyDistance, 0.0F, 0.0F);
            if (this.stalker.getTarget() != this.prey) {
                this.stalker.setTarget(this.prey);
            }
        }

        /** Takes the victim out of the world, so the Stalker has nothing at all to hunt. */
        private void releaseTarget() {
            this.holding = false;
            if (this.prey != null) {
                this.prey.discard();
            }
            if (this.stalker != null) {
                this.stalker.setTarget(null);
            }
        }

        /**
         * That the Stalker swings like anything else, and a Flanker does not.
         *
         * <p>Tested by behaviour rather than by reading the attribute, because the attribute
         * is a trap here: every living thing carries ENTITY_INTERACTION_RANGE at a default of
         * three, which is the same number the Flanker is given -- so comparing the value
         * cannot tell a widened reach from an untouched one, and an assertion on it passes or
         * fails for reasons that have nothing to do with the change.
         */
        private void checkReachAgainstAFlanker() {
            if (!(this.stalker.level() instanceof ServerLevel level)) {
                return;
            }
            // Beyond an ordinary arm, inside a Flanker one.
            BlockPos at = this.origin.offset(2, 1, 0);
            Pig dummy = ProbeArena.bait(level, at, 0.0F);
            Zombie flanker = ProbeArena.drawBreed(level, SkullVariant.FLANKER);
            if (dummy == null || flanker == null) {
                fail("could not set up the reach comparison");
                return;
            }
            flanker.snapTo(this.origin.getX() + 0.5D, this.origin.getY() + 1,
                    this.origin.getZ() + 0.5D, 0.0F, 0.0F);
            flanker.finalizeSpawn(level, level.getCurrentDifficultyAt(at),
                    EntitySpawnReason.COMMAND, null);
            level.addFreshEntity(flanker);
            this.stalker.snapTo(this.origin.getX() + 0.5D, this.origin.getY() + 1,
                    this.origin.getZ() + 0.5D, 0.0F, 0.0F);

            check("a Flanker can reach two blocks away",
                    flanker.isWithinMeleeAttackRange(dummy));
            check("and a Stalker cannot -- its reach is ordinary",
                    !this.stalker.isWithinMeleeAttackRange(dummy));

            dummy.discard();
            flanker.discard();
        }

        private void spawn(ServerLevel level) {
            ProbeArena.clearArena(level, this.origin, 24);
            this.stalker = ProbeArena.drawBreed(level, SkullVariant.STALKER);
            if (this.stalker == null) {
                fail("could not draw a Stalker");
                return;
            }
            BlockPos at = this.origin.offset(0, 1, 0);
            this.stalker.snapTo(at.getX() + 0.5D, at.getY(), at.getZ() + 0.5D, 0.0F, 0.0F);
            this.stalker.finalizeSpawn(level, level.getCurrentDifficultyAt(at),
                    EntitySpawnReason.COMMAND, null);
            level.addFreshEntity(this.stalker);
            // Well outside the five block reveal, and outside the secondary target range too.
            this.prey = ProbeArena.bait(level, this.origin.offset(20, 1, 0), 200.0F);
        }

        /** Moves like a Climber, hits like something else. */
        private void checkBreed() {
            if (this.stalker == null) {
                return;
            }
            SkullVariant variant = SkullVariant.of(this.stalker);
            check("it is a Stalker", variant == SkullVariant.STALKER);
            check("it climbs, exactly as a Climber does", variant.climbs());
            check("it does not get the Flanker brain", !variant.flanks());
            check("it does not get the Flanker reach either", !variant.longReach());
            check("its navigation is the Climber navigation",
                    this.stalker.getNavigation() instanceof SkullClimberNavigation);
            check("it has a Stalker brain", goal() != null);
            // Checked here rather than beside the hiding, because it is not a state: it is
            // silent while hidden and silent while it is hitting you.
            check("it makes no sound at all", this.stalker.isSilent());

            // Base values, not totals. A zombie can be handed a weapon by finalizeSpawn, and
            // a held weapon adds its own modifier on top -- which is deliberate everywhere
            // else in this mod and would make an assertion on the total pass or fail
            // depending on what the creature happened to spawn holding.
            check("health is ten hearts", near(base(Attributes.MAX_HEALTH), 20.0D));
            check("it hits for one heart", near(base(Attributes.ATTACK_DAMAGE), 2.0D));
            check("speed is the top of the Climber band",
                    near(base(Attributes.MOVEMENT_SPEED),
                            1.1D * SkullConfig.vanillaZombieSpeedAttribute));
            checkReachAgainstAFlanker();
        }




        private void hurtIt() {
            if (this.stalker == null || !(this.stalker.level() instanceof ServerLevel level)) {
                return;
            }
            this.stalker.hurtServer(level, this.stalker.damageSources().generic(), 1.0F);
        }

        private void checkStealth(String when) {
            if (this.stalker == null) {
                return;
            }
            check("hidden " + when + ": it has something to hunt in the first place",
                    this.stalker.getTarget() != null);
            MobEffectInstance cloak = this.stalker.getEffect(MobEffects.INVISIBILITY);
            check("hidden " + when + ": invisible", cloak != null);
            check("hidden " + when + ": the invisibility gives off swirls",
                    cloak != null && cloak.isVisible());
            check("hidden " + when + ": the head is off",
                    this.stalker.getItemBySlot(EquipmentSlot.HEAD).isEmpty());
            // The whole reason this needed fixing: with no head on, the only thing that was
            // ever keeping a SKULL zombie out of the sun is gone. Reported either way, since
            // an assertion that quietly only runs at the right time of day is not one.
            boolean daylight = this.stalker.level().isBrightOutside();
            check("hidden " + when + ": not on fire"
                            + (daylight ? " in broad daylight" : " (but it is night, so this "
                            + "one proves little)"),
                    !this.stalker.isOnFire());
            StalkerGoal goal = goal();
            check("hidden " + when + ": and it says so", goal != null
                    && "STEALTH".equals(goal.describe()));
        }

        private void checkAssault(String when) {
            if (this.stalker == null) {
                return;
            }
            check("shown " + when + ": not invisible",
                    this.stalker.getEffect(MobEffects.INVISIBILITY) == null);
            ItemStack head = this.stalker.getItemBySlot(EquipmentSlot.HEAD);
            check("shown " + when + ": the head is back on", !head.isEmpty());
            check("shown " + when + ": and it is the Stalker head",
                    head.get(DataComponents.PROFILE) != null
                            && String.valueOf(head.get(DataComponents.CUSTOM_NAME))
                                    .contains("Monster Sheep"));
            check("shown " + when + ": the head still cannot be taken",
                    this.stalker.getDropChances().byEquipment(EquipmentSlot.HEAD) <= 0.0F);
            StalkerGoal goal = goal();
            check("shown " + when + ": and it says so", goal != null
                    && "ASSAULT".equals(goal.describe()));
        }

        private StalkerGoal goal() {
            return this.stalker.getGoalSelector().getAvailableGoals().stream()
                    .map(wrapped -> wrapped.getGoal())
                    .filter(StalkerGoal.class::isInstance)
                    .map(StalkerGoal.class::cast)
                    .findFirst()
                    .orElse(null);
        }

        private double base(net.minecraft.core.Holder<
                net.minecraft.world.entity.ai.attributes.Attribute> attribute) {
            var instance = this.stalker.getAttribute(attribute);
            return instance == null ? Double.NaN : instance.getBaseValue();
        }

        private static boolean near(double actual, double wanted) {
            return Math.abs(actual - wanted) < 1.0E-4D;
        }

        private void finish(MinecraftServer server) {
            if (this.failures == 0) {
                SkullMod.LOG.info("[SKULL] Stalker probe: ALL PASS");
            } else {
                SkullMod.LOG.error("[SKULL] Stalker probe: {} FAILURES", this.failures);
            }
            server.halt(false);
        }

        private void check(String what, boolean ok) {
            if (ok) {
                SkullMod.LOG.info("[SKULL] Stalker probe PASS  {}", what);
            } else {
                this.failures++;
                SkullMod.LOG.error("[SKULL] Stalker probe FAIL  {}", what);
            }
        }

        private void fail(String what) {
            this.failures++;
            SkullMod.LOG.error("[SKULL] Stalker probe FAIL  {}", what);
        }
    }
}
