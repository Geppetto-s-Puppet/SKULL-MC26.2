package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.dragger.Dragger;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The squid does not come off.
 *
 * <p>Plenty of ordinary things try to take it off: water pushes passengers loose, the squid
 * itself would rather be swimming, and anything that shoves the pair apart normally ends
 * with a dismount. All of it is refused while the Dragger under it is alive, so the pair
 * really is one creature and not two that happen to be stacked. When the Dragger dies the
 * refusal lifts, because at that point the squid is being removed anyway.
 */
@Mixin(Entity.class)
public abstract class DraggerMountMixin {

    @Inject(method = "removeVehicle", at = @At("HEAD"), cancellable = true)
    private void skull$tackleStaysPut(CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (!SkullConfig.enabled || !SkullConfig.draggerEnabled || !Dragger.isTackle(self)) {
            return;
        }
        Entity vehicle = self.getVehicle();
        if (vehicle != null && vehicle.isAlive() && !self.isRemoved()) {
            ci.cancel();
        }
    }
}
