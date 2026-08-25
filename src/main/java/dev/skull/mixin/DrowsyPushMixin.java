package dev.skull.mixin;

import dev.skull.spawn.Drowse;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Drowsing creatures do not shove each other about.
 *
 * <p>Shoving is the cost nobody budgets for, because it does not look like AI. Every living
 * thing asks the world for everything overlapping it, every tick, and pushes each one: in a
 * loose crowd that is nothing, and in a hundred zombies packed into a building it is a
 * hundred queries each returning most of the other ninety-nine. It is the one genuinely
 * quadratic thing left, and it gets quadratic exactly where the population piles up.
 *
 * <p>Skipped on the same schedule as the rest of the brain rather than switched off, so a
 * crowd still spreads out -- at a quarter speed, which is imperceptible at the distance this
 * applies from and is the difference between a pile that costs something and one that does
 * not.
 */
@Mixin(LivingEntity.class)
public abstract class DrowsyPushMixin {

    @Inject(method = "pushEntities", at = @At("HEAD"), cancellable = true)
    private void skull$drowsyDoNotShove(CallbackInfo ci) {
        if ((Object) this instanceof Mob mob && Drowse.skipThisTick(mob)) {
            ci.cancel();
        }
    }
}
