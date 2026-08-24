package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.dragger.Dragger;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Keeps the Dragger and its squid alive together, and only together.
 *
 * <p>The squid is immune to everything the world does to a squid out of water -- drying
 * out, suffocating, falling -- because it is not out of water by accident, it is riding on
 * a zombie's head, and a creature that dissolves within seconds of spawning is not a
 * creature. It stays entirely killable by anything that means to kill it, which is the
 * point: shooting the squid is a real way to deal with a Dragger, and possibly the better
 * one, since the tackle is what the line comes out of.
 */
@Mixin(LivingEntity.class)
public abstract class DraggerBondMixin {

    /** What the world does to a fish on land. None of it applies to a fish on a zombie. */
    @Inject(method = "hurtServer", at = @At("HEAD"), cancellable = true)
    private void skull$tackleShrugsOffTheWorld(ServerLevel level, DamageSource source,
                                               float amount, CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!SkullConfig.enabled || !SkullConfig.draggerEnabled || !Dragger.isTackle(self)) {
            return;
        }
        if (source.is(DamageTypes.DRY_OUT)
                || source.is(DamageTypes.DROWN)
                || source.is(DamageTypes.IN_WALL)
                || source.is(DamageTypes.FALL)
                || source.is(DamageTypeTags.IS_FIRE)
                || source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            cir.setReturnValue(false);
        }
    }

    /**
     * Neither half outlives the other. Half a Dragger is not a weaker Dragger, it is a
     * zombie wearing a strange hat or a squid drowning in air, and neither is a thing this
     * mod should ever leave lying about.
     */
    @Inject(method = "die", at = @At("HEAD"))
    private void skull$oneDiesBothDie(DamageSource source, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!SkullConfig.enabled || !SkullConfig.draggerEnabled) {
            return;
        }
        if (self.level().isClientSide()) {
            return;
        }
        Dragger.breakPair(self);
    }
}
