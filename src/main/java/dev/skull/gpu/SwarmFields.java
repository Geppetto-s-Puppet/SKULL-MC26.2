package dev.skull.gpu;

import dev.skull.SkullConfig;
import dev.skull.SkullMod;
import dev.skull.spawn.SkullMob;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.material.FluidState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Keeps a flow field solved and current for every place worth having one, and hands routes
 * out of it to whoever asks.
 *
 * <p>Three phases, and each is on the thread that can afford it:
 *
 * <ul>
 *   <li><b>Scan</b> is on the server thread, because block states may only be read there.
 *       It is sliced across ticks -- a fixed number of chunk sections each -- so the cost
 *       is a fraction of a millisecond per tick rather than a visible stall once a second.
 *       Sections that are pure air are recognised as such and skipped whole, which is most
 *       of the box above ground.</li>
 *   <li><b>Solve</b> is on one worker thread and on the GPU. Nothing waits for it. The
 *       finished fields are swapped in on a later tick, which is the double buffering the
 *       whole design turns on: blocking a tick on the device would give back in TPS
 *       everything the field wins in pathfinding.</li>
 *   <li><b>Read</b> is on the server thread again and is a pointer chase, which is the
 *       point of all of it.</li>
 * </ul>
 *
 * <p>Fields are built around what is being hunted, one per cluster of victims, and only
 * where something is actually hunting. Nothing is solved speculatively: the device is not
 * free, and a field nobody reads is the most expensive thing it could be doing.
 */
public final class SwarmFields {

    private static final Map<ResourceKey<Level>, SwarmFields> BY_LEVEL = new ConcurrentHashMap<>();

    private static volatile ExecutorService solver;

    private static final AtomicLong SOLVED = new AtomicLong();
    private static final AtomicLong SERVED = new AtomicLong();
    private static final AtomicLong FAILED = new AtomicLong();
    private static volatile long lastSolveNanos;
    private static volatile long lastScanNanos;
    private static volatile int lastPasses;

    /** Live fields, replaced wholesale. Read from the server thread, written from it too. */
    private volatile List<FlowField> published = List.of();

    /** The build in progress on the server thread, or null between cycles. */
    private List<Build> scanning;
    private int scanCursor;

    private Future<List<FlowField>> pending;

    /**
     * When the last cycle began. A long, and that is not fussiness: as an int seeded to
     * {@code Integer.MIN_VALUE} the very first {@code tick - cycleStartedAt} overflows to a
     * negative number, the interval test never passes, and no field is ever built -- silently,
     * with the GPU reporting itself ready and every mob quietly still on A*.
     */
    private long cycleStartedAt = Long.MIN_VALUE / 4;

    private SwarmFields() {
    }

    // --- the tick ------------------------------------------------------------------

    public static void tick(MinecraftServer server) {
        if (!SkullConfig.enabled || !SkullConfig.gpu) {
            if (!BY_LEVEL.isEmpty()) {
                clear();
            }
            return;
        }
        if (!FlowSolver.ready()) {
            return;
        }
        for (ServerLevel level : server.getAllLevels()) {
            BY_LEVEL.computeIfAbsent(level.dimension(), key -> new SwarmFields())
                    .tickLevel(level, server.getTickCount());
        }
    }

    /** Drops every field and stops the worker. Called when the GPU is switched off. */
    public static void clear() {
        BY_LEVEL.clear();
        ExecutorService running = solver;
        if (running != null) {
            solver = null;
            running.shutdownNow();
        }
    }

    private void tickLevel(ServerLevel level, int tick) {
        collect(tick);
        if (this.scanning != null) {
            scanSlice(level, tick);
            return;
        }
        if (this.pending != null) {
            return;
        }
        if (tick - this.cycleStartedAt < SkullConfig.gpuRebuildInterval) {
            return;
        }
        this.cycleStartedAt = tick;
        List<Build> builds = plan(level);
        if (builds.isEmpty()) {
            this.published = List.of();
            return;
        }
        this.scanning = builds;
        this.scanCursor = 0;
    }

    /** Picks up a finished solve and swaps its fields in. */
    private void collect(int tick) {
        if (this.pending == null || !this.pending.isDone()) {
            return;
        }
        try {
            List<FlowField> fields = this.pending.get();
            if (!fields.isEmpty()) {
                this.published = fields;
            }
        } catch (Exception failure) {
            FAILED.incrementAndGet();
            SkullMod.LOG.warn("[SKULL] flow solve failed", failure);
        } finally {
            this.pending = null;
        }
    }

    // --- planning ------------------------------------------------------------------

    /**
     * Decides which boxes are worth solving this cycle.
     *
     * <p>Fields are seeded on what the mobs are actually hunting, not on players. Those are
     * usually the same thing and the distinction still earns its keep three times over: a
     * horde chasing a villager gets a field, a player nobody has noticed yet does not cost
     * one, and the busiest quarry is solved first when there are more of them than there is
     * budget for. A field is only ever built because something is hunting -- which is the
     * only condition under which it would be read.
     *
     * <p>Several quarries in one box cost nothing extra. Multi-source is what the solver
     * does anyway: every cell takes the nearest seed, so one field serves a horde split
     * between two victims as cheaply as it serves a horde chasing one.
     */
    private List<Build> plan(ServerLevel level) {
        int radius = Math.max(16, SkullConfig.gpuFieldRadius);
        int height = Math.max(16, SkullConfig.gpuFieldHeight);

        Map<BlockPos, Integer> hunted = quarries(level);
        if (hunted.isEmpty()) {
            return List.of();
        }
        // Busiest first, so that when there is not budget for every quarry the ones that
        // go without are the ones with least chasing them.
        List<Map.Entry<BlockPos, Integer>> ranked = new ArrayList<>(hunted.entrySet());
        ranked.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));

        List<Build> builds = new ArrayList<>();
        for (Map.Entry<BlockPos, Integer> entry : ranked) {
            BlockPos at = entry.getKey();
            Build joined = null;
            for (Build build : builds) {
                if (build.wouldCover(at, radius)) {
                    joined = build;
                    break;
                }
            }
            if (joined != null) {
                joined.seeds.add(at);
                continue;
            }
            if (builds.size() >= SkullConfig.gpuMaxFields) {
                continue;
            }
            builds.add(new Build(at, radius, height));
        }
        return builds;
    }

    /**
     * Every victim a SKULL mob currently has, and how many are after it.
     *
     * <p>One sweep of the level's entities per rebuild, which at a horde's scale is the
     * cheapest thing in this file -- and it is the sweep that makes the whole arrangement
     * demand-driven rather than guessing where the action is.
     */
    private static Map<BlockPos, Integer> quarries(ServerLevel level) {
        Map<BlockPos, Integer> hunted = new java.util.HashMap<>();
        for (Mob mob : level.getEntities(EntityTypeTest.forClass(Mob.class),
                candidate -> candidate.isAlive() && SkullMob.isOurs(candidate)
                        && candidate.getTarget() != null && candidate.getTarget().isAlive())) {
            LivingEntity quarry = mob.getTarget();
            if (quarry instanceof Player player && (player.isSpectator() || player.isCreative())) {
                continue;
            }
            hunted.merge(quarry.blockPosition(), 1, Integer::sum);
        }
        return hunted;
    }

    // --- scanning ------------------------------------------------------------------

    /**
     * Reads a slice of the world into the flag arrays. Only chunks already loaded are read;
     * anything else stays solid, which is the honest answer -- a mob must not be routed
     * through terrain that does not exist yet.
     */
    private void scanSlice(ServerLevel level, int tick) {
        long began = System.nanoTime();
        int budget = Math.max(1, SkullConfig.gpuSectionsPerTick);
        while (budget > 0 && this.scanCursor < this.scanning.size()) {
            Build build = this.scanning.get(this.scanCursor);
            int done = build.scan(level, budget);
            budget -= done;
            if (build.finished()) {
                this.scanCursor++;
            }
        }
        lastScanNanos = System.nanoTime() - began;
        if (this.scanCursor < this.scanning.size()) {
            return;
        }
        List<Build> ready = this.scanning;
        this.scanning = null;
        this.scanCursor = 0;
        this.pending = executor().submit(() -> solveAll(ready, tick));
    }

    private static ExecutorService executor() {
        ExecutorService running = solver;
        if (running == null) {
            synchronized (SwarmFields.class) {
                running = solver;
                if (running == null) {
                    running = Executors.newSingleThreadExecutor(job -> {
                        Thread thread = new Thread(job, "SKULL flow solver");
                        thread.setDaemon(true);
                        // Below the server thread: this is work that is allowed to be late.
                        thread.setPriority(Thread.NORM_PRIORITY - 1);
                        return thread;
                    });
                    solver = running;
                }
            }
        }
        return running;
    }

    // --- solving -------------------------------------------------------------------

    private static List<FlowField> solveAll(List<Build> builds, int tick) {
        List<FlowField> fields = new ArrayList<>(builds.size());
        for (Build build : builds) {
            FlowField field = build.solve(tick);
            if (field != null) {
                fields.add(field);
            }
        }
        return fields;
    }

    // --- reading -------------------------------------------------------------------

    /**
     * @return the field covering this position whose seeds are nearest, or null if the mob
     *         is standing outside every field or every field has gone stale.
     */
    public static FlowField fieldFor(ServerLevel level, BlockPos at) {
        SwarmFields state = BY_LEVEL.get(level.dimension());
        if (state == null) {
            return null;
        }
        List<FlowField> fields = state.published;
        int now = level.getServer().getTickCount();
        FlowField best = null;
        double bestDistance = Double.MAX_VALUE;
        for (FlowField field : fields) {
            if (now - field.builtAtTick() > SkullConfig.gpuFieldMaxAge) {
                continue;
            }
            if (!field.covers(at)) {
                continue;
            }
            double distance = field.centre().distSqr(at);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = field;
            }
        }
        return best;
    }

    /** @return a seed of this field that answers one of the requested goals, or null. */
    public static BlockPos matchingSeed(FlowField field, Set<BlockPos> goals) {
        double slack = SkullConfig.gpuGoalSlack * SkullConfig.gpuGoalSlack;
        BlockPos best = null;
        double bestDistance = slack;
        for (BlockPos seed : field.seeds()) {
            for (BlockPos goal : goals) {
                double distance = seed.distSqr(goal);
                if (distance <= bestDistance) {
                    bestDistance = distance;
                    best = goal;
                }
            }
        }
        return best;
    }

    public static void served() {
        SERVED.incrementAndGet();
    }

    // --- status --------------------------------------------------------------------

    /** What the field system has been doing, a line at a time, for {@code /skull gpu}. */
    public static List<String> report() {
        int fields = 0;
        long cells = 0;
        for (SwarmFields state : BY_LEVEL.values()) {
            for (FlowField field : state.published) {
                fields++;
                cells += field.cells();
            }
        }
        return List.of(
                "fields " + fields + " covering " + cells + " cells"
                        + "  (" + SkullConfig.gpuFieldRadius * 2 + "x" + SkullConfig.gpuFieldHeight
                        + "x" + SkullConfig.gpuFieldRadius * 2 + " each)",
                "solves " + SOLVED.get() + "  routes served " + SERVED.get()
                        + "  failures " + FAILED.get(),
                String.format("last solve %.2f ms in %d passes, last scan slice %.2f ms",
                        lastSolveNanos / 1.0e6, lastPasses, lastScanNanos / 1.0e6));
    }

    // --- one box -------------------------------------------------------------------

    /**
     * A single field under construction: the box, the flag array being filled, the list of
     * chunk sections still to read, and finally the solve.
     */
    private static final class Build {

        private final int ox;
        private final int oy;
        private final int oz;
        private final int sx;
        private final int sy;
        private final int sz;
        private final byte[] flags;
        private final List<BlockPos> seeds = new ArrayList<>(2);

        /**
         * The chunk sections this box overlaps, held as the corner of a regular grid rather
         * than a list. Sections are visited in cursor order and the coordinates fall out of
         * the index, which saves building and carrying an array of a few hundred longs for
         * every field, every second.
         */
        private final int minCx;
        private final int minCz;
        private final int minSy;
        private final int countCz;
        private final int countSy;
        private final int sectionCount;
        private int cursor;

        Build(BlockPos centre, int radius, int height) {
            this.sx = radius * 2;
            this.sz = radius * 2;
            this.sy = height;
            this.ox = centre.getX() - radius;
            this.oz = centre.getZ() - radius;
            this.oy = centre.getY() - height / 2;
            this.flags = new byte[this.sx * this.sy * this.sz];
            // Solid by default: whatever is not read is not known, and unknown ground is a
            // wall. The alternative -- assuming air -- routes hordes into ungenerated chunks.
            java.util.Arrays.fill(this.flags, FlowSolver.SOLID);
            this.seeds.add(centre);

            this.minCx = this.ox >> 4;
            this.minCz = this.oz >> 4;
            this.minSy = this.oy >> 4;
            int countCx = ((this.ox + this.sx - 1) >> 4) - this.minCx + 1;
            this.countCz = ((this.oz + this.sz - 1) >> 4) - this.minCz + 1;
            this.countSy = ((this.oy + this.sy - 1) >> 4) - this.minSy + 1;
            this.sectionCount = countCx * this.countCz * this.countSy;
        }

        boolean wouldCover(BlockPos pos, int radius) {
            return Math.abs(pos.getX() - (this.ox + radius)) < radius - 8
                    && Math.abs(pos.getZ() - (this.oz + radius)) < radius - 8
                    && Math.abs(pos.getY() - (this.oy + this.sy / 2)) < this.sy / 2 - 4;
        }

        boolean finished() {
            return this.cursor >= this.sectionCount;
        }

        /** @return how many sections were actually processed, at most {@code budget}. */
        int scan(ServerLevel level, int budget) {
            int done = 0;
            while (done < budget && this.cursor < this.sectionCount) {
                readSection(level, this.cursor++);
                done++;
            }
            return done;
        }

        private void readSection(ServerLevel level, int at) {
            int perColumn = this.countCz * this.countSy;
            int cx = this.minCx + at / perColumn;
            int rest = at % perColumn;
            int cz = this.minCz + rest / this.countSy;
            int sy = this.minSy + rest % this.countSy;

            int baseX = cx << 4;
            int baseY = sy << 4;
            int baseZ = cz << 4;
            int fromX = Math.max(this.ox, baseX);
            int toX = Math.min(this.ox + this.sx, baseX + 16);
            int fromY = Math.max(this.oy, baseY);
            int toY = Math.min(this.oy + this.sy, baseY + 16);
            int fromZ = Math.max(this.oz, baseZ);
            int toZ = Math.min(this.oz + this.sz, baseZ + 16);
            if (fromX >= toX || fromY >= toY || fromZ >= toZ) {
                return;
            }

            // Above the world is open sky, and a Climber on a tower is entitled to know it.
            if (baseY >= level.getMaxY()) {
                fill(fromX, toX, fromY, toY, fromZ, toZ, (byte) 0);
                return;
            }
            LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
            if (chunk == null) {
                // Not loaded. Left solid, so nothing routes through it.
                return;
            }
            int index = level.getSectionIndexFromSectionY(sy);
            if (index < 0 || index >= chunk.getSections().length) {
                return;
            }
            LevelChunkSection section = chunk.getSection(index);
            if (section.hasOnlyAir()) {
                fill(fromX, toX, fromY, toY, fromZ, toZ, (byte) 0);
                return;
            }
            for (int y = fromY; y < toY; y++) {
                for (int z = fromZ; z < toZ; z++) {
                    int row = ((y - this.oy) * this.sz + (z - this.oz)) * this.sx - this.ox;
                    for (int x = fromX; x < toX; x++) {
                        BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                        this.flags[row + x] = classify(state);
                    }
                }
            }
        }

        private void fill(int fromX, int toX, int fromY, int toY, int fromZ, int toZ, byte value) {
            for (int y = fromY; y < toY; y++) {
                for (int z = fromZ; z < toZ; z++) {
                    int row = ((y - this.oy) * this.sz + (z - this.oz)) * this.sx - this.ox;
                    java.util.Arrays.fill(this.flags, row + fromX, row + toX, value);
                }
            }
        }

        FlowField solve(int tick) {
            int[] seedCells = seedCells();
            if (seedCells.length == 0) {
                return null;
            }
            int cells = this.sx * this.sy * this.sz;
            float[] cost = new float[cells];
            int[] next = new int[cells];
            long began = System.nanoTime();
            int passes = FlowSolver.solve(this.flags, this.sx, this.sy, this.sz,
                    seedCells, cost, next,
                    SkullConfig.gpuMaxDrop, SkullConfig.gpuMaxPasses,
                    SkullConfig.fallCostPerBlock, SkullConfig.jumpCostBase,
                    (float) SkullConfig.gpuFluidCost, (float) SkullConfig.gpuMaxJumpSpan);
            long took = System.nanoTime() - began;
            if (passes < 0) {
                FAILED.incrementAndGet();
                return null;
            }
            SOLVED.incrementAndGet();
            lastSolveNanos = took;
            lastPasses = passes;
            return new FlowField(this.ox, this.oy, this.oz, this.sx, this.sy, this.sz,
                    cost, next, List.copyOf(this.seeds), tick, took, passes);
        }

        /**
         * Snaps each seed to a cell a mob could actually stand on.
         *
         * <p>A player is usually standing on one already, but not while jumping, swimming or
         * halfway down a ladder, and a seed in mid-air is a seed nothing can flow to -- the
         * relaxation only ever steps between standable cells. Rather than solve a field that
         * is empty, look down for the ground the player is over.
         */
        private int[] seedCells() {
            List<Integer> found = new ArrayList<>(this.seeds.size());
            for (BlockPos seed : this.seeds) {
                int x = seed.getX() - this.ox;
                int z = seed.getZ() - this.oz;
                if (x < 1 || z < 1 || x >= this.sx - 1 || z >= this.sz - 1) {
                    continue;
                }
                for (int dy = 0; dy <= SkullConfig.gpuSeedReach; dy++) {
                    int y = seed.getY() - this.oy - dy;
                    if (y < 1 || y >= this.sy - 2) {
                        continue;
                    }
                    int cell = (y * this.sz + z) * this.sx + x;
                    if (standable(cell)) {
                        found.add(cell);
                        break;
                    }
                }
            }
            int[] out = new int[found.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = found.get(i);
            }
            return out;
        }

        /** The same test k_mask makes on the device, for the handful of cells that need it here. */
        private boolean standable(int cell) {
            int layer = this.sx * this.sz;
            byte here = this.flags[cell];
            byte above = this.flags[cell + layer];
            byte below = this.flags[cell - layer];
            return (here & (FlowSolver.SOLID | FlowSolver.DANGER)) == 0
                    && (above & (FlowSolver.SOLID | FlowSolver.DANGER)) == 0
                    && (below & FlowSolver.SOLID) != 0;
        }
    }

    /**
     * One block, reduced to the three bits the kernel cares about. Everything else about a
     * block state -- what it is, what it drops, whether it is a door -- is the CPU search's
     * business, not the field's.
     */
    private static byte classify(BlockState state) {
        byte value = 0;
        if (state.blocksMotion()) {
            value |= FlowSolver.SOLID;
        }
        FluidState fluid = state.getFluidState();
        if (!fluid.isEmpty()) {
            value |= fluid.is(FluidTags.LAVA) ? FlowSolver.DANGER : FlowSolver.FLUID;
        }
        if (state.is(BlockTags.FIRE)
                || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CACTUS)
                || state.is(Blocks.SWEET_BERRY_BUSH)
                || state.is(Blocks.POWDER_SNOW)) {
            value |= FlowSolver.DANGER;
        }
        return value;
    }
}
