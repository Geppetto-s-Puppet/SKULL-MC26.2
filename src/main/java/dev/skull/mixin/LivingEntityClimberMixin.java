package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.variant.SkullVariant;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * How each breed deals with walls and with the ground rushing up at it.
 *
 * <p>A Climber goes up sheer faces the way a spider does and ignores falls entirely. A
 * Runner is merely hard to hurt that way: it still takes fall damage, at a fifth of the
 * usual rate, which keeps a long drop meaningful without making a two-storey shortcut
 * suicidal.
 *
 * <p>Both methods live on LivingEntity rather than Zombie, so the filtering happens here.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityClimberMixin {

    /**
     * Spiders climb by reporting themselves as being on a climbable block whenever they
     * are pressed against something. Reusing that means the whole vanilla climbing path --
     * upward movement, holding position, letting go -- applies unchanged.
     */
    @Inject(method = "onClimbable", at = @At("HEAD"), cancellable = true)
    private void skull$climbAnyWall(CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!SkullConfig.enabled || !SkullConfig.climberWallClimb) {
            return;
        }
        if (!(self instanceof Zombie) || !SkullVariant.of(self).climbs()) {
            return;
        }
        if (self.horizontalCollision) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "causeFallDamage", at = @At("HEAD"), cancellable = true)
    private void skull$climberIgnoresFalls(double distance, float multiplier, DamageSource source,
                                           CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!SkullConfig.enabled || !SkullConfig.climberFallImmunity) {
            return;
        }
        if (self instanceof Zombie && SkullVariant.of(self).climbs()) {
            cir.setReturnValue(false);
        }
    }

    /**
     * Scales the damage multiplier rather than cancelling, so a Runner still dies to a
     * genuinely enormous drop; it just shrugs off the ones it takes on purpose.
     */
    @ModifyVariable(method = "causeFallDamage", at = @At("HEAD"), index = 3, argsOnly = true)
    private float skull$runnerSoftLanding(float multiplier) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!SkullConfig.enabled || !(self instanceof Zombie)) {
            return multiplier;
        }
        if (SkullVariant.of(self).climbs()) {
            return multiplier;
        }
        return multiplier * SkullConfig.runnerFallDamageScale;
    }
}
