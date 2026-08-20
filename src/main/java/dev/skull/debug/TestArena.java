package dev.skull.debug;

import dev.skull.SkullMod;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Builds a course to watch zombies fail on.
 *
 * <p>A flat world tells you nothing, and a survival world gives terrain that is hard to
 * reason about after the fact. This is deliberately in between: every obstacle has a known
 * size, so when a zombie stops at one it is obvious which capability is missing.
 *
 * <p>Enable with the SKULL_ARENA environment variable. It reports its own coordinates.
 */
public final class TestArena {

    private static final BlockState DECK = Blocks.STONE_BRICKS.defaultBlockState();
    private static final BlockState MARK = Blocks.CHISELED_STONE_BRICKS.defaultBlockState();
    private static final BlockState WALL = Blocks.MOSSY_STONE_BRICKS.defaultBlockState();
    private static final BlockState ROOF = Blocks.DARK_OAK_PLANKS.defaultBlockState();

    /** Deck height above the terrain: high enough that a miss really is a miss. */
    private static final int LIFT = 6;

    /** Where the course starts, well clear of world spawn. */
    private static final int ORIGIN_X = 120;
    private static final int ORIGIN_Z = 0;

    private TestArena() {
    }

    public static void register() {
        if (System.getenv("SKULL_ARENA") == null) {
            return;
        }
        ServerTickEvents.END_SERVER_TICK.register(new Builder());
    }

    private static final class Builder implements ServerTickEvents.EndTick {
        private int tick = -1;

        @Override
        public void onEndTick(MinecraftServer server) {
            this.tick++;
            ServerLevel level = server.overworld();

            if (this.tick == 0) {
                for (int cx = 4; cx <= 14; cx++) {
                    for (int cz = -3; cz <= 4; cz++) {
                        level.setChunkForced(cx, cz, true);
                    }
                }
                return;
            }
            if (this.tick != 60) {
                return;
            }

            int base = level.getHeight(Heightmap.Types.MOTION_BLOCKING, ORIGIN_X, ORIGIN_Z) + LIFT;
            buildFlatGaps(level, base, 0);
            buildRisingGaps(level, base, 8);
            buildDiagonals(level, base, 16);
            buildStaircaseIslands(level, base, 24);
            buildClimberWalls(level, base, 32);
            buildCoveredRun(level, base, 40);
            buildStartPad(level, base);

            SkullMod.LOG.info("[SKULL] test arena built. /tp {} {} {}", ORIGIN_X - 6, base + 1, ORIGIN_Z);
            SkullMod.LOG.info("[SKULL] lanes from z={}: flat gaps, rising gaps, diagonals,"
                    + " stair islands, climber walls, covered run", ORIGIN_Z);
        }

        /** A landing pad wide enough to stand on and watch from. */
        private void buildStartPad(ServerLevel level, int base) {
            fill(level, ORIGIN_X - 9, base, ORIGIN_Z - 3, ORIGIN_X - 1, base, ORIGIN_Z + 45, DECK);
        }

        /** Gaps of 1 to 5 empty blocks. Only the last should be impossible. */
        private void buildFlatGaps(ServerLevel level, int base, int lane) {
            int x = ORIGIN_X;
            int z = ORIGIN_Z + lane;
            for (int gap = 1; gap <= 5; gap++) {
                platform(level, x, base, z, 3, MARK);
                x += 3 + gap;
            }
            platform(level, x, base, z, 3, DECK);
        }

        /** The same gaps, but landing one block higher each time. */
        private void buildRisingGaps(ServerLevel level, int base, int lane) {
            int x = ORIGIN_X;
            int z = ORIGIN_Z + lane;
            int y = base;
            for (int gap = 1; gap <= 4; gap++) {
                platform(level, x, y, z, 3, MARK);
                x += 3 + gap;
                y += 1;
            }
            platform(level, x, y, z, 3, DECK);
        }

        /** Staggered pads: reachable only by jumping off the compass axes. */
        private void buildDiagonals(ServerLevel level, int base, int lane) {
            int x = ORIGIN_X;
            int z = ORIGIN_Z + lane;
            for (int step = 0; step < 5; step++) {
                platform(level, x, base, z, 2, MARK);
                x += 4;
                z += (step % 2 == 0) ? 3 : -3;
            }
            platform(level, x, base, z, 3, DECK);
        }

        /** Small towers of different heights: a mix of step-ups, hops and climbs. */
        private void buildStaircaseIslands(ServerLevel level, int base, int lane) {
            int x = ORIGIN_X;
            int z = ORIGIN_Z + lane;
            int[] heights = {0, 2, 1, 3, 2, 4};
            for (int height : heights) {
                fill(level, x, base, z - 1, x + 1, base + height, z + 1, DECK);
                x += 4;
            }
            platform(level, x, base + 4, z, 3, DECK);
        }

        /** Sheer faces of 3, 5 and 8 blocks with a goal on top: Climber territory. */
        private void buildClimberWalls(ServerLevel level, int base, int lane) {
            int x = ORIGIN_X;
            int z = ORIGIN_Z + lane;
            for (int height : new int[]{3, 5, 8}) {
                fill(level, x, base, z - 2, x + 1, base + height, z + 2, WALL);
                fill(level, x - 1, base, z - 2, x - 1, base, z + 2, DECK);
                platform(level, x + 2, base + height, z, 2, MARK);
                x += 8;
            }
        }

        /** A low corridor with holes in the floor: jumps under a ceiling. */
        private void buildCoveredRun(ServerLevel level, int base, int lane) {
            int z = ORIGIN_Z + lane;
            int x0 = ORIGIN_X;
            int x1 = ORIGIN_X + 26;
            fill(level, x0, base, z - 2, x1, base, z + 2, DECK);
            fill(level, x0, base + 3, z - 2, x1, base + 3, z + 2, ROOF);
            // Punch gaps in the floor so the run has to be jumped, ceiling and all.
            for (int gap = 2; gap <= 4; gap++) {
                int start = x0 + (gap - 1) * 8;
                fill(level, start, base, z - 2, start + gap - 1, base, z + 2,
                        Blocks.AIR.defaultBlockState());
            }
        }

        private void platform(ServerLevel level, int x, int y, int z, int size, BlockState state) {
            int half = size / 2;
            fill(level, x, y, z - half, x + size - 1, y, z + half, state);
        }

        private void fill(ServerLevel level, int x1, int y1, int z1, int x2, int y2, int z2,
                          BlockState state) {
            for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++) {
                for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) {
                    for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) {
                        level.setBlockAndUpdate(new BlockPos(x, y, z), state);
                    }
                }
            }
        }
    }
}
