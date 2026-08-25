package dev.skull.debug;

import dev.skull.SkullConfig;
import dev.skull.SkullMod;
import dev.skull.gpu.SwarmFields;
import dev.skull.hunt.Census;
import dev.skull.variant.SkullVariant;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

/**
 * Measures what the mod actually costs, with a horde in the world and nobody watching.
 *
 * <p>Every optimisation in this mod was chosen against a guess about where the time goes,
 * and guesses about where the time goes are wrong roughly as often as they are right. So
 * this builds the shape of the problem the mod is really for -- several separate fights,
 * each with a crowd in it, all ticking at once -- and reports the one number that decides
 * whether it is playable: how long a tick takes.
 *
 * <p>It runs the same population twice, once on each pathfinder, in one session and in the
 * same world. That is the only comparison worth making: two servers, two worlds or two runs
 * differ in a dozen ways that have nothing to do with the thing being measured.
 *
 * <p>Enable with SKULL_LOADTEST. Optionally SKULL_LOADTEST_MOBS and SKULL_LOADTEST_SITES.
 */
public final class LoadProbe {

    private static final int LIFT = 40;

    private LoadProbe() {
    }

    public static void register() {
        if (System.getenv("SKULL_LOADTEST") == null) {
            return;
        }
        SkullMod.LOG.info("[SKULL] load probe armed");
        ServerTickEvents.END_SERVER_TICK.register(new Runner());
    }

    private static final class Runner implements ServerTickEvents.EndTick {

        /** Ticks of settling before each measured window, so spawning is not in the numbers. */
        private static final int SETTLE = 120;

        /** Ticks measured per mode. Six seconds is long enough to average out a solve. */
        private static final int WINDOW = 120;

        private final int siteCount = env("SKULL_LOADTEST_SITES", 4);
        private final int mobsPerSite = env("SKULL_LOADTEST_MOBS", 100);

        /**
         * Creatures with nothing to hunt, sitting where the player is not.
         *
         * <p>This is the shape the mod actually died of in play: four hundred zombies spread
         * through the buildings near a player, none of them hunting anybody, all of them
         * ticked in full. Too close to cull and far too many to pay for. A test with only the
         * siege in it never sees them, which is why it never saw the cost.
         */
        private final int idleCount = env("SKULL_LOADTEST_IDLE", 300);

        /**
         * How wide the victims circle, and how fast.
         *
         * <p>A small circle at a walking pace: someone holding a position and shuffling about
         * in it, which is what a fight actually looks like. Outrunning the horde entirely was
         * tried and is worse -- the mobs fall outside their follow range, drop their target,
         * and the test measures four hundred zombies standing about with nothing to do.
         */
        private static final double BAIT_RADIUS = 14.0D;
        private static final double BAIT_RADIANS_PER_TICK = 0.0075D;

        /** Mobs are kept between these ranges of their victim, which is where chasing happens. */
        private static final double BAND_NEAR = 16.0D;
        private static final double BAND_FAR = 64.0D;

        private int tick = -1;
        private BlockPos origin;
        private final List<Pig> bait = new ArrayList<>();
        private final it.unimi.dsi.fastutil.doubles.DoubleArrayList baitHomeX =
                new it.unimi.dsi.fastutil.doubles.DoubleArrayList();
        private final it.unimi.dsi.fastutil.doubles.DoubleArrayList baitHomeZ =
                new it.unimi.dsi.fastutil.doubles.DoubleArrayList();
        private final List<Mob> horde = new ArrayList<>();
        private final List<Mob> idlers = new ArrayList<>();

        private double cpuMillis = -1.0D;
        private double gpuMillis = -1.0D;
        private double drowseMillis = -1.0D;

        private static int env(String name, int fallback) {
            String raw = System.getenv(name);
            try {
                return raw == null ? fallback : Integer.parseInt(raw.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }

        @Override
        public void onEndTick(MinecraftServer server) {
            this.tick++;
            ServerLevel level = server.overworld();
            switch (this.tick) {
                case 1 -> {
                    // Off for the first two windows, so the third measures it and nothing else.
                    SkullConfig.drowseEnabled = false;
                    build(level);
                }
                case 10 -> populate(level);
                // CPU first, so that the GPU run inherits a world the CPU run has already
                // warmed: chunk caches, entity sections, JIT. Measuring the GPU on a cold
                // server and the CPU on a warm one would flatter the CPU.
                case SETTLE -> begin(server, false);
                case SETTLE + WINDOW -> {
                    this.cpuMillis = finish(server);
                    report(server, "CPU A*", this.cpuMillis);
                }
                case SETTLE + WINDOW + 20 -> begin(server, true);
                case SETTLE + WINDOW + 20 + WINDOW -> {
                    this.gpuMillis = finish(server);
                    report(server, "GPU flow field", this.gpuMillis);
                }
                case SETTLE + WINDOW + 40 + WINDOW -> {
                    SkullConfig.drowseEnabled = true;
                    begin(server, true);
                }
                case SETTLE + WINDOW + 40 + WINDOW * 2 -> {
                    this.drowseMillis = finish(server);
                    report(server, "GPU + drowsing idlers", this.drowseMillis);
                    verdict(server);
                }
                default -> hold(level);
            }
        }

        /** A wide flat platform with scattered pillars, so routes have something to go round. */
        private void build(ServerLevel level) {
            int half = 48 + this.siteCount * 24;
            this.origin = ProbeArena.platform(level, level.getRespawnData().pos(), LIFT, half);
            for (int dx = -half + 8; dx <= half - 8; dx += 7) {
                for (int dz = -half + 8; dz <= half - 8; dz += 7) {
                    if (((dx * 31 + dz * 17) & 3) != 0) {
                        continue;
                    }
                    for (int dy = 1; dy <= 2; dy++) {
                        level.setBlockAndUpdate(this.origin.offset(dx, dy, dz),
                                Blocks.STONE.defaultBlockState());
                    }
                }
            }
            SkullMod.LOG.info("[SKULL] load probe arena at {}, {} sites x {} mobs",
                    this.origin.toShortString(), this.siteCount, this.mobsPerSite);
        }

        /** One victim per site, well apart, with a crowd around each. */
        private void populate(ServerLevel level) {
            ProbeArena.purgeOurs(level);
            ProbeArena.clearArena(level, this.origin, 48 + this.siteCount * 24);
            for (int site = 0; site < this.siteCount; site++) {
                double angle = Math.PI * 2.0D * site / this.siteCount;
                int spread = 40 + this.siteCount * 12;
                int bx = this.origin.getX() + (int) Math.round(Math.cos(angle) * spread);
                int bz = this.origin.getZ() + (int) Math.round(Math.sin(angle) * spread);

                // Enough health to survive being chewed on for the length of the test, since
                // a victim that dies mid-window changes what is being measured.
                Pig pig = ProbeArena.bait(level,
                        new BlockPos(bx, this.origin.getY() + 1, bz), 1000.0F);
                if (pig == null) {
                    continue;
                }
                this.bait.add(pig);
                this.baitHomeX.add(bx + 0.5D);
                this.baitHomeZ.add(bz + 0.5D);

                for (int i = 0; i < this.mobsPerSite; i++) {
                    Mob mob = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
                    if (mob == null) {
                        break;
                    }
                    // A band rather than a ring: real hordes arrive strung out, and the
                    // near ones and the far ones exercise different halves of this.
                    double ring = BAND_NEAR + 4.0D + (i % (int) (BAND_FAR - BAND_NEAR - 8));
                    double spin = Math.PI * 2.0D * i / this.mobsPerSite;
                    double mx = bx + Math.cos(spin) * ring;
                    double mz = bz + Math.sin(spin) * ring;
                    mob.snapTo(mx, this.origin.getY() + 1, mz, 0.0F, 0.0F);
                    mob.finalizeSpawn(level, level.getCurrentDifficultyAt(mob.blockPosition()),
                            EntitySpawnReason.COMMAND, null);
                    mob.setPersistenceRequired();
                    level.addFreshEntity(mob);
                    this.horde.add(mob);
                }
            }
            populateIdle(level);
            SkullMod.LOG.info("[SKULL] load probe: {} mobs around {} victims, "
                            + "plus {} idle with nothing to hunt",
                    this.horde.size(), this.bait.size(), this.idlers.size());
        }

        /** A loose crowd well away from the fight, hunting nobody. */
        private void populateIdle(ServerLevel level) {
            int half = 48 + this.siteCount * 24;
            for (int i = 0; i < this.idleCount; i++) {
                Mob mob = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
                if (mob == null) {
                    break;
                }
                // Packed fairly tight, the way they end up inside a building, so that the
                // shoving cost is in the measurement too.
                double angle = i * 2.399963D;
                double ring = half - 20 - (i % 10);
                mob.snapTo(this.origin.getX() + Math.cos(angle) * ring,
                        this.origin.getY() + 1,
                        this.origin.getZ() + Math.sin(angle) * ring, 0.0F, 0.0F);
                mob.finalizeSpawn(level, level.getCurrentDifficultyAt(mob.blockPosition()),
                        EntitySpawnReason.COMMAND, null);
                mob.setPersistenceRequired();
                level.addFreshEntity(mob);
                this.idlers.add(mob);
            }
        }

        /**
         * Keeps the fight in the phase that is actually worth measuring.
         *
         * <p>The first version of this let the horde arrive, and then measured four hundred
         * zombies standing in a pile chewing on a pig -- which is not the pathfinding problem
         * at all. Every mob was inside the close-range band where the field deliberately hands
         * back to A*, so the comparison was A* against A* plus the cost of maintaining a field
         * nobody read, and GPU mode duly lost by exactly that cost.
         *
         * <p>So the bait walks. It circles at about the speed of a player jogging, the horde
         * chases and never quite arrives, and what gets measured is a horde converging from a
         * distance -- which is the thing this mod is for and the thing a server dies of.
         */
        private void hold(ServerLevel level) {
            if (this.horde.isEmpty()) {
                return;
            }
            walkTheBait();
            if (this.tick % 10 != 0) {
                return;
            }
            for (Pig pig : this.bait) {
                if (pig.isAlive()) {
                    pig.setHealth(1000.0F);
                }
            }
            for (int i = 0; i < this.horde.size(); i++) {
                Mob mob = this.horde.get(i);
                if (!mob.isAlive()) {
                    continue;
                }
                Pig own = this.bait.get(i % Math.max(1, this.bait.size()));
                if (!own.isAlive()) {
                    continue;
                }
                double distance = Math.sqrt(mob.distanceToSqr(own));
                // A mob that has arrived is sent back out to the edge of the band. A real
                // siege is a stream, not a queue: the ones at the front die and are replaced
                // by fresh arrivals from the dark, so the population doing the expensive
                // thing -- crossing open ground towards a victim -- stays roughly constant.
                // Letting them pile up instead measures four hundred zombies in melee, which
                // is a collision problem and not a pathfinding one.
                if (distance < BAND_NEAR || distance > BAND_FAR) {
                    double angle = (mob.getId() * 2.399963D) + this.tick * 0.001D;
                    double range = BAND_FAR - 8.0D - (mob.getId() % 12);
                    mob.snapTo(own.getX() + Math.cos(angle) * range,
                            this.origin.getY() + 1,
                            own.getZ() + Math.sin(angle) * range,
                            0.0F, 0.0F);
                    mob.getNavigation().stop();
                }
                // Targets are set rather than found: only players are acquired at full follow
                // range, and everything else has to be within the much shorter secondary
                // range, which no mob in the band would be.
                if (mob.getTarget() != own) {
                    mob.setTarget(own);
                }
            }
        }

        /** Moves each victim around a small circle, at roughly a jogging pace. */
        private void walkTheBait() {
            double angle = this.tick * BAIT_RADIANS_PER_TICK;
            for (int i = 0; i < this.bait.size(); i++) {
                Pig pig = this.bait.get(i);
                if (!pig.isAlive()) {
                    continue;
                }
                double own = angle + Math.PI * 2.0D * i / Math.max(1, this.bait.size());
                double bx = this.baitHomeX.getDouble(i) + Math.cos(own) * BAIT_RADIUS;
                double bz = this.baitHomeZ.getDouble(i) + Math.sin(own) * BAIT_RADIUS;
                pig.snapTo(bx, this.origin.getY() + 1, bz, 0.0F, 0.0F);
            }
        }

        private void begin(MinecraftServer server, boolean gpu) {
            SkullConfig.gpu = gpu;
            if (!gpu) {
                SwarmFields.clear();
            }
            Timings.reset();
            dev.skull.gpu.FlowRouting.resetTally();
            SkullMod.LOG.info("[SKULL] load probe: measuring {}",
                    gpu ? "GPU flow field" : "CPU A*");
        }

        /**
         * The server keeps a rolling hundred ticks of timings, so reading it at the end of a
         * window a little longer than that gives the mean of the window and nothing else.
         */
        private double finish(MinecraftServer server) {
            return server.getAverageTickTimeNanos() / 1.0e6;
        }

        private void report(MinecraftServer server, String label, double millis) {
            ServerLevel level = server.overworld();
            int alive = 0;
            for (Mob mob : this.horde) {
                if (mob.isAlive()) {
                    alive++;
                }
            }
            SkullMod.LOG.info("[SKULL] load probe  {}: mean tick {} ms with {} mobs of ours "
                            + "({} still alive), census sees {}",
                    label, String.format("%.2f", millis), this.horde.size(), alive,
                    Census.of(level).ourCount());
            for (String line : SwarmFields.report()) {
                SkullMod.LOG.info("[SKULL] load probe    {}", line);
            }
            for (String line : Timings.report(WINDOW)) {
                SkullMod.LOG.info("[SKULL] load probe    {}", line);
            }
        }

        private void verdict(MinecraftServer server) {
            report("CPU A*", this.cpuMillis, this.gpuMillis, "GPU flow field");
            report("GPU flow field", this.gpuMillis, this.drowseMillis, "GPU + drowsing");
            report("CPU A*", this.cpuMillis, this.drowseMillis, "both together");
            SkullMod.LOG.info("[SKULL] load probe          a tick has 50 ms; anything under "
                    + "that is 20 TPS with room to spare");
            server.halt(false);
        }

        private static void report(String fromLabel, double from, double to, String toLabel) {
            if (from <= 0 || to <= 0) {
                return;
            }
            double change = (from - to) / from * 100.0D;
            SkullMod.LOG.info("[SKULL] load probe VERDICT  {} {} ms -> {} {} ms  ({}{}%)",
                    fromLabel, String.format("%.2f", from), toLabel, String.format("%.2f", to),
                    change >= 0 ? "-" : "+", String.format("%.1f", Math.abs(change)));
        }
    }
}
