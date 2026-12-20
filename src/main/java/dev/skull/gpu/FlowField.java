package dev.skull.gpu;

import dev.skull.hunt.Census;
import net.minecraft.core.BlockPos;

import java.util.List;

/**
 * One solved flow field: for every cell in a box, what it costs to reach the nearest victim
 * and which cell to step to next.
 *
 * <p>Immutable once published, which is what makes it safe to hand to every mob in the box
 * at once. The solver builds a new one and swaps it in; nothing reads a field that is still
 * being written.
 *
 * <p>The whole point of the shape is in {@link #next}. A route is not searched for, it is
 * read: chase the pointer from wherever the mob is standing and the path falls out in as
 * many array lookups as it has steps. Two zombies cost twice as many lookups as one; two
 * hundred cost two hundred times as many lookups, and no more solving at all.
 *
 * <p>Several of them are solved over the same terrain, because the mod's creatures do not all
 * move the same way. A field that hands out four-block jumps is wrong for a Hound, which
 * cannot make one; a field that refuses them is wrong for a Runner, which was built to; and
 * neither has heard of a ceiling. One more answer costs one more solve on a device that was
 * idle anyway, and it is the difference between a route a mob can follow and a route it
 * stands in front of. See {@link Gait}.
 */
public final class FlowField {

    /**
     * How a creature gets about, and therefore which solution it reads.
     *
     * <p>One per way of moving, not one per creature. The spread inside each is handled by
     * checking the individual against the steps it is actually offered -- see {@code GpuPath}
     * -- because the alternative is a field per zombie, which is the per-agent search this
     * whole design exists to stop doing.
     *
     * <p>The order is the kernel's: {@code GAIT_*} in native/skull_flow.cu.
     */
    public enum Gait {
        /** Walks, steps up one, drops. Hounds, Draggers, anything vanilla-footed. */
        WALK,
        /** All of that, plus the gap jumps a Runner is built for. */
        LEAP,
        /** Walks, and treats a wall or the underside of a roof as more floor. Climbers, Stalkers. */
        CLIMB,
        /** Walks, and pays extra for anywhere the quarry can see. Flankers. */
        STEALTH,
        /** Water and nothing else. Leeches. */
        SWIM;

        public static final Gait[] ALL = values();

        /**
         * Whether this one is solved every time rather than only while something is asking.
         * Those two are what a horde is made of; the rest are breeds that may not be about.
         */
        boolean always() {
            return this == WALK || this == LEAP;
        }
    }

    private final int originX;
    private final int originY;
    private final int originZ;
    private final int sx;
    private final int sy;
    private final int sz;

    /** Indexed by {@link Gait#ordinal()}, and null for a gait this field was not solved for. */
    private final float[][] cost;
    private final int[][] next;

    /** What the field was solved towards: the victims themselves, not just their cells. */
    private final List<Census.Hunted> seeds;

    private final int builtAtTick;
    private final long solveNanos;
    private final int passes;

    FlowField(int originX, int originY, int originZ, int sx, int sy, int sz,
              float[][] cost, int[][] next, List<Census.Hunted> seeds,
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

    public List<Census.Hunted> seeds() {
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
        return this.sx * this.sy * this.sz;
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

    /** Whether this field has an answer for this way of moving at all. */
    public boolean solved(Gait gait) {
        return this.cost[gait.ordinal()] != null;
    }

    public float cost(Gait gait, int cell) {
        return cell < 0 || !solved(gait) ? FlowSolver.UNREACHABLE : this.cost[gait.ordinal()][cell];
    }

    public boolean reached(Gait gait, int cell) {
        return cost(gait, cell) < FlowSolver.UNREACHABLE;
    }

    /** @return the cell to step to from here, or -1 at a seed or in unreached ground. */
    public int next(Gait gait, int cell) {
        return cell < 0 || !solved(gait) ? -1 : this.next[gait.ordinal()][cell];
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
    public int start(Gait gait, int wx, int wy, int wz, int reach) {
        for (int dy = 0; dy <= reach; dy++) {
            int down = cell(wx, wy - dy, wz);
            if (reached(gait, down)) {
                return down;
            }
            if (dy > 0) {
                int up = cell(wx, wy + dy, wz);
                if (reached(gait, up)) {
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
                    if (reached(gait, beside)) {
                        return beside;
                    }
                }
            }
        }
        return -1;
    }
}
