package dev.skull.mixin;

import dev.skull.leech.LeechSetup;
import net.minecraft.world.entity.monster.zombie.Drowned;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A Leech is always swimming.
 *
 * <p>Vanilla only lets a drowned enter swim mode when its quarry is itself in the water.
 * Someone sitting in a boat is not in the water, so the pursuit falls back to the land
 * movement code and the mob flounders at the surface instead of chasing. Being on the
 * water is exactly the case this creature exists to punish, so the condition is dropped.
 */
@Mixin(Drowned.class)
public abstract class DrownedSwimMixin {

    @Inject(method = "wantsToSwim", at = @At("HEAD"), cancellable = true)
    private void skull$alwaysSwim(CallbackInfoReturnable<Boolean> cir) {
        if (LeechSetup.isLeech((Drowned) (Object) this)) {
            cir.setReturnValue(true);
        }
    }
}
