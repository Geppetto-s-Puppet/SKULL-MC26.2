package dev.skull.debug;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Where the server thread actually goes, inside this mod.
 *
 * <p>Cheap enough to leave on: a nanoTime pair and an add, around blocks of work that run
 * once a tick rather than once a mob. It exists because the alternative is reasoning about
 * performance from the shape of the code, and the shape of the code is a bad guide -- the
 * first load test of this mod showed the GPU pathfinder losing to the one it replaced, for
 * reasons that were nothing to do with pathfinding and would not have been guessed at.
 *
 * <p>Only the mod's own shared work is counted. Per-mob costs -- goals, navigation,
 * movement -- happen inside the vanilla entity tick and are visible only as the difference
 * between these numbers and the whole tick.
 */
public final class Timings {

    public enum Phase {
        /** The one level sweep that feeds targeting, packs, crowding and the field planner. */
        CENSUS,
        /** Player trails, ambush surveys, claim expiry. */
        BLACKBOARD,
        /** Reading terrain into a flow field box. The only part of GPU mode on this thread. */
        FLOW_SCAN,
        /** Everything else in the field system: planning, collecting, publishing. */
        FLOW_ADMIN,
        /** Sweeping up Dragger tackle that has come loose. */
        SWEEP;

        static final Phase[] ALL = values();
    }

    private static final AtomicLong[] NANOS = new AtomicLong[Phase.ALL.length];
    private static final AtomicLong[] CALLS = new AtomicLong[Phase.ALL.length];

    static {
        for (int i = 0; i < Phase.ALL.length; i++) {
            NANOS[i] = new AtomicLong();
            CALLS[i] = new AtomicLong();
        }
    }

    private Timings() {
    }

    public static long begin() {
        return System.nanoTime();
    }

    public static void end(Phase phase, long began) {
        NANOS[phase.ordinal()].addAndGet(System.nanoTime() - began);
        CALLS[phase.ordinal()].incrementAndGet();
    }

    public static void reset() {
        for (int i = 0; i < Phase.ALL.length; i++) {
            NANOS[i].set(0L);
            CALLS[i].set(0L);
        }
    }

    /** Per-tick means over however many ticks the caller has been measuring. */
    public static List<String> report(int ticks) {
        int span = Math.max(1, ticks);
        List<String> lines = new java.util.ArrayList<>(Phase.ALL.length);
        double total = 0.0D;
        for (Phase phase : Phase.ALL) {
            double perTick = NANOS[phase.ordinal()].get() / 1.0e6 / span;
            total += perTick;
            lines.add(String.format("%-11s %6.3f ms/tick over %d calls",
                    phase.name().toLowerCase(java.util.Locale.ROOT), perTick,
                    CALLS[phase.ordinal()].get()));
        }
        lines.add(String.format("%-11s %6.3f ms/tick", "shared total", total));
        return lines;
    }
}
