package dev.skull.food;

import dev.skull.SkullConfig;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * Stamps and relabels the food players are carrying.
 *
 * <p>Sweeping inventories catches every way an item can arrive -- picked up, crafted, taken
 * from a furnace or a chest, handed over by a command, pulled from the creative menu --
 * without having to find and hook each of those paths separately. At one pass a second
 * over a few dozen slots the cost does not register.
 */
public final class PantryWatch {

    private PantryWatch() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(PantryWatch::sweep);
    }

    private static void sweep(MinecraftServer server) {
        if (!SkullConfig.enabled || !SkullConfig.foodExpiry) {
            return;
        }
        if (server.getTickCount() % SkullConfig.pantrySweepTicks != 0) {
            return;
        }
        for (ServerLevel level : server.getAllLevels()) {
            for (ServerPlayer player : level.players()) {
                var inventory = player.getInventory();
                for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                    ItemStack stack = inventory.getItem(slot);
                    if (!Freshness.isFood(stack)) {
                        continue;
                    }
                    Freshness.stampIfNew(stack, level);
                    Freshness.updateLabel(stack, level);
                }
            }
        }
    }
}
