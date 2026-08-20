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
        dev.skull.food.Freshness.register();
        dev.skull.food.PantryWatch.register();
        dev.skull.debug.SpeedCalibration.register();
        dev.skull.debug.SelfTest.register();
        dev.skull.debug.PathProbe.register();
        dev.skull.debug.TestArena.register();
        dev.skull.command.SkullCommand.register();
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % SkullConfig.blackboardInterval == 0) {
                dev.skull.hunt.HuntBlackboard.tickAll(server);
            }
        });
    }
}
