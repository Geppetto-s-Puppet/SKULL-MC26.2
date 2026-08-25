package dev.skull.mixin;

import dev.skull.hound.HoundSetup;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.wolf.Wolf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hounds go away again.
 *
 * <p>This was the entity leak, and it was invisible because it looked like a design
 * decision somewhere else. A Hound is a wolf, a wolf is an {@code Animal}, and
 * {@code Animal.removeWhenFarAway} does not consult anything -- it returns a hard false.
 * Livestock is supposed to stay where it was bred, so no animal in the game has ever
 * despawned, and nothing about a wolf marks it out as an exception.
 *
 * <p>Meanwhile packs of three to ten are drawn alongside a share of every natural zombie
 * spawn. Zombies come and go on the monster rules; the Hounds with them never left. The
 * area cap held down how many could be in one place, which hid it -- the population simply
 * spread instead, and every night added more, until the server was carrying thousands of
 * wolves it could never be rid of.
 *
 * <p>A Hound is a monster wearing a wolf, so it despawns like one. Ordinary wolves, and any
 * that a player has tamed, are untouched.
 */
@Mixin(Animal.class)
public abstract class HoundDespawnMixin {

    @Inject(method = "removeWhenFarAway", at = @At("HEAD"), cancellable = true)
    private void skull$houndsAreNotLivestock(double distanceSquared,
                                             CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof Wolf wolf && HoundSetup.isHound(wolf)) {
            cir.setReturnValue(true);
        }
    }
}
