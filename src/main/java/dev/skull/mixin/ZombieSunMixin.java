package dev.skull.mixin;

import dev.skull.SkullConfig;
import net.minecraft.world.entity.monster.zombie.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The Runner head already shields a zombie from the sun, but that relies on the head slot
 * staying occupied. This makes the immunity unconditional.
 */
@Mixin(Zombie.class)
public abstract class ZombieSunMixin {

    @Inject(method = "isSunSensitive", at = @At("HEAD"), cancellable = true)
    private void skull$neverBurn(CallbackInfoReturnable<Boolean> cir) {
        if (SkullConfig.enabled && SkullConfig.sunImmune) {
            cir.setReturnValue(false);
        }
    }
}
