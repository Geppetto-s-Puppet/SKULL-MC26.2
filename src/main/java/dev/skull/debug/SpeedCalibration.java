package dev.skull.debug;

import dev.skull.SkullMod;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Measures how a mob's MOVEMENT_SPEED attribute maps to blocks per second, by driving
 * test zombies in a straight line with the move control and timing them.
 *
 * <p>This exists because the attribute is not comparable to the player's 0.1: the two go
 * through different movement paths, so the conversion has to be measured rather than
 * assumed. Enable with the SKULL_CALIBRATE environment variable.
 */
public final class SpeedCalibration {

    /** A sprinting player travels 5.612 blocks per second. */
    public static final double PLAYER_SPRINT_BLOCKS_PER_SECOND = 5.612D;

    private static final double[] TEST_SPEEDS = {0.35D, 0.42D, 0.50D, 0.60D, 0.70D};
    private static final int SETTLE_TICKS = 40;
    private static final int MEASURE_TICKS = 100;

    private SpeedCalibration() {
    }

    public static void register() {
        if (System.getenv("SKULL_CALIBRATE") == null) {
            return;
        }
        SkullMod.LOG.info("[SKULL] speed calibration armed");
        ServerTickEvents.END_SERVER_TICK.register(new Runner());
    }

    private static final class Runner implements ServerTickEvents.EndTick {
        private final List<Zombie> subjects = new ArrayList<>();
        private final List<Vec3> startPositions = new ArrayList<>();
        private int tick = -1;

        @Override
        public void onEndTick(net.minecraft.server.MinecraftServer server) {
            ServerLevel level = server.overworld();
            this.tick++;

            if (this.tick == 0) {
                spawnSubjects(level);
                return;
            }
            if (this.subjects.isEmpty()) {
                return;
            }

            // Keep pushing every subject towards a point far along +X so they stay at
            // full speed for the whole measurement.
            for (Zombie zombie : this.subjects) {
                zombie.getMoveControl().setWantedPosition(
                        zombie.getX() + 1000.0D, zombie.getY(), zombie.getZ(), 1.0D);
            }

            if (this.tick % 20 == 0) {
                Zombie probe = this.subjects.getFirst();
                SkullMod.LOG.info("[SKULL] t={} pos={} onGround={} alive={} entityTicking={} hasWanted={}",
                        this.tick,
                        String.format("%.2f/%.2f/%.2f", probe.getX(), probe.getY(), probe.getZ()),
                        probe.onGround(), probe.isAlive(),
                        level.isPositionEntityTicking(probe.blockPosition()),
                        probe.getMoveControl().hasWanted());
            }

            if (this.tick == SETTLE_TICKS) {
                this.startPositions.clear();
                for (Zombie zombie : this.subjects) {
                    this.startPositions.add(zombie.position());
                }
            } else if (this.tick == SETTLE_TICKS + MEASURE_TICKS) {
                report();
                this.subjects.forEach(Zombie::discard);
                this.subjects.clear();
            }
        }

        private void spawnSubjects(ServerLevel level) {
            for (int cx = -1; cx <= 10; cx++) {
                for (int cz = -1; cz <= 1; cz++) {
                    level.setChunkForced(cx, cz, true);
                }
            }
            int groundY = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, 0, 0);
            BlockPos spawn = new BlockPos(0, groundY, 0);
            for (int i = 0; i < TEST_SPEEDS.length; i++) {
                Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
                if (zombie == null) {
                    SkullMod.LOG.error("[SKULL] calibration could not create a zombie");
                    return;
                }
                zombie.snapTo(spawn.getX() + 0.5D, (double) spawn.getY(), spawn.getZ() + 0.5D + i * 4, 0.0F, 0.0F);
                zombie.setPersistenceRequired();
                zombie.setInvulnerable(true);
                // Strip the AI so nothing competes with the move control.
                zombie.getGoalSelector().removeAllGoals(goal -> true);

                AttributeInstance speed = zombie.getAttribute(Attributes.MOVEMENT_SPEED);
                if (speed != null) {
                    speed.setBaseValue(TEST_SPEEDS[i]);
                }
                level.addFreshEntity(zombie);
                this.subjects.add(zombie);
            }
            SkullMod.LOG.info("[SKULL] calibration spawned {} subjects", this.subjects.size());
        }

        private void report() {
            SkullMod.LOG.info("[SKULL] ==== MOVEMENT_SPEED calibration ====");
            double[] measured = new double[this.subjects.size()];
            for (int i = 0; i < this.subjects.size(); i++) {
                Vec3 from = this.startPositions.get(i);
                Vec3 to = this.subjects.get(i).position();
                double blocks = Math.sqrt((to.x - from.x) * (to.x - from.x) + (to.z - from.z) * (to.z - from.z));
                measured[i] = blocks / (MEASURE_TICKS / 20.0D);
                SkullMod.LOG.info("[SKULL] attribute {} -> {} blocks/s (endX={} alive={} burning={})",
                        String.format("%.3f", TEST_SPEEDS[i]), String.format("%.3f", measured[i]),
                        String.format("%.1f", to.x),
                        this.subjects.get(i).isAlive(), this.subjects.get(i).isOnFire());
            }
            // The mapping is markedly non-linear, so interpolate between the bracketing
            // samples rather than fitting a single ratio.
            logTarget("player sprint", PLAYER_SPRINT_BLOCKS_PER_SECOND, measured);
            logTarget("half sprint", PLAYER_SPRINT_BLOCKS_PER_SECOND * 0.5D, measured);
            SkullMod.LOG.info("[SKULL] ====================================");
        }

        private static void logTarget(String label, double targetBlocksPerSecond, double[] measured) {
            for (int i = 0; i < measured.length - 1; i++) {
                if (measured[i] <= targetBlocksPerSecond && targetBlocksPerSecond <= measured[i + 1]) {
                    double span = measured[i + 1] - measured[i];
                    double t = span == 0.0D ? 0.0D : (targetBlocksPerSecond - measured[i]) / span;
                    double attribute = TEST_SPEEDS[i] + t * (TEST_SPEEDS[i + 1] - TEST_SPEEDS[i]);
                    SkullMod.LOG.info("[SKULL] => {} ({} b/s) == attribute {}",
                            label, String.format("%.3f", targetBlocksPerSecond), String.format("%.4f", attribute));
                    return;
                }
            }
            SkullMod.LOG.warn("[SKULL] => {} ({} b/s) is outside the sampled range",
                    label, String.format("%.3f", targetBlocksPerSecond));
        }
    }
}
