package dev.skull.debug;

import dev.skull.SkullMod;
import dev.skull.variant.SkullVariant;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;

/**
 * Builds isolated test structures in the world, asks a real zombie to path across them,
 * and prints the answer.
 *
 * <p>Every arena is raised well above the terrain and has no floor between its two halves,
 * so there is no way round. If a path comes back at all, the jump or climb edge exists and
 * was chosen; if it does not, the edge was never generated. That distinction is impossible
 * to make by watching zombies in a village, which is how several wrong guesses got made.
 *
 * <p>Enable with the SKULL_PATHTEST environment variable.
 */
public final class PathProbe {

    /** Height above ground for the arenas, so nothing can walk around underneath. */
    private static final int ARENA_LIFT = 20;

    /** Spacing between arenas so they cannot interfere with one another. */
    private static final int ARENA_STRIDE = 24;

    private PathProbe() {
    }

    public static void register() {
        if (System.getenv("SKULL_PATHTEST") == null) {
            return;
        }
        SkullMod.LOG.info("[SKULL] path probe armed");
        ServerTickEvents.END_SERVER_TICK.register(new Runner());
    }

    /** One arena awaiting its result. */
    private record Case(String label, Zombie zombie, BlockPos goal) {
    }

    private static final class Runner implements ServerTickEvents.EndTick {
        private int tick = -1;
        private final java.util.List<Case> cases = new java.util.ArrayList<>();

        @Override
        public void onEndTick(MinecraftServer server) {
            this.tick++;
            ServerLevel level = server.overworld();

            if (this.tick == 0) {
                for (int cx = -2; cx <= 50; cx++) {
                    for (int cz = -2; cz <= 4; cz++) {
                        level.setChunkForced(cx, cz, true);
                    }
                }
                return;
            }
            // Results come a second after the build: a zombie that has not ticked yet is
            // not on the ground, and canUpdatePath() rejects every request until it is.
            if (this.tick == 100) {
                SkullMod.LOG.info("[SKULL] ================= PATH PROBE =================");
                SkullMod.LOG.info("[SKULL] gap = blocks of empty air between the platforms");
                for (Case probe : this.cases) {
                    report(probe.label(), probe.zombie(), 
                            probe.zombie().getNavigation().createPath(probe.goal(), 0), probe.goal());
                    probe.zombie().discard();
                }
                SkullMod.LOG.info("[SKULL] ==============================================");
                this.cases.clear();
                return;
            }
            // Give the forced chunks a moment to finish loading before building in them.
            if (this.tick != 60) {
                return;
            }

            int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING, 0, 0);
            int base = ground + ARENA_LIFT;

            int slot = 0;
            for (int gap = 1; gap <= 4; gap++) {
                for (int rise : new int[]{0, 1}) {
                    runJumpCase(level, base, slot++, gap, rise, 0.00F, 0.20F, "basic    ");
                    runJumpCase(level, base, slot++, gap, rise, 0.20F, 0.60F, "competent");
                    runJumpCase(level, base, slot++, gap, rise, 0.60F, 1.01F, "expert   ");
                }
            }
            for (int height : new int[]{2, 3, 5}) {
                runClimbCase(level, base, slot++, height);
            }
        }

        /**
         * Take-off platform, a gap of empty air, then a landing platform offset in height.
         * Nothing else is reachable, so a path proves the jump edge exists.
         */
        private void runJumpCase(ServerLevel level, int base, int slot, int gap, int rise,
                                 float minNerve, float maxNerve, String who) {
            int x0 = slot * ARENA_STRIDE;
            int z0 = 0;

            fill(level, x0 - 2, base, z0 - 1, x0, base, z0 + 1);
            int landX = x0 + gap + 1;
            fill(level, landX, base + rise, z0 - 1, landX + 2, base + rise, z0 + 1);

            BlockPos start = new BlockPos(x0, base + 1, z0);
            BlockPos goal = new BlockPos(landX + 1, base + rise + 1, z0);

            Zombie zombie = spawnRunner(level, start, minNerve, maxNerve);
            if (zombie == null) {
                return;
            }
            this.cases.add(new Case(
                    String.format("JUMP %s gap=%d rise=%+d span=%d", who, gap, rise, gap + 1),
                    zombie, goal));
        }

        /** A solid pillar with the goal on top and no ramp: only a climb gets there. */
        private void runClimbCase(ServerLevel level, int base, int slot, int height) {
            int x0 = slot * ARENA_STRIDE;
            int z0 = 0;

            fill(level, x0 - 2, base, z0 - 1, x0, base, z0 + 1);
            int wallX = x0 + 1;
            fill(level, wallX, base, z0 - 1, wallX, base + height, z0 + 1);

            BlockPos start = new BlockPos(x0, base + 1, z0);
            BlockPos goal = new BlockPos(wallX, base + height + 1, z0);

            Zombie zombie = spawnClimber(level, start);
            if (zombie == null) {
                return;
            }
            this.cases.add(new Case(String.format("CLIMB wall=%d", height), zombie, goal));
        }

        private void report(String label, Zombie zombie, Path path, BlockPos goal) {
            if (path == null) {
                SkullMod.LOG.info("[SKULL] {} -> NO PATH (onGround={} at {},{},{})", label,
                        zombie.onGround(), zombie.getBlockX(), zombie.getBlockY(), zombie.getBlockZ());
                return;
            }
            Node end = path.getEndNode();
            boolean reached = end != null
                    && end.x == goal.getX()
                    && end.z == goal.getZ()
                    && Math.abs(end.y - goal.getY()) <= 1;

            StringBuilder route = new StringBuilder();
            for (int i = 0; i < path.getNodeCount() && i < 12; i++) {
                Node node = path.getNode(i);
                route.append('(').append(node.x).append(',').append(node.y).append(',')
                        .append(node.z).append(')');
            }
            dev.skull.variant.JumpSkill skill = dev.skull.variant.JumpSkill.of(zombie);
            SkullMod.LOG.info("[SKULL] {} skill={} flat<={} rise<={} spd={} -> {} nodes={}",
                    label, skill,
                    String.format("%.0f", skill.maxFlatSpan()),
                    String.format("%.0f", skill.maxRisingSpan()),
                    String.format("%.2f", zombie.getAttributeValue(
                            net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)),
                    reached ? "REACHED" : "stops short", path.getNodeCount());
        }

        private Zombie spawnRunner(ServerLevel level, BlockPos at, float minNerve, float maxNerve) {
            return spawn(level, at, false, minNerve, maxNerve);
        }

        private Zombie spawnClimber(ServerLevel level, BlockPos at) {
            return spawn(level, at, true, 0.0F, 1.0F);
        }

        /** Keeps drawing zombies until one of the wanted breed turns up. */
        private Zombie spawn(ServerLevel level, BlockPos at, boolean wantClimber,
                             float minNerve, float maxNerve) {
            for (int attempt = 0; attempt < 4000; attempt++) {
                Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
                if (zombie == null) {
                    return null;
                }
                float nerve = dev.skull.variant.Boldness.jump(zombie);
                if (SkullVariant.of(zombie).climbs() != wantClimber
                        || nerve < minNerve || nerve >= maxNerve) {
                    zombie.discard();
                    continue;
                }
                zombie.snapTo(at.getX() + 0.5D, at.getY(), at.getZ() + 0.5D, 0.0F, 0.0F);
                zombie.finalizeSpawn(level, level.getCurrentDifficultyAt(at),
                        EntitySpawnReason.COMMAND, null);
                level.addFreshEntity(zombie);
                return zombie;
            }
            SkullMod.LOG.warn("[SKULL] probe could not draw a {}", wantClimber ? "CLIMBER" : "RUNNER");
            return null;
        }

        private void fill(ServerLevel level, int x1, int y1, int z1, int x2, int y2, int z2) {
            for (int x = x1; x <= x2; x++) {
                for (int y = y1; y <= y2; y++) {
                    for (int z = z1; z <= z2; z++) {
                        level.setBlockAndUpdate(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
                    }
                }
            }
        }
    }
}
