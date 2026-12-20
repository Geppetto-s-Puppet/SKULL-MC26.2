package dev.skull.gpu;

import dev.skull.SkullConfig;
import dev.skull.SkullMod;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/**
 * The only place in the mod that talks to CUDA.
 *
 * <p>Bound with the foreign function API rather than JNI. Java 25 has it final, which means
 * no C shim, no {@code System.loadLibrary} dance and no second build product to keep in step
 * with the first -- the whole native surface is four functions and it is described here in
 * Java, next to the code that calls it.
 *
 * <p>Everything about this class is arranged so that not having a GPU is uneventful. The
 * library is looked up lazily, once; a missing DLL, a missing driver, an outright refusal to
 * allow native access all end the same way, with {@link #ready()} false and the mod on its
 * CPU path. There is no configuration in which failing to find CUDA stops the server.
 */
public final class FlowSolver {

    /** Cell flags, matching the SK_* defines in native/skull_flow.cu. */
    public static final byte SOLID = 1;
    public static final byte DANGER = 2;
    public static final byte FLUID = 4;

    /** Cost written into cells the field never reached. Matches SK_INF. */
    public static final float UNREACHABLE = 1.0e30f;

    private static final String LIBRARY = "skull_flow.dll";

    /**
     * Loading happens once, under {@link #LOCK}; every call after that is a volatile read and
     * nothing more.
     *
     * <p>That distinction matters more than it looks. {@link #ready()} is asked on the server
     * thread every tick, and a solve holds the lock for as long as the device takes.
     * If the two shared a lock, the tick would block on the device for exactly
     * as long as the solve took -- which is precisely the cost the whole off-thread
     * arrangement exists to avoid, arriving through the one door nobody thinks to look at.
     */
    private static final Object LOCK = new Object();

    private static volatile boolean attempted;
    private static volatile boolean ready;
    private static volatile String status = "not initialised";
    private static volatile String device = "";

    private static Arena arena;
    private static MethodHandle solveHandle;

    /** Native staging buffers, grown to fit and then reused for every solve. */
    private static MemorySegment flagsBuffer;
    private static MemorySegment costBuffer;
    private static MemorySegment nextBuffer;
    private static MemorySegment seedBuffer;
    private static MemorySegment watcherBuffer;
    private static MemorySegment ruleBuffer;
    private static long cellCapacity;
    private static long seedCapacity;
    private static long watcherCapacity;

    private FlowSolver() {
    }

    public static boolean ready() {
        if (attempted) {
            return ready;
        }
        synchronized (LOCK) {
            if (attempted) {
                return ready;
            }
            try {
                load();
            } catch (Throwable failure) {
                // Throwable and not Exception on purpose: a missing DLL surfaces as an
                // UnsatisfiedLinkError, and running without native access permission as an
                // IllegalCallerException. Neither is a reason to take a server down.
                ready = false;
                status = failure.getClass().getSimpleName() + ": " + failure.getMessage();
                SkullMod.LOG.warn("[SKULL] GPU pathfinding unavailable ({}). Staying on CPU.",
                        status);
            } finally {
                // Set last, so that no other thread can see `attempted` before the result it
                // is meant to be reporting.
                attempted = true;
            }
            return ready;
        }
    }

    public static String status() {
        return status;
    }

    public static String device() {
        return device;
    }

    private static void load() throws Throwable {
        Path library = locate();
        if (library == null) {
            status = "skull_flow.dll not found -- build it with gradlew cudaLib";
            SkullMod.LOG.warn("[SKULL] {}", status);
            return;
        }
        arena = Arena.ofShared();
        SymbolLookup lookup = SymbolLookup.libraryLookup(library, arena);
        Linker linker = Linker.nativeLinker();

        MethodHandle init = linker.downcallHandle(
                lookup.findOrThrow("skull_flow_init"),
                FunctionDescriptor.of(ValueLayout.JAVA_INT));
        MethodHandle deviceName = linker.downcallHandle(
                lookup.findOrThrow("skull_flow_device"),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT));
        solveHandle = linker.downcallHandle(
                lookup.findOrThrow("skull_flow_solve_gait"),
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,      // flags
                        ValueLayout.JAVA_INT,     // sx
                        ValueLayout.JAVA_INT,     // sy
                        ValueLayout.JAVA_INT,     // sz
                        ValueLayout.JAVA_INT,     // gait
                        ValueLayout.ADDRESS,      // seeds
                        ValueLayout.JAVA_INT,     // seedCount
                        ValueLayout.ADDRESS,      // watchers
                        ValueLayout.JAVA_INT,     // watcherCount
                        ValueLayout.ADDRESS,      // rules
                        ValueLayout.JAVA_INT,     // ruleCount
                        ValueLayout.ADDRESS,      // cost out
                        ValueLayout.ADDRESS));    // next out

        int code = (int) init.invokeExact();
        if (code != 0) {
            status = "skull_flow_init failed with " + code
                    + (code == -1 ? " (no CUDA device)" : "");
            SkullMod.LOG.warn("[SKULL] {}", status);
            return;
        }
        MemorySegment name = arena.allocate(256);
        int named = (int) deviceName.invokeExact(name, 256);
        device = named == 0 ? name.getString(0) : "unknown device";
        ready = true;
        status = "ready on " + device;
        SkullMod.LOG.info("[SKULL] GPU pathfinding ready on {} ({})", device, library);
    }

    /**
     * Where the compiled kernel might be, in the order worth trying.
     *
     * <p>The loose file comes first deliberately. Rebuilding one DLL and restarting the
     * server is a ten-second loop; rebuilding the mod jar around it is not, and during kernel
     * work that difference is the whole difference.
     *
     * <p>{@code build/cuda/natives} is where the Gradle task puts it and has to be on this
     * list, because a dev run has no jar: the mod runs from the class directories, the packed
     * copy is added at jar time, and so the last resort below is not available in the one
     * situation this is most used in.
     *
     * <p>Paths are relative to the working directory, which for {@code runServer} is
     * {@code run/} and for a real server is wherever it was started -- hence each candidate
     * appearing both as-is and one level up.
     */
    private static Path locate() throws Exception {
        List<Path> candidates = List.of(
                Path.of(System.getProperty("skull.cuda", "")),
                Path.of(LIBRARY),
                Path.of("build", "natives", LIBRARY),
                Path.of("build", "cuda", "natives", LIBRARY),
                Path.of("..", "build", "natives", LIBRARY),
                Path.of("..", "build", "cuda", "natives", LIBRARY));
        for (Path candidate : candidates) {
            if (!candidate.toString().isEmpty() && Files.isRegularFile(candidate)) {
                return candidate.toAbsolutePath();
            }
        }
        // Shipped inside the jar: extracted once, because a DLL cannot be loaded from one.
        try (var packed = FlowSolver.class.getResourceAsStream("/natives/" + LIBRARY)) {
            if (packed == null) {
                return null;
            }
            Path extracted = Path.of(System.getProperty("java.io.tmpdir"), "skull", LIBRARY);
            Files.createDirectories(extracted.getParent());
            Files.copy(packed, extracted, StandardCopyOption.REPLACE_EXISTING);
            return extracted;
        }
    }

    /**
     * What a creature that moves this way can do and what each thing costs it, in the order
     * of the RULE_* defines in native/skull_flow.cu.
     *
     * <p>Read from the config on every solve, so that tuning a price takes effect on the next
     * field, as it does on the next search when the CPU is answering.
     */
    static float[] rules(FlowField.Gait gait) {
        return new float[]{
                // A Climber takes no harm from a fall, and the search it would otherwise run
                // knows that too.
                gait == FlowField.Gait.CLIMB
                        ? SkullConfig.climberMaxFallDistance : SkullConfig.gpuMaxDrop,
                SkullConfig.gpuMaxPasses,
                SkullConfig.fallCostPerBlock,
                SkullConfig.jumpCostBase,
                (float) SkullConfig.gpuFluidCost,
                (float) SkullConfig.gpuMaxJumpSpan,
                (float) SkullConfig.climbCostPerBlock,
                (float) SkullConfig.ceilingCostPerBlock,
                (float) SkullConfig.clingDropCost,
                SkullConfig.climberFallImmunity ? SkullConfig.clingDropHeight : 0.0F,
                SkullConfig.climberCeilingCrawl ? 1.0F : 0.0F,
                (float) SkullConfig.flankerViewCost,
                (float) SkullConfig.viewConeCosine,
                (float) SkullConfig.playerSightRange,
        };
    }

    /**
     * Solves one field, in place, on whatever thread calls this.
     *
     * <p>Called from the solver thread and never from the server thread: a solve waits on
     * the device, and blocking the tick on the GPU would trade a pathfinding win for a TPS
     * loss.
     *
     * @param watchers who a {@link FlowField.Gait#STEALTH} field hides from, six floats each:
     *                 eye, then unit gaze, in box coordinates. Ignored by every other gait.
     * @return the number of relaxation passes taken, or a negative error code.
     */
    public static synchronized int solve(FlowField.Gait gait, byte[] flags,
                                         int sx, int sy, int sz,
                                         int[] seeds, float[] watchers,
                                         float[] cost, int[] next) {
        if (!ready()) {
            return -5;
        }
        long cells = (long) sx * sy * sz;
        float[] rules = rules(gait);
        reserve(cells, seeds.length, watchers.length, rules.length);
        try {
            MemorySegment.copy(flags, 0, flagsBuffer, ValueLayout.JAVA_BYTE, 0, flags.length);
            MemorySegment.copy(seeds, 0, seedBuffer, ValueLayout.JAVA_INT, 0, seeds.length);
            MemorySegment.copy(watchers, 0, watcherBuffer, ValueLayout.JAVA_FLOAT, 0,
                    watchers.length);
            MemorySegment.copy(rules, 0, ruleBuffer, ValueLayout.JAVA_FLOAT, 0, rules.length);
            int passes = (int) solveHandle.invokeExact(
                    flagsBuffer, sx, sy, sz, gait.ordinal(), seedBuffer, seeds.length,
                    watcherBuffer, watchers.length / 6, ruleBuffer, rules.length,
                    costBuffer, nextBuffer);
            if (passes < 0) {
                return passes;
            }
            MemorySegment.copy(costBuffer, ValueLayout.JAVA_FLOAT, 0, cost, 0, (int) cells);
            MemorySegment.copy(nextBuffer, ValueLayout.JAVA_INT, 0, next, 0, (int) cells);
            return passes;
        } catch (Throwable failure) {
            ready = false;
            status = "solve failed: " + failure;
            SkullMod.LOG.error("[SKULL] GPU solve failed, falling back to CPU", failure);
            return -3;
        }
    }

    private static void reserve(long cells, int seeds, int watchers, int rules) {
        if (cells > cellCapacity) {
            flagsBuffer = arena.allocate(cells);
            costBuffer = arena.allocate(cells * Float.BYTES);
            nextBuffer = arena.allocate(cells * Integer.BYTES);
            cellCapacity = cells;
        }
        if (seeds > seedCapacity) {
            seedBuffer = arena.allocate((long) seeds * Integer.BYTES);
            seedCapacity = seeds;
        }
        if (watcherBuffer == null || watchers > watcherCapacity) {
            watcherCapacity = Math.max(watchers, 6);
            watcherBuffer = arena.allocate(watcherCapacity * Float.BYTES);
        }
        if (ruleBuffer == null) {
            ruleBuffer = arena.allocate((long) rules * Float.BYTES);
        }
    }
}
