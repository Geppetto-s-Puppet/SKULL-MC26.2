package dev.skull.debug;

import dev.skull.SkullConfig;
import dev.skull.SkullMod;
import dev.skull.gpu.FlowRouting;
import dev.skull.gpu.SwarmFields;
import dev.skull.leech.LeechSetup;
import dev.skull.variant.SkullVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.monster.zombie.Drowned;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.block.Blocks;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Do they actually get there? Each breed in turn, on foot from one side of a wall to the other, GPU then CPU. */
final class BenchChase {
    private static final int HALF = 28, LIMIT = 1200, N = 30, REPEATS = 2;  // repeat 0: the gap is near, repeat 1: the gap is far round
    private static final String[] BREEDS = {"RUNNER", "CLIMBER", "STALKER", "FLANKER", "DRAGGER", "LEECH"};
    private static int tick = -1, trial = -1, since;
    private static BlockPos origin;
    private static Pig pig;
    private static final List<Zombie> horde = new ArrayList<>();
    private static int[] arrived;
    private static PrintWriter out;

    static void step(MinecraftServer server) throws java.io.IOException {
        tick++;
        ServerLevel level = server.overworld();
        if (tick == 5) {
            SkullConfig.drowseEnabled = false;
            Path dir = Path.of(System.getenv("SKULL_BENCH_OUT"));
            Files.createDirectories(dir);
            out = new PrintWriter(Files.newBufferedWriter(dir.resolve("chase.csv")));
            out.println("breed,mode,repeat,creature,arrival_tick,last_distance");
            origin = ProbeArena.platform(level, level.getRespawnData().pos(), 40, HALF, true);
            return;
        }
        if (tick < 20) {
            return;
        }
        if (trial < 0 || tick - since > LIMIT || done()) {
            if (trial >= 0) {
                report();
            }
            if (++trial >= BREEDS.length * REPEATS * 2) {
                out.close();
                tick = Integer.MIN_VALUE / 2;
                server.halt(false);
                return;
            }
            start(level);
        }
        pig.setHealth(1024);
        for (int i = 0; i < horde.size(); i++) {
            Zombie mob = horde.get(i);
            mob.setHealth(mob.getMaxHealth());
            if (mob.getTarget() != pig) {
                mob.setTarget(pig);
            }
            if (arrived[i] < 0 && mob.distanceTo(pig) < 3.0F) {
                arrived[i] = tick - since;
            }
        }
    }

    private static boolean done() {
        for (int at : arrived) {
            if (at < 0) {
                return false;
            }
        }
        return true;
    }

    private static String breed() {
        return BREEDS[trial / (REPEATS * 2)];
    }

    private static void start(ServerLevel level) {
        for (Zombie old : horde) {
            old.discard();
        }
        horde.clear();
        if (pig != null) {
            pig.discard();
        }
        ProbeArena.purgeOurs(level);
        since = tick;
        SkullConfig.gpu = trial % 2 == 0;
        SwarmFields.clear();
        FlowRouting.resetTally();
        if (!dev.skull.gpu.FlowSolver.ready()) {
            throw new IllegalStateException("no GPU solver: " + dev.skull.gpu.FlowSolver.status());
        }
        int gap = trial / 2 % REPEATS == 0 ? -14 : 12;
        for (int dx = -HALF; dx <= HALF; dx++) {
            for (int dy = 1; dy <= ProbeArena.HEADROOM; dy++) {
                level.setBlockAndUpdate(origin.offset(dx, dy, 0),
                        (dx == gap ? Blocks.AIR : Blocks.STONE).defaultBlockState());
            }
        }
        boolean wet = breed().equals("LEECH");
        if (wet) {
            for (int dx = -26; dx <= 26; dx++) {
                for (int dz = 5; dz <= 13; dz++) {
                    boolean stone = dx == -26 || dx == 26 || dz == 5 || dz == 13 || dx == 0 && dz != 12;
                    for (int dy = 1; dy <= 4; dy++) {
                        level.setBlockAndUpdate(origin.offset(dx, dy, dz), (stone ? Blocks.STONE
                                : dy == 4 ? Blocks.AIR : Blocks.WATER).defaultBlockState());
                    }
                }
            }
        }
        pig = ProbeArena.bait(level, wet ? origin.offset(-24, 2, 7) : origin.offset(-20, 1, -20), 0);
        pig.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
        arrived = new int[N];
        java.util.Arrays.fill(arrived, -1);
        for (int i = 0; i < N; i++) {
            Zombie mob;
            BlockPos at;
            if (wet) {
                Drowned leech = EntityTypes.DROWNED.create(level, EntitySpawnReason.COMMAND);
                LeechSetup.applyStats(leech);
                mob = leech;
                at = origin.offset(20 + i % 5, 2 + i / 25, 6 + i / 5 % 5);
            } else {
                mob = ProbeArena.drawBreed(level, SkullVariant.valueOf(breed()));
                at = origin.offset(-24 + i % 10, 1, 17 + i / 10 * 2);
            }
            mob.snapTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0, 0);
            if (!wet) {
                mob.finalizeSpawn(level, level.getCurrentDifficultyAt(at), EntitySpawnReason.COMMAND, null);
            }
            mob.setPersistenceRequired();
            level.addFreshEntity(mob);
            mob.setTarget(pig);
            horde.add(mob);
        }
    }

    private static void report() {
        int there = 0;
        for (int i = 0; i < N; i++) {
            there += arrived[i] >= 0 ? 1 : 0;
            out.println(breed() + "," + (trial % 2 == 0 ? "gpu" : "cpu") + "," + trial / 2 % REPEATS + "," + i + ","
                    + arrived[i] + "," + String.format("%.1f", horde.get(i).distanceTo(pig)));
        }
        out.flush();
        SkullMod.LOG.info("[BENCH] chase {} {}: {}/{} arrived, {}", breed(), trial % 2 == 0 ? "gpu" : "cpu", there, N,
                FlowRouting.tallyLine());
    }

    private BenchChase() {
    }
}
