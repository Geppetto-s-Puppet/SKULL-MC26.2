package dev.skull.mixin;

import dev.skull.SkullConfig;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Removes the post-hit invulnerability window, but only for blows landed by zombies.
 *
 * <p>Vanilla gives everything half a second of immunity after being hit, which means a
 * crowd of zombies does barely more damage than one of them: the extra blows land during
 * the window and are thrown away. Being surrounded should be the dangerous part, so every
 * zombie in the pile gets to connect.
 *
 * <p>Only the zombies bypass it. A player swinging at a horde still gets the normal
 * cooldown on each target, so this does not turn into a free damage multiplier for them.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityHitDelayMixin {

    @Inject(method = "hurtServer", at = @At("HEAD"))
    private void skull$zombieHitsAlwaysLand(ServerLevel level, DamageSource source, float amount,
                                            CallbackInfoReturnable<Boolean> cir) {
        if (!SkullConfig.enabled || !SkullConfig.zombieHitsIgnoreInvulnerability) {
            return;
        }
        if (source.getEntity() instanceof Zombie || source.getDirectEntity() instanceof Zombie) {
            // Clearing the timer is what the vanilla check reads, so the blow is treated as
            // the first one rather than being folded into the previous hit.
            ((LivingEntity) (Object) this).invulnerableTime = 0;
        }
    }
}
