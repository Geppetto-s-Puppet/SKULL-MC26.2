package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.variant.VariantApplier;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.ServerLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Gives every naturally spawned zombie its SKULL variant stats. */
@Mixin(Zombie.class)
public abstract class ZombieSpawnMixin {

    @Inject(method = "finalizeSpawn", at = @At("RETURN"))
    private void skull$applyVariant(ServerLevelAccessor level, DifficultyInstance difficulty,
                                    EntitySpawnReason reason, SpawnGroupData spawnGroupData,
                                    CallbackInfoReturnable<SpawnGroupData> cir) {
        if (!SkullConfig.enabled || !SkullConfig.variants) {
            return;
        }
        Zombie self = (Zombie) (Object) this;
        if (dev.skull.spawn.Reinforcements.replaceWithHound(self, level, reason)) {
            self.discard();
            return;
        }
        VariantApplier.applyStats(self, level);
        dev.skull.spawn.Reinforcements.drawCompanions(self, level, reason);
    }
}
