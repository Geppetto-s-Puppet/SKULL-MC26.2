package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.dragger.Dragger;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Neither half is left behind when the other is taken out of the world.
 *
 * <p>{@link DraggerBondMixin} covers dying, which is the interesting case and not the
 * common one. The common one is a despawn: a Dragger far from any player is discarded
 * outright, which never touches {@code die}, and vanilla then unseats every passenger on
 * the way out. The squid -- persistence-required, precisely so it cannot dry out or wander
 * off -- was left sitting in a field with nothing under it and no way to ever leave.
 *
 * <p>{@code remove} is the one funnel every removal goes through, and injecting at its head
 * is what makes the squid still findable: a tick later it has already been unseated.
 */
@Mixin(Entity.class)
public abstract class DraggerRemovalMixin {

    @Inject(method = "remove", at = @At("HEAD"))
    private void skull$neitherHalfIsLeftBehind(Entity.RemovalReason reason, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (!SkullConfig.enabled || !SkullConfig.draggerEnabled || self.level().isClientSide()) {
            return;
        }
        Dragger.partRemoved(self, reason);
    }
}
