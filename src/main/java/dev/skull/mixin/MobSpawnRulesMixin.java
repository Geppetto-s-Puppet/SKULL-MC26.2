package dev.skull.mixin;

import dev.skull.spawn.SpawnPolicy;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Covers the hostiles that are not PathfinderMob -- slimes, ghasts, phantoms -- which do
 * still reach this method.
 */
@Mixin(Mob.class)
public abstract class MobSpawnRulesMixin {

    @Inject(method = "checkSpawnRules", at = @At("HEAD"), cancellable = true)
    private void skull$zombiesOnly(LevelAccessor level, EntitySpawnReason reason,
                                   CallbackInfoReturnable<Boolean> cir) {
        if (SpawnPolicy.shouldRefuse(this, level, reason)) {
            cir.setReturnValue(false);
        }
    }
}
