package dev.skull.debug;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The whole climbing repertoire as one course, built from a single description.
 *
 * <p>Four things have to work, and each is the only way past its own section: climb the
 * column; get round the collar half way up, which overhangs on every side, so whichever
 * face is being held has to be left and rejoined above it; cross the bridge at the top; and
 * then reach a block hanging on its own in the air beside the bridge, which can only be
 * done by taking hold of the bridge's underside, moving along it, and letting go over the
 * right spot.
 *
 * <p>Lives here rather than inside the probe because two things build it -- the probe, to
 * ask whether a route exists at all, and {@code /skull course}, to put it in front of a
 * player so the answer can be watched. Those two disagreeing would make every disagreement
 * between them meaningless.
 */
public final class Gauntlet {

    private static final BlockState DECK = Blocks.STONE_BRICKS.defaultBlockState();
    private static final BlockState MARK = Blocks.REDSTONE_BLOCK.defaultBlockState();

    /** Where a creature starts, and the one block it has to end up standing on. */
    public record Course(BlockPos start, BlockPos goal) {
    }

    private Gauntlet() {
    }

    /**
     * @param origin floor level at the near left corner; the course is built up and away
     *               from it in +x and +z.
     */
    public static Course build(LevelAccessor level, BlockPos origin) {
        int x0 = origin.getX();
        int base = origin.getY();
        int z0 = origin.getZ();
        int px = x0 + 3;
        int by = base + 9;

        // Somewhere to start, running up to the foot of the column.
        fill(level, x0 - 1, base, z0 - 1, px - 1, base, z0 + 1, DECK);
        fill(level, px, base, z0, px, by, z0, DECK);
        // The collar: an overhang on all four faces.
        fill(level, px - 1, base + 4, z0 - 1, px + 1, base + 4, z0 + 1, DECK);
        // The bridge off the top.
        fill(level, px, by, z0 + 1, px, by, z0 + 8, DECK);

        // The landing: one block on its own, under the far end of the bridge and to one
        // side of it. Nothing else is within reach of it.
        BlockPos landing = new BlockPos(px + 1, by - 3, z0 + 7);
        set(level, landing, MARK);

        BlockPos start = new BlockPos(x0, base, z0);
        set(level, start, MARK);

        return new Course(start.above(), landing.above());
    }

    private static void fill(LevelAccessor level, int x1, int y1, int z1,
                             int x2, int y2, int z2, BlockState state) {
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++) {
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) {
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) {
                    set(level, new BlockPos(x, y, z), state);
                }
            }
        }
    }

    private static void set(LevelAccessor level, BlockPos at, BlockState state) {
        level.setBlock(at, state, 3);
    }
}
