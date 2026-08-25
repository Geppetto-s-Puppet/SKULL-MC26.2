package dev.skull.mixin;

import dev.skull.SkullConfig;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * No phantoms.
 *
 * <p>They were meant to be covered by the rule that nothing hostile but a SKULL zombie
 * arrives on its own, and they were not, because phantoms do not spawn the way anything
 * else does. Every other hostile is placed by the natural spawner, which asks
 * {@code checkSpawnRules} first -- which is where that rule lives. Phantoms come from a
 * {@code CustomSpawner} that runs on its own timer, counts the days since each player last
 * slept, and goes straight from {@code create} to {@code addFreshEntityWithPassengers}
 * without ever asking anything whether it should.
 *
 * <p>So the spawner itself is switched off. Cancelling its tick is also the cheapest place
 * to do it: nothing is created and thrown away, and the nightly sweep over every player
 * simply does not happen.
 */
@Mixin(PhantomSpawner.class)
public abstract class PhantomSpawnMixin {

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void skull$noPhantoms(ServerLevel level, boolean spawnEnemies, CallbackInfo ci) {
        if (SkullConfig.enabled && SkullConfig.hostileZombiesOnly) {
            ci.cancel();
        }
    }
}
