package dev.skull.mixin;

import dev.skull.SkullConfig;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Injuries stop being something you walk off.
 *
 * <p>A bad landing leaves a player limping for half a day, which turns every drop into a
 * decision rather than a shortcut -- and a limp with the horde already after you is a much
 * worse outcome than the damage was. The effects are given without particles so the player
 * is not lit up for every mob in sight while they carry them.
 */
@Mixin(LivingEntity.class)
public abstract class AfflictionMixin {

    @Inject(method = "causeFallDamage", at = @At("RETURN"))
    private void skull$limpAfterFalling(double distance, float multiplier, DamageSource source,
                                        CallbackInfoReturnable<Boolean> cir) {
        if (!SkullConfig.enabled || !SkullConfig.fallLeavesLimp || !cir.getReturnValueZ()) {
            return;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        if (self instanceof Player) {
            self.addEffect(new MobEffectInstance(MobEffects.SLOWNESS,
                    SkullConfig.afflictionTicks, 0, false, false, false));
        }
    }
}
