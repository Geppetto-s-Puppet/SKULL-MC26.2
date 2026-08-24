package dev.skull.mixin;

import dev.skull.dragger.Dragger;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The squid is cargo, not a driver.
 *
 * <p>Vanilla decides who is steering by taking the first passenger and asking whether its
 * type is allowed to: {@code canControlVehicle} is true for everything outside the
 * {@code non_controlling_rider} tag, and that tag holds three kinds of slime and nothing
 * else. A squid therefore qualifies, so the moment one is fitted to a Dragger the game
 * considers the Dragger to be under someone else's command -- which is not what a hat is
 * for, and is the sort of thing that quietly changes how a mob is allowed to move.
 */
@Mixin(Entity.class)
public abstract class DraggerRiderMixin {

    @Inject(method = "canControlVehicle", at = @At("HEAD"), cancellable = true)
    private void skull$tackleDoesNotSteer(CallbackInfoReturnable<Boolean> cir) {
        if (Dragger.isTackle((Entity) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
