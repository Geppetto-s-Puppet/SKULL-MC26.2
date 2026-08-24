package dev.skull.debug;

import dev.skull.SkullMod;
import dev.skull.dragger.Dragger;
import dev.skull.goal.DragGoal;
import dev.skull.variant.SkullVariant;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.animal.squid.Squid;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.block.Blocks;

/**
 * Checks the two things about a Dragger that were wrong, on a server with nobody on it.
 *
 * <p>Both were reported from play and both are the kind of thing that is nearly impossible to
 * confirm by watching: a squid left behind by a despawn only appears somewhere nobody is, and
 * a hook taking the wrong victim looks, from the outside, exactly like a hook that missed.
 *
 * <p>Enable with the SKULL_DRAGGERTEST environment variable.
 */
public final class DraggerProbe {

    private static final int LIFT = 40;
    private static final int HALF = 20;

    private DraggerProbe() {
    }

    public static void register() {
        if (System.getenv("SKULL_DRAGGERTEST") == null) {
            return;
        }
        SkullMod.LOG.info("[SKULL] Dragger probe armed");
        ServerTickEvents.END_SERVER_TICK.register(new Runner());
    }

    private static final class Runner implements ServerTickEvents.EndTick {

        private int tick = -1;
        private BlockPos origin;
        private int failures;

        /** Kept across ticks so the removal can be checked on the tick after it happens. */
        private Zombie despawned;
        private Squid orphanedTackle;
        private Squid killedTackle;
        private Zombie widowedBody;
        private Zombie unloaded;
        private Squid unloadedTackle;
        private Squid litter;

        /** The hookshot case: a Dragger, its intended victim, and something in the way. */
        private Zombie caster;
        private Pig victim;
        private Pig bystander;
        private boolean hookedBystander;
        private boolean hookedVictim;

        @Override
        public void onEndTick(MinecraftServer server) {
            this.tick++;
            ServerLevel level = server.overworld();
            switch (this.tick) {
                case 1 -> build(level);
                case 5 -> despawnCase(level);
                case 7 -> checkDespawnCase();
                case 9 -> tackleKilledCase(level);
                case 11 -> checkTackleKilledCase();
                case 13 -> unloadCase(level);
                case 15 -> checkUnloadCase(level);
                case 17 -> litterCase(level);
                // A generous gap: a freshly added entity is not visible to a level-wide
                // query for a tick or two, and sweeping before it appears tests nothing.
                case 30 -> checkLitterCase(level);
                case 32 -> hookCase(level);
                case 300 -> {
                    checkHookCase();
                    finish(server);
                }
                default -> {
                    if (this.tick > 32 && this.tick < 300) {
                        watchHook();
                    }
                }
            }
        }

        private void build(ServerLevel level) {
            BlockPos spawn = level.getRespawnData().pos();
            this.origin = new BlockPos(spawn.getX() + 200, Math.min(level.getMaxY() - 30,
                    spawn.getY() + LIFT), spawn.getZ() + 200);
            for (int cx = (this.origin.getX() - HALF) >> 4; cx <= (this.origin.getX() + HALF) >> 4; cx++) {
                for (int cz = (this.origin.getZ() - HALF) >> 4; cz <= (this.origin.getZ() + HALF) >> 4; cz++) {
                    level.setChunkForced(cx, cz, true);
                }
            }
            for (int dx = -HALF; dx <= HALF; dx++) {
                for (int dz = -HALF; dz <= HALF; dz++) {
                    level.setBlockAndUpdate(this.origin.offset(dx, 0, dz),
                            Blocks.STONE.defaultBlockState());
                    for (int dy = 1; dy <= 4; dy++) {
                        level.setBlockAndUpdate(this.origin.offset(dx, dy, dz),
                                Blocks.AIR.defaultBlockState());
                    }
                }
            }
            SkullMod.LOG.info("[SKULL] Dragger probe arena at {}", this.origin.toShortString());
        }

        // --- the squid left behind by a despawn ----------------------------------------

        /** Exactly what a despawn does: discard the body, which never goes through die(). */
        private void despawnCase(ServerLevel level) {
            this.despawned = dragger(level, this.origin.offset(-10, 1, -10));
            if (this.despawned == null) {
                fail("could not build a Dragger for the despawn case");
                return;
            }
            this.orphanedTackle = Dragger.tackleOf(this.despawned);
            check("a fitted Dragger has its tackle", this.orphanedTackle != null);
            this.despawned.discard();
        }

        private void checkDespawnCase() {
            if (this.orphanedTackle == null) {
                return;
            }
            check("the body really went", this.despawned.isRemoved());
            check("despawning the body takes the squid with it",
                    this.orphanedTackle.isRemoved());
        }

        // --- and the same in reverse ---------------------------------------------------

        private void tackleKilledCase(ServerLevel level) {
            this.widowedBody = dragger(level, this.origin.offset(10, 1, -10));
            if (this.widowedBody == null) {
                fail("could not build a Dragger for the tackle case");
                return;
            }
            this.killedTackle = Dragger.tackleOf(this.widowedBody);
            if (this.killedTackle != null) {
                this.killedTackle.discard();
            }
        }

        private void checkTackleKilledCase() {
            if (this.killedTackle == null) {
                return;
            }
            check("discarding the squid takes the body with it",
                    this.widowedBody.isRemoved());
        }

        // --- but a chunk unload is not a death ------------------------------------------

        /**
         * A removal that saves the entity has to leave the pair alone: both halves are written
         * to disk together and come back paired, so answering an unload by discarding the
         * squid would delete it every time the chunk went quiet.
         */
        private void unloadCase(ServerLevel level) {
            this.unloaded = dragger(level, this.origin.offset(-10, 1, 10));
            if (this.unloaded == null) {
                fail("could not build a Dragger for the unload case");
                return;
            }
            this.unloadedTackle = Dragger.tackleOf(this.unloaded);
            this.unloaded.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        }

        private void checkUnloadCase(ServerLevel level) {
            if (this.unloadedTackle == null) {
                return;
            }
            check("a chunk unload does not discard the squid",
                    !this.unloadedTackle.isRemoved());
            this.unloadedTackle.discard();
        }

        // --- and anything already loose gets swept up ------------------------------------

        private void litterCase(ServerLevel level) {
            this.litter = EntityTypes.SQUID.create(level, EntitySpawnReason.COMMAND);
            if (this.litter == null) {
                fail("could not create a litter squid");
                return;
            }
            this.litter.addTag(Dragger.TACKLE);
            this.litter.setPersistenceRequired();
            this.litter.snapTo(this.origin.getX() + 10.5D, this.origin.getY() + 1,
                    this.origin.getZ() + 10.5D, 0.0F, 0.0F);
            level.addFreshEntity(this.litter);
            // Old enough to be litter rather than a passenger still being reattached.
            this.litter.tickCount = 1000;
        }

        private void checkLitterCase(ServerLevel level) {
            if (this.litter == null) {
                return;
            }
            check("a loose tackle squid survives until it is swept", !this.litter.isRemoved());
            Dragger.sweepOrphans(level);
            boolean swept = this.litter.isRemoved();
            check("the sweep discards tackle that is riding nothing", swept);
            if (!swept) {
                // Everything the sweep's predicate looks at, so a failure says which part of
                // it disagreed rather than leaving the whole thing to be guessed at.
                SkullMod.LOG.error("[SKULL] Dragger probe:   isTackle={} tags={} tickCount={} "
                                + "vehicle={} squid visible to the level={}",
                        Dragger.isTackle(this.litter), this.litter.entityTags(),
                        this.litter.tickCount, this.litter.getVehicle(),
                        level.getEntities(EntityTypes.SQUID, any -> true).size());
            }
        }

        // --- the hook takes its target and nothing else ----------------------------------

        /**
         * A pig directly on the line between the Dragger and the pig it is actually after.
         * Before the fix the hook took whatever it touched first, which in any crowd is
         * something other than the victim -- usually another zombie, standing a block away.
         */
        private void hookCase(ServerLevel level) {
            this.caster = dragger(level, this.origin.offset(0, 1, -12));
            this.bystander = pig(level, this.origin.offset(0, 1, -8));
            this.victim = pig(level, this.origin.offset(0, 1, 4));
            if (this.caster == null || this.bystander == null || this.victim == null) {
                fail("could not set up the hookshot case");
            }
        }

        /** Watches every tick, because a hook is in the air for well under a second. */
        private void watchHook() {
            if (this.caster == null || this.caster.isRemoved()) {
                return;
            }
            this.caster.setTarget(this.victim);
            DragGoal goal = dragGoalOf(this.caster);
            if (goal == null || !goal.isDragging()) {
                return;
            }
            LivingEntity onTheLine = goal.prey();
            if (onTheLine == this.bystander) {
                this.hookedBystander = true;
            } else if (onTheLine == this.victim) {
                this.hookedVictim = true;
            }
        }

        private void checkHookCase() {
            check("the hook never took the bystander standing in the way",
                    !this.hookedBystander);
            // The negative alone would pass on a Dragger that simply never cast, so the
            // positive has to hold too or the test is worth nothing.
            check("the hook did take the victim it was cast at", this.hookedVictim);
        }

        private static DragGoal dragGoalOf(Zombie body) {
            return body.getGoalSelector().getAvailableGoals().stream()
                    .map(wrapped -> wrapped.getGoal())
                    .filter(DragGoal.class::isInstance)
                    .map(DragGoal.class::cast)
                    .findFirst()
                    .orElse(null);
        }

        // --- scaffolding ------------------------------------------------------------------

        /** A finished Dragger, squid and all, standing where it was asked to. */
        private static Zombie dragger(ServerLevel level, BlockPos at) {
            for (int attempt = 0; attempt < 6000; attempt++) {
                Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
                if (zombie == null) {
                    return null;
                }
                if (SkullVariant.of(zombie) != SkullVariant.DRAGGER) {
                    zombie.discard();
                    continue;
                }
                zombie.snapTo(at.getX() + 0.5D, at.getY(), at.getZ() + 0.5D, 0.0F, 0.0F);
                zombie.finalizeSpawn(level, level.getCurrentDifficultyAt(at),
                        EntitySpawnReason.COMMAND, null);
                level.addFreshEntity(zombie);
                Dragger.fitTackle(zombie, level);
                return zombie;
            }
            return null;
        }

        private static Pig pig(ServerLevel level, BlockPos at) {
            Pig pig = EntityTypes.PIG.create(level, EntitySpawnReason.COMMAND);
            if (pig == null) {
                return null;
            }
            pig.snapTo(at.getX() + 0.5D, at.getY(), at.getZ() + 0.5D, 0.0F, 0.0F);
            pig.setPersistenceRequired();
            pig.setNoAi(true);
            level.addFreshEntity(pig);
            return pig;
        }

        private void finish(MinecraftServer server) {
            if (this.failures == 0) {
                SkullMod.LOG.info("[SKULL] Dragger probe: ALL PASS");
            } else {
                SkullMod.LOG.error("[SKULL] Dragger probe: {} FAILURES", this.failures);
            }
            server.halt(false);
        }

        private void check(String what, boolean ok) {
            if (ok) {
                SkullMod.LOG.info("[SKULL] Dragger probe PASS  {}", what);
            } else {
                this.failures++;
                SkullMod.LOG.error("[SKULL] Dragger probe FAIL  {}", what);
            }
        }

        private void fail(String what) {
            this.failures++;
            SkullMod.LOG.error("[SKULL] Dragger probe FAIL  {}", what);
        }
    }
}
