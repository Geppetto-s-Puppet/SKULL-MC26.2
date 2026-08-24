package dev.skull.gpu;

import net.minecraft.core.BlockPos;

import java.util.List;

/**
 * One solved flow field: for every cell in a box, what it costs to reach the nearest seed
 * and which cell to step to next.
 *
 * <p>Immutable once published, which is what makes it safe to hand to every mob in the box
 * at once. The solver builds a new one and swaps it in; nothing reads a field that is still
 * being written.
 *
 * <p>The whole point of the shape is in {@link #next(int)}. A route is not searched for, it
 * is read: chase the pointer from wherever the mob is standing and the path falls out in as
 * many array lookups as it has steps. Two zombies cost twice as many lookups as one; two
 * hundred cost two hundred times as many lookups, and no more solving at all.
 */
public final class FlowField {

    private final int originX;
    private final int originY;
    private final int originZ;
    private final int sx;
    private final int sy;
    private final int sz;

    private final float[] cost;
    private final int[] next;

    /** What the field was solved towards, in world coordinates. */
    private final List<BlockPos> seeds;

    private final int builtAtTick;
    private final long solveNanos;
    private final int passes;

    FlowField(int originX, int originY, int originZ, int sx, int sy, int sz,
              float[] cost, int[] next, List<BlockPos> seeds,
              int builtAtTick, long solveNanos, int passes) {
        this.originX = originX;
        this.originY = originY;
        this.originZ = originZ;
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
        this.cost = cost;
        this.next = next;
        this.seeds = seeds;
        this.builtAtTick = builtAtTick;
        this.solveNanos = solveNanos;
        this.passes = passes;
    }

    public List<BlockPos> seeds() {
        return this.seeds;
    }

    public int builtAtTick() {
        return this.builtAtTick;
    }

    public long solveNanos() {
        return this.solveNanos;
    }

    public int passes() {
        return this.passes;
    }

    public int cells() {
        return this.cost.length;
    }

    public BlockPos centre() {
        return new BlockPos(this.originX + this.sx / 2,
                this.originY + this.sy / 2,
                this.originZ + this.sz / 2);
    }

    public boolean covers(BlockPos pos) {
        return cell(pos.getX(), pos.getY(), pos.getZ()) >= 0;
    }

    /** @return the linear index of a world position, or -1 if it lies outside the box. */
    public int cell(int wx, int wy, int wz) {
        int x = wx - this.originX;
        int y = wy - this.originY;
        int z = wz - this.originZ;
        if (x < 0 || y < 0 || z < 0 || x >= this.sx || y >= this.sy || z >= this.sz) {
            return -1;
        }
        return (y * this.sz + z) * this.sx + x;
    }

    public float cost(int cell) {
        return cell < 0 ? FlowSolver.UNREACHABLE : this.cost[cell];
    }

    public boolean reached(int cell) {
        return cell >= 0 && this.cost[cell] < FlowSolver.UNREACHABLE;
    }

    /** @return the cell to step to from here, or -1 at a seed or in unreached ground. */
    public int next(int cell) {
        return cell < 0 ? -1 : this.next[cell];
    }

    public int worldX(int cell) {
        return this.originX + (cell % this.sx);
    }

    public int worldY(int cell) {
        return this.originY + cell / (this.sx * this.sz);
    }

    public int worldZ(int cell) {
        return this.originZ + (cell / this.sx) % this.sz;
    }

    /**
     * Finds a cell with a route out, at or near the given position.
     *
     * <p>A mob is rarely standing exactly on the cell the solver considers walkable: it may
     * be a step into the air after a jump, halfway down a drop, or on a slab whose own cell
     * has no floor beneath it. Looking a little way down first and then up costs nothing and
     * turns "the GPU has no answer for this mob" into an answer for almost all of them.
     *
     * @return a reached cell, or -1 if there is genuinely no route from around here.
     */
    public int start(int wx, int wy, int wz, int reach) {
        for (int dy = 0; dy <= reach; dy++) {
            int down = cell(wx, wy - dy, wz);
            if (reached(down)) {
                return down;
            }
            if (dy > 0) {
                int up = cell(wx, wy + dy, wz);
                if (reached(up)) {
                    return up;
                }
            }
        }
        // Still nothing: the mob is probably in a doorway or against a wall, where its own
        // column is blocked but the one beside it is not.
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                for (int dy = 0; dy <= 1; dy++) {
                    int beside = cell(wx + dx, wy - dy, wz + dz);
                    if (reached(beside)) {
                        return beside;
                    }
                }
            }
        }
        return -1;
    }
}
