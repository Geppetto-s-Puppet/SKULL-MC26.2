package dev.skull.mixin;

import dev.skull.hound.HoundSetup;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.level.ServerLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every wolf that turns up on its own is one of theirs now. */
@Mixin(Wolf.class)
public abstract class WolfSpawnMixin {

    @Inject(method = "finalizeSpawn", at = @At("RETURN"))
    private void skull$makeHound(ServerLevelAccessor level, DifficultyInstance difficulty,
                                 EntitySpawnReason reason, SpawnGroupData data,
                                 CallbackInfoReturnable<SpawnGroupData> cir) {
        HoundSetup.applyStats((Wolf) (Object) this, level);
    }
}
