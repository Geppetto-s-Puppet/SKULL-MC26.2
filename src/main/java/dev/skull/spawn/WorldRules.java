package dev.skull.spawn;

import dev.skull.SkullConfig;
import dev.skull.SkullMod;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;

/**
 * Forces the game rules the mod depends on, every time the server comes up.
 *
 * <p>Sleeping is the single biggest escape hatch in the game: the night this mod is built
 * around can otherwise be skipped in four seconds. Requiring more than everyone present to
 * be asleep makes the threshold unreachable without removing the bed, so beds still set a
 * spawn point and still stop phantoms -- they simply no longer end the night.
 *
 * <p>Portals get the same treatment from the other side: the delay is set so long that
 * stepping into one is never an exit.
 *
 * <p>Driving these through the command system rather than the internal rule objects means
 * one line per rule and nothing to update when the internals move -- at the cost of the
 * names being strings, which is what went wrong here. 26.x renamed every game rule to
 * snake_case, so {@code playersSleepingPercentage} stopped existing and the command failed
 * silently on every server start. Sleeping had been skipping the night the whole time.
 */
public final class WorldRules {

    private WorldRules() {
    }

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(WorldRules::apply);
    }

    private static void apply(MinecraftServer server) {
        if (!SkullConfig.enabled) {
            return;
        }
        if (SkullConfig.nightCannotBeSlept) {
            // Above a hundred percent, so no number of sleeping players ever satisfies it.
            // The bed still works: a player can lie in it and it still sets their spawn and
            // still stops phantoms. The night simply never ends because of it.
            run(server, "gamerule players_sleeping_percentage 101");
        }
        if (SkullConfig.portalsNeverTransit) {
            run(server, "gamerule allow_entering_nether_using_portals false");
            run(server, "gamerule players_nether_portal_default_delay " + SkullConfig.portalDelayTicks);
            run(server, "gamerule players_nether_portal_creative_delay " + SkullConfig.portalDelayTicks);
        }
    }

    private static void run(MinecraftServer server, String command) {
        try {
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command);
            SkullMod.LOG.info("[SKULL] applied: /{}", command);
        } catch (RuntimeException error) {
            SkullMod.LOG.warn("[SKULL] could not apply /{}: {}", command, error.toString());
        }
    }
}
