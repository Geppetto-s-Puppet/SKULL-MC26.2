package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.spawn.SkullMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Monster;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The same rule as {@link SkullExperienceMixin}, at the level where zombies actually read it.
 *
 * <p>{@code Monster} overrides {@code shouldDropExperience} to return a flat true, which
 * shadows the version on {@code LivingEntity} entirely. So the hook on {@code LivingEntity}
 * -- the obvious place, and the only place this mod had one -- was never reached by anything
 * hostile. It was reached by Hounds, because a wolf is an animal and animals do not override
 * it, so the suppression looked like it worked wherever anyone thought to check.
 *
 * <p>Two hooks for one rule is not duplication here; it is the shape of the hierarchy. The
 * cancel on {@code dropExperience} in the other mixin would stop the orbs on its own, but a
 * predicate that answers "yes I drop experience" while nothing drops is a trap for the next
 * person to read it.
 */
@Mixin(Monster.class)
public abstract class MonsterExperienceMixin {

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
