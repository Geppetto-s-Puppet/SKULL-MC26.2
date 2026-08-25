package dev.skull;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SkullMod implements ModInitializer {
    public static final String MOD_ID = "skull";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        LOG.info("[SKULL] initializing");
        readGpuSwitch();
        dev.skull.food.Freshness.register();
        dev.skull.food.PantryWatch.register();
        dev.skull.inventory.HotbarLock.register();
        dev.skull.spawn.EntityWatch.register();
        dev.skull.spawn.WorldRules.register();
        dev.skull.debug.SpeedCalibration.register();
        dev.skull.debug.SelfTest.register();
        dev.skull.debug.PathProbe.register();
        dev.skull.debug.TestArena.register();
        dev.skull.debug.FlowProbe.register();
        dev.skull.debug.DraggerProbe.register();
        dev.skull.debug.LoadProbe.register();
        dev.skull.debug.PopulationProbe.register();
        dev.skull.debug.StalkerProbe.register();
        dev.skull.debug.BreachProbe.register();
        dev.skull.debug.TargetProbe.register();
        dev.skull.command.SkullCommand.register();
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(
                dev.skull.spawn.Moon::announce);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(
                server -> dev.skull.hunt.Census.forget());
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            int tick = server.getTickCount();
            // First, because everything below reads it: one pass over the level's entities
            // in place of the per-mob sweeps that used to make a horde quadratic.
            long at = dev.skull.debug.Timings.begin();
            dev.skull.hunt.Census.tick(server);
            dev.skull.debug.Timings.end(dev.skull.debug.Timings.Phase.CENSUS, at);

            if (tick % SkullConfig.blackboardInterval == 0) {
                at = dev.skull.debug.Timings.begin();
                dev.skull.hunt.HuntBlackboard.tickAll(server);
                dev.skull.debug.Timings.end(dev.skull.debug.Timings.Phase.BLACKBOARD, at);
            }
            // The flow field runs every tick because the work it does per tick is a slice of
            // a scan; the solve itself is on its own thread and nothing here waits for it.
            dev.skull.gpu.SwarmFields.tick(server);

            if (tick % SkullConfig.cullInterval == 0) {
                at = dev.skull.debug.Timings.begin();
                dev.skull.spawn.Turnover.cull(server);
                dev.skull.debug.Timings.end(dev.skull.debug.Timings.Phase.SWEEP, at);
            }
            if (SkullConfig.draggerEnabled && tick % SkullConfig.draggerSweepInterval == 0) {
                at = dev.skull.debug.Timings.begin();
                for (net.minecraft.server.level.ServerLevel level : server.getAllLevels()) {
                    dev.skull.dragger.Dragger.sweepOrphans(level);
                }
                dev.skull.debug.Timings.end(dev.skull.debug.Timings.Phase.SWEEP, at);
            }
        });
    }

    /**
     * Lets a server be told at boot which pathfinder to use.
     *
     * <p>GPU mode is the default now that it has a CPU fall-through under every case it
     * declines, so this exists for the other direction: a server that wants the A*-only
     * behaviour without having to type the command after every restart. Either
     * {@code -Dskull.gpu=false} or {@code SKULL_GPU=0} settles it, which matches how the rest
     * of this mod is switched about.
     */
    private static void readGpuSwitch() {
        String asked = System.getProperty("skull.gpu", System.getenv("SKULL_GPU"));
        if (asked == null || asked.isBlank()) {
            return;
        }
        SkullConfig.gpu = "1".equals(asked) || "true".equalsIgnoreCase(asked)
                || "yes".equalsIgnoreCase(asked);
        LOG.info("[SKULL] pathfinding set at startup to {}",
                SkullConfig.gpu ? "GPU flow field" : "CPU A*");
    }
}
