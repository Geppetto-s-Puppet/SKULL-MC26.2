package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.spawn.SkullMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * SKULL creatures give no experience. Otherwise an endless hostile population is an
 * endless enchanting resource, and grinding the horde becomes the optimal play.
 */
@Mixin(LivingEntity.class)
public abstract class SkullExperienceMixin {

    @Inject(method = "shouldDropExperience", at = @At("HEAD"), cancellable = true)
    private void skull$noExperience(CallbackInfoReturnable<Boolean> cir) {
        if (!SkullConfig.enabled || !SkullConfig.suppressExperience) {
            return;
        }
        if (SkullMob.isOurs((Entity) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
