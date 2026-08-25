package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.dragger.Dragger;
import dev.skull.spawn.SkullMob;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * SKULL creatures give no experience. Otherwise an endless hostile population is an endless
 * enchanting resource, and grinding the horde becomes the optimal play.
 *
 * <p>Stopped in two places, and the second is the one that matters. Answering
 * {@code shouldDropExperience} with false reads like the right hook and is not sufficient:
 * {@code dropExperience} tests {@code isAlwaysExperienceDropper} first and jumps straight
 * to the award when it holds, so that predicate is never even reached for anything that
 * claims to always drop. Cancelling the drop itself is the only place with no way past it.
 */
@Mixin(LivingEntity.class)
public abstract class SkullExperienceMixin {

    @Inject(method = "shouldDropExperience", at = @At("HEAD"), cancellable = true)
    private void skull$noExperience(CallbackInfoReturnable<Boolean> cir) {
        if (suppressed((Entity) (Object) this)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "dropExperience", at = @At("HEAD"), cancellable = true)
    private void skull$noExperienceAtAll(ServerLevel level, Entity killer, CallbackInfo ci) {
        if (suppressed((Entity) (Object) this)) {
            ci.cancel();
        }
    }

    private static boolean suppressed(Entity entity) {
        if (!SkullConfig.enabled || !SkullConfig.suppressExperience) {
            return false;
        }
        // The tackle counts too. It is half a Dragger rather than a squid, and shooting the
        // squid is the intended way to deal with one -- which should not pay better than
        // killing the body it is riding.
        return SkullMob.isOurs(entity) || Dragger.isTackle(entity);
    }
}
