package dev.skull.debug;

/** Server-thread accounting for the benchmark: one tick at a time. */
public final class BenchClock {
    public static volatile boolean on;
    public static Thread serverThread;
    public static long tickNanos, harnessNanos;
    public static long pathNanos, pathCalls, servedNanos, servedCalls;
    public static final it.unimi.dsi.fastutil.longs.LongArrayList CALLS = new it.unimi.dsi.fastutil.longs.LongArrayList();

    public static void path(long nanos, boolean served) {
        pathNanos += nanos;
        pathCalls++;
        if (served) {
            servedNanos += nanos;
            servedCalls++;
        }
        CALLS.add(served ? nanos : -nanos);
    }

    public static final java.util.concurrent.ConcurrentLinkedQueue<long[]> SOLVES = new java.util.concurrent.ConcurrentLinkedQueue<>();

    /** Called on the solver thread, once per field. */
    public static void solve(long nanos, int passes) {
        if (on) {
            SOLVES.add(new long[]{nanos, passes});
        }
    }

    public static void clearTick() {
        harnessNanos = pathNanos = pathCalls = servedNanos = servedCalls = 0L;
    }

    private BenchClock() {
    }
}
