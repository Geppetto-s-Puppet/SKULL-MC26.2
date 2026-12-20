package dev.skull.gpu;

import dev.skull.SkullConfig;
import dev.skull.SkullMod;
import dev.skull.debug.Timings;
import dev.skull.hunt.Census;
import dev.skull.hunt.HuntBlackboard;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Keeps a flow field solved and current wherever something is being hunted, and hands routes
 * out of it to whoever asks.
 *
 * <p>Three phases, and each is on the thread that can afford it:
 *
 * <ul>
 *   <li><b>Scan</b> is on the server thread, because block states may only be read there.
 *       It is the only part of this that costs the tick anything, so almost all of the
 *       engineering here is about not doing it. A box keeps its terrain between solves and
 *       is only re-read where the world actually changed; a fight that stays in one place
 *       re-reads nothing at all, indefinitely.</li>
 *   <li><b>Solve</b> is on one worker thread and on the GPU. Nothing waits for it. The
 *       finished fields are swapped in on a later tick, which is the double buffering the
 *       whole design turns on: blocking a tick on the device would give back in TPS
 *       everything the field wins in pathfinding.</li>
 *   <li><b>Read</b> is on the server thread again and is a pointer chase, which is the
 *       point of all of it.</li>
 * </ul>
 *
 * <p>Boxes persist between cycles and are matched back to the victims they were built for,
 * rather than being rebuilt from scratch each time. That is what makes the terrain reusable:
 * an origin that does not move is an array that does not need refilling. The origin is
 * snapped to a coarse grid so that ordinary walking about does not move it either.
 */
public final class SwarmFields {

    private static final Map<ResourceKey<Level>, SwarmFields> BY_LEVEL = new ConcurrentHashMap<>();

    private static volatile ExecutorService solver;

    private static final AtomicLong SOLVED = new AtomicLong();
    private static final AtomicLong FAILED = new AtomicLong();
    private static final AtomicLong SECTIONS_READ = new AtomicLong();
    private static volatile long lastSolveNanos;
    private static volatile long lastScanNanos;
    private static volatile int lastPasses;

    /** Live fields, replaced wholesale. Read and written on the server thread. */
    private volatile List<FlowField> published = List.of();

    /** Boxes that survive between cycles, so their terrain can be reused. */
    private final List<Box> boxes = new ArrayList<>();

    /** The boxes being scanned this cycle, in order; null between cycles. */
    private List<Box> scanning;
    private int scanCursor;

    private Future<List<FlowField>> pending;

    /**
     * When each way of moving was last asked for here, indexed by gait. What decides whether
     * it is worth solving: a Climber that has not turned up should cost nothing.
     */
    private final long[] askedAt = new long[FlowField.Gait.ALL.length];

    {
        java.util.Arrays.fill(this.askedAt, Long.MIN_VALUE / 4);
    }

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
            // No test for players here on purpose. A field is only ever built because
            // something is being hunted, which already means there are mobs and therefore
            // loaded chunks; an empty dimension falls out at the census with no work done.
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

    /**
     * A block changed. Marks the section it sits in for re-reading, in whichever boxes cover
     * it, and does nothing at all if none do.
     *
     * <p>Called from every block placement in the world, so it is written to be cheap in the
     * overwhelmingly common case of the block being nowhere near a field: a handful of
     * integer comparisons against at most a few boxes, and no allocation.
     */
    public static void blockChanged(ServerLevel level, BlockPos pos) {
        if (!SkullConfig.enabled || !SkullConfig.gpu || BY_LEVEL.isEmpty()) {
            return;
        }
        SwarmFields state = BY_LEVEL.get(level.dimension());
        if (state == null) {
            return;
        }
        List<Box> boxes = state.boxes;
        for (int i = 0; i < boxes.size(); i++) {
            boxes.get(i).markDirty(pos);
        }
    }

    private void tickLevel(ServerLevel level, int tick) {
        long at = Timings.begin();
        collect();
        Timings.end(Timings.Phase.FLOW_ADMIN, at);

        if (this.scanning != null) {
            at = Timings.begin();
            scanSlice(level, tick);
            Timings.end(Timings.Phase.FLOW_SCAN, at);
            return;
        }
        if (this.pending != null || tick - this.cycleStartedAt < SkullConfig.gpuRebuildInterval) {
            return;
        }

        at = Timings.begin();
        this.cycleStartedAt = tick;
        List<Box> wanted = plan(level, tick);
        if (wanted.isEmpty()) {
            this.published = List.of();
        } else {
            this.scanning = wanted;
            this.scanCursor = 0;
        }
        Timings.end(Timings.Phase.FLOW_ADMIN, at);
    }

    /** Picks up a finished solve and swaps its fields in. */
    private void collect() {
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
     * Decides which boxes are worth solving this cycle, reusing the ones already standing.
     *
     * <p>Fields are seeded on what the mobs are actually hunting, not on players. Those are
     * usually the same thing and the distinction still earns its keep three times over: a
     * horde chasing a villager gets a field, a player nobody has noticed yet does not cost
     * one, and the busiest victim is solved first when there are more of them than there is
     * budget for.
     *
     * <p>Several victims in one box cost nothing extra. Multi-source is what the solver does
     * anyway: every cell takes the nearest seed, so one field serves a horde split between
     * two victims as cheaply as it serves a horde chasing one.
     */
    private List<Box> plan(ServerLevel level, int tick) {
        int radius = Math.max(16, SkullConfig.gpuFieldRadius);
        int height = Math.max(16, SkullConfig.gpuFieldHeight);

        Map<Integer, Census.Hunted> hunted = Census.of(level).hunted();
        if (hunted.isEmpty()) {
            this.boxes.clear();
            return List.of();
        }
        // Busiest first, so that when there is not budget for every victim the ones that go
        // without are the ones with least chasing them.
        List<Census.Hunted> ranked = new ArrayList<>(hunted.values());
        ranked.sort((a, b) -> Integer.compare(b.hunters(), a.hunters()));

        for (Box box : this.boxes) {
            box.beginCycle();
        }

        List<Box> wanted = new ArrayList<>();
        for (Census.Hunted quarry : ranked) {
            BlockPos at = quarry.at();
            Box joined = null;
            for (Box box : wanted) {
                if (box.wouldCover(at)) {
                    joined = box;
                    break;
                }
            }
            if (joined != null) {
                joined.addSeed(quarry);
                continue;
            }
            if (wanted.size() >= SkullConfig.gpuMaxFields) {
                continue;
            }
            // A box whose victim is still comfortably inside it keeps its terrain, and that
            // is the whole saving: a box that does not move is four hundred thousand block
            // reads that do not happen. The test is drift from the centre rather than
            // nearness to the edge, because a box is only useful for the mobs converging on
            // it from every side -- letting the victim wander to the rim would leave the
            // creatures behind them covered and the ones in front of them not.
            Box reused = null;
            for (Box box : this.boxes) {
                if (!wanted.contains(box) && box.wellCentred(at)) {
                    reused = box;
                    break;
                }
            }
            if (reused == null) {
                reused = recycle(wanted, radius, height);
                reused.reposition(level, at, radius, height);
            }
            reused.addSeed(quarry);
            wanted.add(reused);
        }

        // Boxes nothing is using any more are kept rather than dropped, so that a victim
        // reappearing near where one already stands gets its terrain back for free.
        this.boxes.removeIf(box -> !wanted.contains(box)
                && tick - box.lastWantedAt() > SkullConfig.gpuBoxKeepTicks);
        for (Box box : wanted) {
            box.markWanted(tick);
            box.prepareScan(tick);
            if (!this.boxes.contains(box)) {
                this.boxes.add(box);
            }
        }
        return wanted;
    }

    /** An idle box to move, or a new one if every standing box is in use this cycle. */
    private Box recycle(List<Box> wanted, int radius, int height) {
        for (Box box : this.boxes) {
            if (!wanted.contains(box) && box.fits(radius, height)) {
                return box;
            }
        }
        return new Box(radius, height);
    }

    // --- scanning ------------------------------------------------------------------

    /**
     * Reads whatever part of the world this cycle actually needs. Only chunks already loaded
     * are read; anything else stays solid, which is the honest answer -- a mob must not be
     * routed through terrain that does not exist yet.
     */
    private void scanSlice(ServerLevel level, int tick) {
        long began = System.nanoTime();
        int budget = Math.max(1, SkullConfig.gpuSectionsPerTick);
        while (budget > 0 && this.scanCursor < this.scanning.size()) {
            Box box = this.scanning.get(this.scanCursor);
            int done = box.scan(level, budget, tick);
            budget -= done;
            if (box.scanned()) {
                this.scanCursor++;
            }
        }
        SECTIONS_READ.addAndGet(Math.max(0, SkullConfig.gpuSectionsPerTick - budget));
        lastScanNanos = System.nanoTime() - began;
        if (this.scanCursor < this.scanning.size()) {
            return;
        }
        List<Box> ready = this.scanning;
        this.scanning = null;
        this.scanCursor = 0;
        // A snapshot, because the boxes go on being used on the server thread while the
        // worker reads them. Only the flag arrays are shared, and they are not written again
        // until the solve has been collected.
        List<Job> jobs = new ArrayList<>(ready.size());
        for (Box box : ready) {
            Job job = box.job(tick, this.askedAt);
            if (job != null) {
                jobs.add(job);
            }
        }
        if (jobs.isEmpty()) {
            return;
        }
        this.pending = executor().submit(() -> solveAll(jobs));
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

    /** Everything one solve needs, detached from the box so the worker touches nothing live. */
    private record Job(int ox, int oy, int oz, int sx, int sy, int sz,
                       byte[] flags, int[][] seedCells, float[] watchers,
                       List<Census.Hunted> seeds, int tick) {
    }

    private static List<FlowField> solveAll(List<Job> jobs) {
        List<FlowField> fields = new ArrayList<>(jobs.size());
        for (Job job : jobs) {
            FlowField field = solve(job);
            if (field != null) {
                fields.add(field);
            }
        }
        return fields;
    }

    /**
     * Solves every gait wanted over one box.
     *
     * <p>One solve each rather than one for all of them, because the creatures do not all
     * move the same way and a single field would have to be wrong for most of them. Only the
     * ones something has lately asked for: the Leeches may be nowhere near.
     */
    private static FlowField solve(Job job) {
        int cells = job.sx() * job.sy() * job.sz();
        float[][] cost = new float[FlowField.Gait.ALL.length][];
        int[][] next = new int[FlowField.Gait.ALL.length][];
        long began = System.nanoTime();
        int passes = 0;

        for (FlowField.Gait gait : FlowField.Gait.ALL) {
            int[] seeds = job.seedCells()[gait.ordinal()];
            if (seeds.length == 0) {
                continue;
            }
            float[] gaitCost = new float[cells];
            int[] gaitNext = new int[cells];
            int took = FlowSolver.solve(gait, job.flags(), job.sx(), job.sy(), job.sz(),
                    seeds, job.watchers(), gaitCost, gaitNext);
            if (took < 0) {
                FAILED.incrementAndGet();
                return null;
            }
            cost[gait.ordinal()] = gaitCost;
            next[gait.ordinal()] = gaitNext;
            passes += took;
        }

        long took = System.nanoTime() - began;
        SOLVED.incrementAndGet();
        lastSolveNanos = took;
        lastPasses = passes;
        return new FlowField(job.ox(), job.oy(), job.oz(), job.sx(), job.sy(), job.sz(),
                cost, next, job.seeds(), job.tick(), took, passes);
    }

    // --- reading -------------------------------------------------------------------

    /**
     * Notes that something here moves this way, so that the next field is solved for it. The
     * first to ask is told there is no answer yet and searches for itself, once.
     */
    static void ask(ServerLevel level, FlowField.Gait gait) {
        SwarmFields state = BY_LEVEL.get(level.dimension());
        if (state != null) {
            state.askedAt[gait.ordinal()] = level.getServer().getTickCount();
        }
    }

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

    /**
     * Whether this field was solved towards the thing this mob is actually chasing.
     *
     * <p>Matched on the victim, not on where the victim was. The position version of this
     * looked reasonable and was quietly useless: a field takes a second or two to scan and
     * solve, anything alive has walked several blocks in that time, and the seed then no
     * longer resembles the goal being asked about. Every mob fell through to A* and the whole
     * field system served almost nothing -- while still costing everything it cost to build.
     */
    public static boolean solvedFor(FlowField field, LivingEntity quarry) {
        if (quarry == null) {
            return false;
        }
        for (Census.Hunted seed : field.seeds()) {
            if (seed.entity() == quarry) {
                return true;
            }
        }
        return false;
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
                        + "x" + SkullConfig.gpuFieldRadius * 2 + " each, per gait)",
                "solves " + SOLVED.get() + "  routes served " + FlowRouting.served()
                        + "  declined as unwalkable " + FlowRouting.declined()
                        + "  failures " + FAILED.get(),
                String.format("last solve %.2f ms in %d passes, last scan slice %.2f ms, "
                                + "%d sections read in total",
                        lastSolveNanos / 1.0e6, lastPasses, lastScanNanos / 1.0e6,
                        SECTIONS_READ.get()),
                FlowRouting.tallyLine());
    }

    // --- one box -------------------------------------------------------------------

    /**
     * A box of terrain that outlives the field solved from it.
     *
     * <p>The flags array is the expensive thing in this whole system -- four hundred thousand
     * block reads on the server thread -- and it is also the thing least likely to have
     * changed since last time. So it is kept. A box only re-reads the world when it moves,
     * when something inside it is built or broken, or when it has gone long enough without
     * either that a missed change is worth catching anyway.
     */
    private static final class Box {

        private int ox;
        private int oy;
        private int oz;
        private final int sx;
        private final int sy;
        private final int sz;
        private final byte[] flags;

        private final List<Census.Hunted> seeds = new ArrayList<>(2);

        private int minCx;
        private int minCz;
        private int minSy;
        private int countCz;
        private int countSy;
        private int sectionCount;

        /**
         * Sections known to have changed since they were last read, as indices into this
         * box own section grid. Box-local rather than world coordinates, so draining one is
         * the same call as reading one during a full scan.
         */
        private final IntOpenHashSet dirty = new IntOpenHashSet();

        /** The dirty set, snapshotted for this cycle so new changes queue for the next one. */
        private final IntArrayList draining = new IntArrayList();

        /** Where the current pass has got to, over the whole grid or over {@link #draining}. */
        private int cursor;
        private boolean fullScan;

        private boolean placed;
        private long lastFullScanAt = Long.MIN_VALUE / 4;
        /** Long for the same reason as everything else here that is compared to a tick. */
        private long lastWantedAt = Long.MIN_VALUE / 4;

        Box(int radius, int height) {
            this.sx = radius * 2;
            this.sz = radius * 2;
            this.sy = height;
            this.flags = new byte[this.sx * this.sy * this.sz];
        }

        boolean fits(int radius, int height) {
            return this.sx == radius * 2 && this.sz == radius * 2 && this.sy == height;
        }

        long lastWantedAt() {
            return this.lastWantedAt;
        }

        void markWanted(int tick) {
            this.lastWantedAt = tick;
        }

        void beginCycle() {
            this.seeds.clear();
        }

        void addSeed(Census.Hunted seed) {
            this.seeds.add(seed);
        }

        /**
         * Whether this box can serve a victim standing here, with a margin so that the seed
         * is never right against the edge -- where the solver's skirt would swallow it.
         */
        boolean wouldCover(BlockPos pos) {
            if (!this.placed) {
                return false;
            }
            int margin = SkullConfig.gpuSeedMargin;
            return pos.getX() - this.ox >= margin && pos.getX() - this.ox < this.sx - margin
                    && pos.getZ() - this.oz >= margin && pos.getZ() - this.oz < this.sz - margin
                    && pos.getY() - this.oy >= margin && pos.getY() - this.oy < this.sy - margin;
        }

        /**
         * Whether this victim is still near enough to the middle for the box to be worth
         * keeping where it is.
         *
         * <p>This is the hysteresis that makes a persistent box worth having. Centre the box
         * on the victim every cycle and it moves every time they take a step, which re-reads
         * the whole thing; let them wander to the rim instead and the coverage goes lopsided,
         * so the mobs ahead of them fall off the field while the ones behind stay on it.
         * Re-centring on a drift threshold costs one full re-read per {@code gpuRecentre}
         * blocks travelled -- nothing at all while a fight stays put.
         */
        boolean wellCentred(BlockPos pos) {
            if (!this.placed) {
                return false;
            }
            int cx = this.ox + this.sx / 2;
            int cy = this.oy + this.sy / 2;
            int cz = this.oz + this.sz / 2;
            int drift = Math.max(1, SkullConfig.gpuRecentre);
            return Math.abs(pos.getX() - cx) <= drift
                    && Math.abs(pos.getZ() - cz) <= drift
                    && Math.abs(pos.getY() - cy) <= Math.min(drift, this.sy / 2 - 8);
        }

        /** Centres the box on a victim and marks all of its terrain as needing a read. */
        void reposition(ServerLevel level, BlockPos centre, int radius, int height) {
            this.ox = centre.getX() - radius;
            this.oy = centre.getY() - height / 2;
            this.oz = centre.getZ() - radius;
            this.placed = true;

            this.minCx = this.ox >> 4;
            this.minCz = this.oz >> 4;
            this.minSy = this.oy >> 4;
            int countCx = ((this.ox + this.sx - 1) >> 4) - this.minCx + 1;
            this.countCz = ((this.oz + this.sz - 1) >> 4) - this.minCz + 1;
            this.countSy = ((this.oy + this.sy - 1) >> 4) - this.minSy + 1;
            this.sectionCount = countCx * this.countCz * this.countSy;

            // Solid by default: whatever is not read is not known, and unknown ground is a
            // wall. The alternative -- assuming air -- routes hordes into ungenerated chunks.
            java.util.Arrays.fill(this.flags, FlowSolver.SOLID);
            this.dirty.clear();
            this.draining.clear();
            this.fullScan = true;
            this.cursor = 0;
        }

        /** Notes a changed block, if it is inside this box. */
        void markDirty(BlockPos pos) {
            if (!this.placed) {
                return;
            }
            int x = pos.getX() - this.ox;
            int y = pos.getY() - this.oy;
            int z = pos.getZ() - this.oz;
            if (x < 0 || y < 0 || z < 0 || x >= this.sx || y >= this.sy || z >= this.sz) {
                return;
            }
            // The section, not the block: the reader works a section at a time, and a section
            // is the smallest thing it is worth going back for.
            int scx = (pos.getX() >> 4) - this.minCx;
            int scz = (pos.getZ() >> 4) - this.minCz;
            int ssy = (pos.getY() >> 4) - this.minSy;
            this.dirty.add((scx * this.countCz + scz) * this.countSy + ssy);
        }

        /**
         * Decides, once per cycle, what this box needs to re-read before it can be solved.
         *
         * <p>Three answers, in rising order of cost: nothing at all, which is the usual one
         * and is why a fight that stays in one place is free; the handful of sections
         * somebody has built in or broken; or the whole box, which happens when it moves, and
         * on a slow timer as a backstop for any change the hook never saw.
         */
        void prepareScan(int tick) {
            if (this.fullScan
                    || tick - this.lastFullScanAt >= SkullConfig.gpuFullRescanInterval) {
                this.fullScan = true;
                this.cursor = 0;
                this.lastFullScanAt = tick;
                this.draining.clear();
                this.dirty.clear();
                return;
            }
            this.draining.clear();
            this.draining.addAll(this.dirty);
            this.dirty.clear();
            this.cursor = 0;
        }

        boolean scanned() {
            return this.fullScan
                    ? this.cursor >= this.sectionCount
                    : this.cursor >= this.draining.size();
        }

        /** @return how many sections were actually processed, at most {@code budget}. */
        int scan(ServerLevel level, int budget, int tick) {
            int done = 0;
            if (this.fullScan) {
                while (done < budget && this.cursor < this.sectionCount) {
                    readSectionAt(level, this.cursor++);
                    done++;
                }
                if (this.cursor >= this.sectionCount) {
                    this.fullScan = false;
                    this.cursor = 0;
                    this.draining.clear();
                }
                return done;
            }
            while (done < budget && this.cursor < this.draining.size()) {
                int index = this.draining.getInt(this.cursor++);
                if (index >= 0 && index < this.sectionCount) {
                    readSectionAt(level, index);
                }
                done++;
            }
            return done;
        }

        private void readSectionAt(ServerLevel level, int at) {
            int perColumn = this.countCz * this.countSy;
            int cx = this.minCx + at / perColumn;
            int rest = at % perColumn;
            int cz = this.minCz + rest / this.countSy;
            int sy = this.minSy + rest % this.countSy;
            readSection(level, cx, cz, sy);
        }

        private void readSection(ServerLevel level, int cx, int cz, int sy) {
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

            // Above the world is open sky, and a mob on a tower is entitled to know it.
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

        /** The job this box wants solving, or null if it has no seed the solver can use. */
        Job job(int tick, long[] askedAt) {
            int[] none = new int[0];
            int[] onFoot = seedCells(false);
            int[] afloat = none;
            int[][] cells = new int[FlowField.Gait.ALL.length][];
            boolean any = false;
            for (FlowField.Gait gait : FlowField.Gait.ALL) {
                boolean wanted = gait.always()
                        || tick - askedAt[gait.ordinal()] <= SkullConfig.gpuGaitKeepTicks;
                if (gait == FlowField.Gait.SWIM && wanted) {
                    afloat = seedCells(true);
                }
                cells[gait.ordinal()] = !wanted ? none
                        : gait == FlowField.Gait.SWIM ? afloat : onFoot;
                any |= cells[gait.ordinal()].length > 0;
            }
            if (!any) {
                return null;
            }
            return new Job(this.ox, this.oy, this.oz, this.sx, this.sy, this.sz,
                    this.flags, cells, watchers(), List.copyOf(this.seeds), tick);
        }

        /**
         * The eyes a Flanker would rather not be in front of: everybody being hunted in this
         * box. Read here, on the server thread, and from the same board its own search reads.
         */
        private float[] watchers() {
            float[] found = new float[this.seeds.size() * 6];
            int count = 0;
            for (Census.Hunted hunted : this.seeds) {
                HuntBlackboard board = hunted.entity() instanceof ServerPlayer player
                        ? HuntBlackboard.existing(player.getUUID()) : null;
                if (board == null || board.look().lengthSqr() <= 1.0E-4D) {
                    continue;
                }
                Vec3 eye = board.eyePosition();
                Vec3 look = board.look();
                found[count++] = (float) (eye.x - this.ox);
                found[count++] = (float) (eye.y - this.oy);
                found[count++] = (float) (eye.z - this.oz);
                found[count++] = (float) look.x;
                found[count++] = (float) look.y;
                found[count++] = (float) look.z;
            }
            return java.util.Arrays.copyOf(found, count);
        }

        /**
         * Snaps each seed to a cell the mobs coming for it could actually be in: somewhere to
         * stand, or for the ones that swim, the water the victim is in or floating on.
         *
         * <p>A victim is usually standing on one already, but not while jumping, swimming or
         * halfway down a ladder, and a seed in mid-air is a seed nothing can flow to -- the
         * relaxation only ever steps between cells that exist. Rather than solve a field that
         * is empty, look down for what they are over.
         */
        private int[] seedCells(boolean afloat) {
            int[] found = new int[this.seeds.size()];
            int count = 0;
            for (Census.Hunted hunted : this.seeds) {
                BlockPos seed = hunted.at();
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
                    if (afloat ? this.flags[cell] == FlowSolver.FLUID : standable(cell)) {
                        found[count++] = cell;
                        break;
                    }
                }
            }
            return count == found.length ? found : java.util.Arrays.copyOf(found, count);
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
