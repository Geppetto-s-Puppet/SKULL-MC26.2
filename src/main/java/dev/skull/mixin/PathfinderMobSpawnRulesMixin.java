package dev.skull.mixin;

import dev.skull.spawn.SpawnPolicy;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The hook that actually catches walking hostiles.
 *
 * <p>PathfinderMob overrides checkSpawnRules and does not call super, so everything that
 * walks -- skeletons, creepers, spiders, witches -- never reaches an injection on Mob.
 */
@Mixin(PathfinderMob.class)
public abstract class PathfinderMobSpawnRulesMixin {

    @Inject(method = "checkSpawnRules", at = @At("HEAD"), cancellable = true)
    private void skull$zombiesOnly(LevelAccessor level, EntitySpawnReason reason,
                                   CallbackInfoReturnable<Boolean> cir) {
        if (SpawnPolicy.shouldRefuse(this, level, reason)) {
            cir.setReturnValue(false);
        }
    }
}
