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
            ProbeArena.purgeOurs(level);
            this.origin = ProbeArena.platform(level, level.getRespawnData().pos(), LIFT, HALF, true);
            SkullMod.LOG.info("[SKULL] GPU probe arena at {}", this.origin.toShortString());

            // The wall, and the single hole in it that any honest route has to use.
            this.doorway = this.origin.offset(12, 1, 0);
            for (int dx = -HALF; dx <= HALF; dx++) {
                if (dx == 12) {
                    continue;
                }
                // Full height, so the only way across is through and not over.
                for (int dy = 1; dy <= ProbeArena.HEADROOM; dy++) {
                    level.setBlockAndUpdate(this.origin.offset(dx, dy, 0),
                            Blocks.STONE.defaultBlockState());
                }
            }
        }

        private void populate(ServerLevel level) {
            ProbeArena.clearArena(level, this.origin, HALF);
            BlockPos pigAt = this.origin.offset(-20, 1, -20);
            BlockPos zombieAt = this.origin.offset(-20, 1, 20);
            this.quarry = ProbeArena.bait(level, pigAt, 0.0F);
            // A Runner specifically: Climbers and Flankers are deliberately kept off the
            // field, so an unnamed breed would fail this probe one run in three, for the
            // right reason, which is the worst kind of flake.
            this.hunter = ProbeArena.drawBreed(level, SkullVariant.RUNNER);
            if (this.quarry == null || this.hunter == null) {
                fail("could not create the probe entities");
                return;
            }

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

            BlockPos pigAt = this.quarry.blockPosition();
            BlockPos zombieAt = this.hunter.blockPosition();

            for (FlowField.Gait gait : FlowField.Gait.ALL) {
                int atPig = field.cell(pigAt.getX(), pigAt.getY(), pigAt.getZ());
                check(gait + ": the quarry own cell is a seed", field.cost(gait, atPig) <= 0.5F);

                int atZombie = field.start(gait, zombieAt.getX(), zombieAt.getY(),
                        zombieAt.getZ(), 3);
                check(gait + ": the zombie cell has a route", field.reached(gait, atZombie));
                if (field.reached(gait, atZombie)) {
                    pass("  cost from the zombie: "
                            + String.format("%.1f", field.cost(gait, atZombie))
                            + " (straight line is "
                            + Math.round(this.hunter.distanceTo(this.quarry))
                            + ", and the wall makes it longer)");
                }

                // Somewhere on the zombie side of the wall, well away from the direct line,
                // to show the field is a field and not just the one route. Taken relative to
                // the arena but clamped into the box, since the box follows the victim and
                // need not contain the whole arena.
                int awayX = Math.max(this.origin.getX() - 20,
                        Math.min(this.origin.getX() + 20, zombieAt.getX() - 12));
                int awayZ = Math.max(zombieAt.getZ() - 4, this.origin.getZ() + 4);
                int behind = field.start(gait, awayX, this.origin.getY() + 1, awayZ, 3);
                check(gait + ": open ground away from the direct line is reachable too",
                        field.reached(gait, behind));
                if (!field.reached(gait, behind)) {
                    SkullMod.LOG.error("[SKULL] GPU probe:   tested {},{},{} against box centred {}",
                            awayX, this.origin.getY() + 1, awayZ, field.centre().toShortString());
                }
            }

            // The invariant that makes two gaits safe to have: leaping can only ever add
            // routes. If a cell the walkers can reach is unreachable to the leapers, the
            // jump edges have taken something away rather than added to it, and some Runner
            // somewhere has quietly lost a route it used to have.
            int shortfall = 0;
            double worse = 0.0D;
            for (int cell = 0; cell < field.cells(); cell++) {
                if (!field.reached(FlowField.Gait.WALK, cell)) {
                    continue;
                }
                if (!field.reached(FlowField.Gait.LEAP, cell)) {
                    shortfall++;
                } else {
                    worse = Math.max(worse, field.cost(FlowField.Gait.LEAP, cell)
                            - field.cost(FlowField.Gait.WALK, cell));
                }
            }
            check("leaping reaches everything walking reaches", shortfall == 0);
            check("and never by a longer route", worse < 0.01D);
            if (shortfall != 0 || worse >= 0.01D) {
                SkullMod.LOG.error("[SKULL] GPU probe:   {} cells lost, worst cost regression {}",
                        shortfall, worse);
            }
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
