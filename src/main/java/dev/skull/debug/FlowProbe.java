package dev.skull.debug;

import dev.skull.SkullConfig;
import dev.skull.SkullMod;
import dev.skull.gpu.FlowField;
import dev.skull.gpu.FlowSolver;
import dev.skull.gpu.SwarmFields;
import dev.skull.spawn.SkullMob;
import dev.skull.variant.SkullVariant;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;

/**
 * Proves the GPU pathfinder end to end, on a server with nobody on it.
 *
 * <p>The kernel has its own tests and they answer a narrow question -- does the solver solve.
 * They say nothing about the half that is harder to get right: whether the world is read into
 * the grid correctly, whether the solve is picked up on a later tick, whether a real mob
 * asking a real navigation question is handed a route out of the field instead of an A*
 * search. That chain only exists inside a running server, and it used to only be checkable by
 * a person standing in the world watching zombies, which is not a test.
 *
 * <p>So: an arena is built well above the terrain with a wall across the middle and exactly
 * one doorway through it. A pig goes on one side to be hunted -- the field is seeded on
 * whatever is being hunted, so the pig is what makes a field exist at all -- and zombies go
 * on the other. If the route that comes back went through the doorway and came out of the
 * field, everything between the block reader and the mixin is working.
 *
 * <p>Enable with the SKULL_GPUTEST environment variable.
 */
public final class FlowProbe {

    /** Height above the terrain, so nothing can walk round underneath the arena. */
    private static final int LIFT = 40;

    private static final int HALF = 28;

    private FlowProbe() {
    }

    public static void register() {
        if (System.getenv("SKULL_GPUTEST") == null) {
            return;
        }
        SkullMod.LOG.info("[SKULL] GPU probe armed");
        ServerTickEvents.END_SERVER_TICK.register(new Runner());
    }

    private static final class Runner implements ServerTickEvents.EndTick {

        private int tick = -1;
        private BlockPos origin;
        private BlockPos doorway;
        private Zombie hunter;
        private Pig quarry;
        private int failures;

        /** Ticks to wait for a field before giving up and reporting why there is not one. */
        private static final int PATIENCE = 300;

        private boolean checked;

        @Override
        public void onEndTick(MinecraftServer server) {
            this.tick++;
            ServerLevel level = server.overworld();
            if (this.tick == 1) {
                build(level);
                return;
            }
            if (this.tick == 5) {
                populate(level);
                return;
            }
            if (this.tick < 6 || this.hunter == null || this.checked) {
                if (this.checked && this.tick > this.checkedAt + 20) {
                    finish(server);
                }
                return;
            }
            // Zombies re-decide who they are chasing constantly and a no-AI pig is not a
            // compelling victim. The field is seeded on what is being hunted, so the whole
            // probe rests on the target being held.
            if (this.hunter.getTarget() != this.quarry) {
                this.hunter.setTarget(this.quarry);
            }
            // The cycle is scan (several ticks), then an off-thread solve, then a publish on
            // a later tick, so polling is more honest than guessing a tick number.
            if (SwarmFields.fieldFor(level, this.hunter.blockPosition()) == null
                    && this.tick < PATIENCE) {
                return;
            }
            this.checked = true;
            this.checkedAt = this.tick;
            checkField(level);
            checkRoute(level);
        }

        private int checkedAt;

        /** A floating slab with a wall across it and one gap in the wall. */
        private void build(ServerLevel level) {
            BlockPos spawn = level.getRespawnData().pos();
            this.origin = new BlockPos(spawn.getX(), Math.min(level.getMaxY() - 30,
                    spawn.getY() + LIFT), spawn.getZ());
            SkullMod.LOG.info("[SKULL] GPU probe arena at {}", this.origin.toShortString());

            for (int cx = (this.origin.getX() - HALF) >> 4; cx <= (this.origin.getX() + HALF) >> 4; cx++) {
                for (int cz = (this.origin.getZ() - HALF) >> 4; cz <= (this.origin.getZ() + HALF) >> 4; cz++) {
                    level.setChunkForced(cx, cz, true);
                }
            }

            for (int dx = -HALF; dx <= HALF; dx++) {
                for (int dz = -HALF; dz <= HALF; dz++) {
                    level.setBlockAndUpdate(this.origin.offset(dx, 0, dz), Blocks.STONE.defaultBlockState());
                    for (int dy = 1; dy <= 3; dy++) {
                        level.setBlockAndUpdate(this.origin.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                    }
                }
            }
            // The wall, and the single hole in it that any honest route has to use.
            this.doorway = this.origin.offset(12, 1, 0);
            for (int dx = -HALF; dx <= HALF; dx++) {
                if (dx == 12) {
                    continue;
                }
                for (int dy = 1; dy <= 2; dy++) {
                    level.setBlockAndUpdate(this.origin.offset(dx, dy, 0),
                            Blocks.STONE.defaultBlockState());
                }
            }
        }

        private void populate(ServerLevel level) {
            this.quarry = EntityTypes.PIG.create(level, EntitySpawnReason.COMMAND);
            // A Runner specifically. Breed comes from the UUID, so an ordinary zombie is a
            // one-in-several chance of being a Climber or a Flanker -- and those two are
            // deliberately kept off the field, which would make this probe fail at random
            // and for the right reason, which is the worst kind of flake.
            this.hunter = drawRunner(level);
            if (this.quarry == null || this.hunter == null) {
                fail("could not create the probe entities");
                return;
            }
            BlockPos pigAt = this.origin.offset(-20, 1, -20);
            BlockPos zombieAt = this.origin.offset(-20, 1, 20);
            this.quarry.snapTo(pigAt.getX() + 0.5D, pigAt.getY(), pigAt.getZ() + 0.5D, 0.0F, 0.0F);
            this.quarry.setPersistenceRequired();
            // Emphatically not invulnerable. Mob.getTarget() runs its answer through
            // canAttack, canAttack asks canBeSeenAsEnemy, and that is false for anything
            // invulnerable -- so an invulnerable pig is a pig no zombie can be said to be
            // hunting, the field has nothing to seed on, and the failure looks like the field
            // system being broken rather than the bait being wrong.
            this.quarry.setNoAi(true);
            level.addFreshEntity(this.quarry);

            this.hunter.snapTo(zombieAt.getX() + 0.5D, zombieAt.getY(), zombieAt.getZ() + 0.5D, 0.0F, 0.0F);
            // Finalised so the breed's attributes are real. Follow range in particular:
            // without it the zombie keeps the vanilla 35 and A* refuses to path the length of
            // the arena, which would make the two modes incomparable for the wrong reason.
            this.hunter.finalizeSpawn(level, level.getCurrentDifficultyAt(zombieAt),
                    EntitySpawnReason.COMMAND, null);
            this.hunter.setPersistenceRequired();
            this.hunter.setInvulnerable(true);
            level.addFreshEntity(this.hunter);
            this.hunter.setTarget(this.quarry);

            SkullConfig.gpu = true;
            SkullMod.LOG.info("[SKULL] GPU probe: pig at {}, zombie at {}, doorway at {}",
                    pigAt.toShortString(), zombieAt.toShortString(), this.doorway.toShortString());
        }

        /** Did a field get built at all, and does it know about the arena? */
        private void checkField(ServerLevel level) {
            if (!FlowSolver.ready()) {
                fail("solver not ready: " + FlowSolver.status());
                return;
            }
            FlowField field = SwarmFields.fieldFor(level, this.hunter.blockPosition());
            if (field == null) {
                fail("no field covers the zombie after " + this.tick + " ticks");
                // The three things that have to be true for one to exist at all, so that a
                // failure here says which of them was not.
                SkullMod.LOG.error("[SKULL] GPU probe:   hunter target={} ours={} alive={} "
                                + "chunk loaded={} gpu={}",
                        this.hunter.getTarget(), SkullMob.isOurs(this.hunter),
                        this.hunter.isAlive(),
                        level.getChunkSource().getChunkNow(
                                this.hunter.blockPosition().getX() >> 4,
                                this.hunter.blockPosition().getZ() >> 4) != null,
                        SkullConfig.gpu);
                return;
            }
            pass("a field covers the zombie, " + field.cells() + " cells, "
                    + field.passes() + " passes in "
                    + String.format("%.2f", field.solveNanos() / 1.0e6) + " ms");

            int atPig = field.cell(this.quarry.blockPosition().getX(),
                    this.quarry.blockPosition().getY(), this.quarry.blockPosition().getZ());
            check("the quarry's own cell is a seed", field.cost(atPig) <= 0.5F);

            int atZombie = field.start(this.hunter.blockPosition().getX(),
                    this.hunter.blockPosition().getY(), this.hunter.blockPosition().getZ(), 3);
            check("the zombie's cell has a route", field.reached(atZombie));
            if (field.reached(atZombie)) {
                pass("  cost from the zombie: " + String.format("%.1f", field.cost(atZombie))
                        + " (straight line is " + Math.round(this.hunter.distanceTo(this.quarry))
                        + ", and the wall makes it longer)");
            }

            // The far side of the wall from the pig, in a corner the doorway does not face.
            int behind = field.start(this.origin.getX() - 20, this.origin.getY() + 1,
                    this.origin.getZ() + 24, 3);
            check("ground behind the wall is reachable too", field.reached(behind));
        }

        /** Is a real navigation request being answered out of the field? */
        private void checkRoute(ServerLevel level) {
            this.hunter.setTarget(this.quarry);
            Path path = this.hunter.getNavigation().createPath(this.quarry, 0);
            if (path == null) {
                fail("no path at all from the zombie to the pig");
                return;
            }
            pass("path returned with " + path.getNodeCount() + " nodes, reaches target: "
                    + path.canReach());

            boolean throughDoorway = false;
            boolean throughWall = false;
            for (int i = 0; i < path.getNodeCount(); i++) {
                Node node = path.getNode(i);
                if (node.z != this.origin.getZ()) {
                    continue;
                }
                if (node.x == this.doorway.getX()) {
                    throughDoorway = true;
                } else {
                    throughWall = true;
                }
            }
            check("the route crosses at the doorway", throughDoorway);
            check("the route does not cross anywhere else", !throughWall);

            // The distinguishing evidence: with the GPU off, the very same request must be
            // answered by A*, and the counter must not move.
            long before = servedCount();
            SkullConfig.gpu = false;
            Path cpu = this.hunter.getNavigation().createPath(this.quarry, 0);
            SkullConfig.gpu = true;
            check("CPU A* answers the same request too", cpu != null);
            check("switching the GPU off really switches it off", servedCount() == before);
            if (cpu != null) {
                pass("  A* path has " + cpu.getNodeCount() + " nodes to the field's "
                        + path.getNodeCount());
            }
        }

        /** The routes-served counter, read out of the report line that carries it. */
        private long servedCount() {
            for (String line : SwarmFields.report()) {
                int at = line.indexOf("routes served ");
                if (at < 0) {
                    continue;
                }
                String rest = line.substring(at + "routes served ".length());
                int end = rest.indexOf(' ');
                try {
                    return Long.parseLong(end < 0 ? rest : rest.substring(0, end));
                } catch (NumberFormatException ignored) {
                    return -1;
                }
            }
            return -1;
        }

        /**
         * A zombie of a breed the field will actually serve, finalised so that the variant's
         * attributes -- follow range above all -- are the ones it would really have.
         */
        private static Zombie drawRunner(ServerLevel level) {
            for (int attempt = 0; attempt < 4000; attempt++) {
                Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
                if (zombie == null) {
                    return null;
                }
                if (SkullVariant.of(zombie) == SkullVariant.RUNNER) {
                    return zombie;
                }
                zombie.discard();
            }
            return null;
        }

        private void finish(MinecraftServer server) {
            for (String line : SwarmFields.report()) {
                SkullMod.LOG.info("[SKULL] GPU probe: {}", line);
            }
            if (this.failures == 0) {
                SkullMod.LOG.info("[SKULL] GPU probe: ALL PASS");
            } else {
                SkullMod.LOG.error("[SKULL] GPU probe: {} FAILURES", this.failures);
            }
            server.halt(false);
        }

        private void check(String what, boolean ok) {
            if (ok) {
                pass(what);
            } else {
                fail(what);
            }
        }

        private void pass(String what) {
            SkullMod.LOG.info("[SKULL] GPU probe PASS  {}", what);
        }

        private void fail(String what) {
            this.failures++;
            SkullMod.LOG.error("[SKULL] GPU probe FAIL  {}", what);
        }
    }
}
