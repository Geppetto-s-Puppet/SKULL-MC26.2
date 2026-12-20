package dev.skull.debug;

import dev.skull.SkullConfig;
import dev.skull.SkullMod;
import dev.skull.gpu.FlowRouting;
import dev.skull.gpu.SwarmFields;
import dev.skull.variant.SkullVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.level.block.Blocks;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Benchmark harness. One process, one population, modes alternated in an ABBA order so that
 * drift (JIT, heat, heap) falls on both equally. Harness work runs outside the timed tick.
 */
public final class BenchProbe {

    private static final boolean ON = System.getenv("SKULL_BENCH") != null;
    private static final boolean DUMP = System.getenv("SKULL_DUMP") != null;
    private static final int MOBS = env("SKULL_BENCH_MOBS", 400);
    private static final int SITES = env("SKULL_BENCH_SITES", 4);
    private static final int SETTLE = env("SKULL_BENCH_SETTLE", 100);
    private static final int WINDOW = env("SKULL_BENCH_WINDOW", 300);
    private static final int PAIRS = env("SKULL_BENCH_PAIRS", 5);
    private static final int WARM = env("SKULL_BENCH_WARM", 800);
    private static final boolean DROWSE = env("SKULL_BENCH_DROWSE", 0) != 0;
    private static final String BREED = System.getenv("SKULL_BENCH_BREED");
    private static final int HALF = 176, SPREAD = 88;
    private static final double NEAR = 16, FAR = 64;

    private static int tick = -1, window = -1, inWindow;
    private static BlockPos origin;
    private static final List<Pig> bait = new ArrayList<>();
    private static final List<Mob> horde = new ArrayList<>();
    private static final List<Pig> victimOf = new ArrayList<>();
    private static PrintWriter ticks, calls, solves, notes;
    private static long gcBefore;

    private BenchProbe() {
    }

    private static int env(String name, int fallback) {
        String raw = System.getenv(name);
        return raw == null || raw.isBlank() ? fallback : Integer.parseInt(raw.trim());
    }

    /** false = CPU, true = GPU; C G G C C G G C ... */
    private static boolean gpuIn(int w) {
        return (w & 3) == 1 || (w & 3) == 2;
    }

    public static void afterTick(MinecraftServer server, long nanos) {
        if (DUMP) {
            dump(server);
            return;
        }
        if (!ON) {
            return;
        }
        try {
            step(server, nanos);
        } catch (Exception failure) {
            SkullMod.LOG.error("[BENCH] failed", failure);
            server.halt(false);
        }
        BenchClock.clearTick();
    }

    private static void step(MinecraftServer server, long nanos) throws IOException {
        if (System.getenv("SKULL_CHASE") != null) {
            BenchChase.step(server);
            return;
        }
        tick++;
        ServerLevel level = server.overworld();
        if (tick == 5) {
            SkullConfig.drowseEnabled = DROWSE;
            open();
            build(level);
            return;
        }
        if (tick == 20) {
            populate(level);
            BenchClock.on = true;
            return;
        }
        if (tick < 40) {
            return;
        }
        hold();
        int t = tick - 40;
        if (t < WARM) {
            // Both code paths get compiled before anything is recorded.
            if (t % 200 == 0) {
                use(t / 200 % 2 == 1);
            }
            return;
        }
        t -= WARM;
        int span = SETTLE + WINDOW;
        int w = t / span;
        inWindow = t % span;
        if (w >= PAIRS * 2) {
            finish(server);
            return;
        }
        if (inWindow == 0) {
            window = w;
            use(gpuIn(w));
        }
        if (inWindow == SETTLE) {
            Timings.reset();
            FlowRouting.resetTally();
            BenchClock.CALLS.clear();
            BenchClock.SOLVES.clear();
            gcBefore = gc();
            return;
        }
        if (inWindow > SETTLE) {
            String mode = gpuIn(w) ? "gpu" : "cpu";
            ticks.println(MOBS + "," + w + "," + mode + "," + (inWindow - SETTLE) + "," + nanos / 1e6 + ","
                    + BenchClock.pathNanos / 1e6 + "," + BenchClock.pathCalls + ","
                    + BenchClock.servedNanos / 1e6 + "," + BenchClock.servedCalls);
        }
        if (inWindow == span - 1) {
            String mode = gpuIn(w) ? "gpu" : "cpu";
            for (int i = 0; i < BenchClock.CALLS.size(); i++) {
                long ns = BenchClock.CALLS.getLong(i);
                calls.println(MOBS + "," + w + "," + mode + "," + (ns > 0 ? "field," + ns : "astar," + -ns));
            }
            for (long[] one; (one = BenchClock.SOLVES.poll()) != null; ) {
                solves.println(MOBS + "," + w + "," + mode + "," + one[0] / 1e6 + "," + one[1]);
            }
            solves.flush();
            int alive = 0, hunting = 0;
            for (int i = 0; i < horde.size(); i++) {
                Mob mob = horde.get(i);
                alive += mob.isAlive() ? 1 : 0;
                hunting += mob.isAlive() && mob.getTarget() == victimOf.get(i) ? 1 : 0;
            }
            int pigs = 0;
            for (Pig pig : bait) {
                pigs += pig.isAlive() ? 1 : 0;
            }
            note("window " + w + " " + mode + " alive=" + alive + " hunting=" + hunting + " bait=" + pigs
                    + " gcMs=" + (gc() - gcBefore) + " vanillaAvgMs="
                    + String.format("%.2f", server.getAverageTickTimeNanos() / 1e6));
            for (String line : SwarmFields.report()) {
                note("  " + line);
            }
            for (String line : Timings.report(WINDOW)) {
                note("  " + line);
            }
            ticks.flush();
            calls.flush();
            notes.flush();
        }
    }

    private static long gc() {
        long total = 0;
        for (var bean : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
            total += Math.max(0, bean.getCollectionTime());
        }
        return total;
    }

    private static void use(boolean gpu) {
        SkullConfig.gpu = gpu;
        if (!gpu) {
            SwarmFields.clear();
        }
    }

    private static void note(String line) {
        notes.println(line);
        SkullMod.LOG.info("[BENCH] {}", line);
    }

    private static void open() throws IOException {
        Path dir = Path.of(System.getenv("SKULL_BENCH_OUT"));
        Files.createDirectories(dir);
        ticks = new PrintWriter(Files.newBufferedWriter(dir.resolve("ticks.csv")));
        ticks.println("mobs,window,mode,tick,tick_ms,path_ms,path_calls,field_ms,field_calls");
        calls = new PrintWriter(Files.newBufferedWriter(dir.resolve("calls.csv")));
        calls.println("mobs,window,mode,served_by,ns");
        solves = new PrintWriter(Files.newBufferedWriter(dir.resolve("solves.csv")));
        solves.println("mobs,window,mode,solve_ms_both_gaits,passes");
        notes = new PrintWriter(Files.newBufferedWriter(dir.resolve("notes.txt")));
        Runtime vm = Runtime.getRuntime();
        note("mobs=" + MOBS + " sites=" + SITES + " settle=" + SETTLE + " window=" + WINDOW + " pairs=" + PAIRS
                + " drowse=" + DROWSE + " breed=" + (BREED == null ? "natural mix" : BREED)
                + " heapMax=" + vm.maxMemory() / 1048576 + "MB cpus=" + vm.availableProcessors()
                + " java=" + System.getProperty("java.vm.version") + " minVisitedNodes=" + SkullConfig.minVisitedNodes);
    }

    private static void build(ServerLevel level) {
        origin = ProbeArena.platform(level, level.getRespawnData().pos(), 40, HALF);
        for (int dx = -HALF + 8; dx <= HALF - 8; dx += 7) {
            for (int dz = -HALF + 8; dz <= HALF - 8; dz += 7) {
                if (((dx * 31 + dz * 17) & 3) != 0) {
                    continue;
                }
                for (int dy = 1; dy <= 2; dy++) {
                    level.setBlockAndUpdate(origin.offset(dx, dy, dz), Blocks.STONE.defaultBlockState());
                }
            }
        }
    }

    private static double homeX(int site) {
        return origin.getX() + Math.cos(Math.PI * 2 * site / SITES) * SPREAD + 0.5;
    }

    private static double homeZ(int site) {
        return origin.getZ() + Math.sin(Math.PI * 2 * site / SITES) * SPREAD + 0.5;
    }

    private static void populate(ServerLevel level) {
        ProbeArena.purgeOurs(level);
        ProbeArena.clearArena(level, origin, HALF);
        for (int site = 0; site < SITES; site++) {
            Pig pig = ProbeArena.bait(level, BlockPos.containing(homeX(site), origin.getY() + 1, homeZ(site)), 0);
            pig.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
            pig.setHealth(1024);
            bait.add(pig);
        }
        int[] breeds = new int[SkullVariant.values().length];
        for (int i = 0; i < MOBS; i++) {
            Pig own = bait.get(i % SITES);
            Mob mob = BREED == null ? EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND)
                    : ProbeArena.drawBreed(level, SkullVariant.valueOf(BREED));
            place(mob, own, i);
            mob.finalizeSpawn(level, level.getCurrentDifficultyAt(mob.blockPosition()), EntitySpawnReason.COMMAND, null);
            mob.setPersistenceRequired();
            level.addFreshEntity(mob);
            breeds[SkullVariant.of((net.minecraft.world.entity.monster.zombie.Zombie) mob).ordinal()]++;
            horde.add(mob);
            victimOf.add(own);
        }
        StringBuilder mix = new StringBuilder("population");
        for (SkullVariant variant : SkullVariant.values()) {
            mix.append(' ').append(variant).append('=').append(breeds[variant.ordinal()]);
        }
        note(mix.toString());
    }

    private static void place(Mob mob, Pig own, int salt) {
        double angle = salt * 2.399963D + tick * 0.001D;
        double range = FAR - 8 - salt % 30;
        mob.snapTo(own.getX() + Math.cos(angle) * range, origin.getY() + 1, own.getZ() + Math.sin(angle) * range, 0, 0);
    }

    /** Victims circle at a walk; whoever arrives is sent back to the edge, so the chase never ends. */
    private static void hold() {
        double turn = tick * 0.0075D;
        for (int i = 0; i < bait.size(); i++) {
            double own = turn + Math.PI * 2 * i / bait.size();
            bait.get(i).snapTo(homeX(i) + Math.cos(own) * 14, origin.getY() + 1, homeZ(i) + Math.sin(own) * 14, 0, 0);
        }
        if (tick % 10 != 0) {
            return;
        }
        for (Pig pig : bait) {
            pig.setHealth(1024);
        }
        for (int i = 0; i < horde.size(); i++) {
            Mob mob = horde.get(i);
            Pig own = victimOf.get(i);
            if (!mob.isAlive()) {
                continue;
            }
            mob.setHealth(mob.getMaxHealth());
            double distance = Math.sqrt(mob.distanceToSqr(own));
            if (distance < NEAR || distance > FAR || Math.abs(mob.getY() - origin.getY() - 1) > 4) {
                place(mob, own, i);
                mob.getNavigation().stop();
            }
            if (mob.getTarget() != own) {
                mob.setTarget(own);
            }
        }
    }

    private static void finish(MinecraftServer server) {
        BenchClock.on = false;
        note("done");
        ticks.close();
        calls.close();
        solves.close();
        notes.close();
        tick = Integer.MIN_VALUE / 2;
        server.halt(false);
    }

    // --- real terrain, as the kernel sees it ------------------------------------------------

    private static void dump(MinecraftServer server) {
        if (++tick != 5) {
            return;
        }
        ServerLevel level = server.overworld();
        int sx = 384, sy = 160, sz = 384;
        int cx = env("SKULL_DUMP_X", 10), cz = env("SKULL_DUMP_Z", 200), oy = env("SKULL_DUMP_Y", -10);
        int ox = cx - sx / 2, oz = cz - sz / 2;
        byte[] flags = new byte[sx * sy * sz];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int bx = ox >> 4; bx <= (ox + sx - 1) >> 4; bx++) {
            for (int bz = oz >> 4; bz <= (oz + sz - 1) >> 4; bz++) {
                var chunk = level.getChunk(bx, bz);
                for (int x = Math.max(ox, bx << 4); x < Math.min(ox + sx, (bx << 4) + 16); x++) {
                    for (int z = Math.max(oz, bz << 4); z < Math.min(oz + sz, (bz << 4) + 16); z++) {
                        for (int y = 0; y < sy; y++) {
                            flags[(y * sz + z - oz) * sx + x - ox] =
                                    SwarmFields.classify(chunk.getBlockState(pos.set(x, y + oy, z)));
                        }
                    }
                }
            }
        }
        try {
            Files.write(Path.of(System.getenv("SKULL_BENCH_OUT")), flags);
            SkullMod.LOG.info("[BENCH] dumped {} cells from {} {} {}", flags.length, ox, oy, oz);
        } catch (IOException failure) {
            SkullMod.LOG.error("[BENCH] dump failed", failure);
        }
        server.halt(false);
    }
}
