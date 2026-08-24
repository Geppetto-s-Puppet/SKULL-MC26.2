package dev.skull.inventory;

import dev.skull.SkullConfig;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.LinkedHashSet;

/**
 * Cuts the player down to what they can carry on their belt.
 *
 * <p>Twenty-seven spare slots is what makes a trip out safe: enough food, enough blocks,
 * enough spare tools that nothing that happens matters very much. A hotbar forces every
 * outing to be a choice about what to leave behind, which is where the tension in a
 * survival run actually lives.
 *
 * <p>The lock is a blocker item rather than a rule, because an item is something the
 * client already knows how to draw and refuses to move on its own once the click is
 * rejected. It carries the vanishing curse so a death leaves no pile of them behind, no
 * tooltip so hovering says nothing, and no glint so it does not look enchanted.
 *
 * <p>Nothing is ever destroyed: only slots that are already empty get filled. Anything a
 * player is still carrying stays where it is, and stays movable, until they take it out --
 * and the slot locks behind them.
 */
public final class HotbarLock {

    private static final String BLOCKER_KEY = "skull_blocker";

    private HotbarLock() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(HotbarLock::sweep);
    }

    public static boolean isBlocker(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return false;
        }
        CompoundTag tag = data.copyTag();
        return tag.getBoolean(BLOCKER_KEY).orElse(false);
    }

    private static void sweep(MinecraftServer server) {
        if (!SkullConfig.enabled || !SkullConfig.hotbarOnly) {
            return;
        }
        if (server.getTickCount() % SkullConfig.hotbarLockSweepTicks != 0) {
            return;
        }
        for (ServerLevel level : server.getAllLevels()) {
            for (ServerPlayer player : level.players()) {
                lock(player);
            }
        }
    }

    private static void lock(ServerPlayer player) {
        var inventory = player.getInventory();
        int last = Math.min(SkullConfig.lockedLastSlot, inventory.getContainerSize() - 1);
        boolean changed = false;
        for (int slot = SkullConfig.lockedFirstSlot; slot <= last; slot++) {
            if (!inventory.getItem(slot).isEmpty()) {
                continue;
            }
            inventory.setItem(slot, blocker(player));
            changed = true;
        }
        if (changed) {
            player.containerMenu.broadcastChanges();
        }
    }

    private static ItemStack blocker(ServerPlayer player) {
        ItemStack stack = new ItemStack(Items.IRON_BARS);
        stack.set(DataComponents.CUSTOM_NAME, Component.empty());
        stack.set(DataComponents.TOOLTIP_DISPLAY, new TooltipDisplay(true, new LinkedHashSet<>()));
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, false);
        stack.enchant(player.level().registryAccess()
                .lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.VANISHING_CURSE), 1);
        CustomData.update(DataComponents.CUSTOM_DATA, stack,
                tag -> tag.putBoolean(BLOCKER_KEY, true));
        return stack;
    }
}
