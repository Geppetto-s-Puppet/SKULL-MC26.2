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
        dev.skull.command.SkullCommand.register();
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            int tick = server.getTickCount();
            if (tick % SkullConfig.blackboardInterval == 0) {
                dev.skull.hunt.HuntBlackboard.tickAll(server);
            }
            // The flow field runs every tick because the work it does per tick is a slice of
            // a scan; the solve itself is on its own thread and nothing here waits for it.
            dev.skull.gpu.SwarmFields.tick(server);
            if (SkullConfig.draggerEnabled && tick % SkullConfig.draggerSweepInterval == 0) {
                for (net.minecraft.server.level.ServerLevel level : server.getAllLevels()) {
                    dev.skull.dragger.Dragger.sweepOrphans(level);
                }
            }
        });
    }

    /**
     * Lets a server start up already in GPU mode.
     *
     * <p>{@code /skull gpu true} is a runtime switch and stays one -- nothing about it is
     * written down, so a restart comes back on the CPU. That is the right default for a
     * setting whose failure mode is a whole server pathfinding differently than its owner
     * expects, but it is the wrong default for a server that has decided. Either
     * {@code -Dskull.gpu=true} or {@code SKULL_GPU=1} settles it at boot, which matches how
     * the rest of this mod's switches are set.
     */
    private static void readGpuSwitch() {
        boolean wanted = Boolean.getBoolean("skull.gpu")
                || "1".equals(System.getenv("SKULL_GPU"))
                || "true".equalsIgnoreCase(System.getenv("SKULL_GPU"));
        if (!wanted) {
            return;
        }
        SkullConfig.gpu = true;
        LOG.info("[SKULL] GPU pathfinding requested at startup; the device is checked on the "
                + "first tick and the mod stays on CPU if it is not there.");
    }
}
