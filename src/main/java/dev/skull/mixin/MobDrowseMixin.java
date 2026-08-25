package dev.skull.mixin;

import dev.skull.spawn.Drowse;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Ticks a drowsing creature's brain at a quarter rate.
 *
 * <p>{@code serverAiStep} is the whole of the expensive half of a mob: sensing, both goal
 * selectors, the navigation, and the three controls. Skipping it is skipping all of that at
 * once, which is why the saving is worth having and also why the condition for it has to be
 * strict -- see {@link Drowse}.
 *
 * <p>Not all of it, though. Movement is re-run by hand, so the only thing a throttled
 * creature actually loses is its decisions -- see the comments below.
 */
@Mixin(Mob.class)
public abstract class MobDrowseMixin {

    @Inject(method = "serverAiStep", at = @At("HEAD"), cancellable = true)
    private void skull$drowse(CallbackInfo ci) {
        Mob self = (Mob) (Object) this;
        if (!Drowse.skipThisTick(self)) {
            return;
        }
        // Vanilla advances this as the first thing the method does, and the despawn rules
        // read it to decide a creature has been idle long enough to remove. Letting it run
        // at a sixteenth speed would make the cheapest creatures the ones that stay longest,
        // which is precisely backwards.
        self.setNoActionTime(self.getNoActionTime() + 1);

        // The body keeps going even though the brain is asleep. This is what makes a long
        // stride safe: the creature follows the path it already has, at full resolution, and
        // only re-decides occasionally. Cancelling the whole method instead leaves it
        // coasting on stale movement inputs -- which at one tick in sixteen is most of a
        // second of walking blind, enough to sail past a waypoint or off a ledge.
        //
        // What is actually skipped is the expensive half: the sensing cache and both goal
        // selectors, which is where every raycast, every target search and every path
        // request lives.
        self.getNavigation().tick();
        self.getMoveControl().tick();
        self.getLookControl().tick();
        self.getJumpControl().tick();
        ci.cancel();
    }
}
