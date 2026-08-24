package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.inventory.HotbarLock;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Refuses any click that would move a blocker.
 *
 * <p>Filling the slots is only half of it: without this the player simply picks the pane
 * up and puts it somewhere else. Rejecting the interaction server-side is what makes the
 * slot genuinely unusable rather than merely occupied.
 */
@Mixin(AbstractContainerMenu.class)
public abstract class ContainerLockMixin {

    @Inject(method = "clicked", at = @At("HEAD"), cancellable = true)
    private void skull$refuseLockedSlots(int slotId, int button, ContainerInput input,
                                         Player player, CallbackInfo ci) {
        if (!SkullConfig.enabled || !SkullConfig.hotbarOnly) {
            return;
        }
        AbstractContainerMenu menu = (AbstractContainerMenu) (Object) this;
        if (slotId < 0 || slotId >= menu.slots.size()) {
            return;
        }
        Slot slot = menu.getSlot(slotId);
        if (HotbarLock.isBlocker(slot.getItem()) || HotbarLock.isBlocker(menu.getCarried())) {
            ci.cancel();
        }
    }
}
