package dev.skull.mixin;

import dev.skull.siege.Breakables;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.RemoveBlockGoal;
import net.minecraft.world.entity.monster.zombie.Zombie;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The last block a zombie could still take off the full moon: the turtle egg.
 *
 * <p>"Nothing gets broken except on a full moon" has to mean nothing, and this is the one
 * way a zombie can remove a block that does not go through {@link dev.skull.goal.BreachGoal}
 * -- it is vanilla's own goal, installed by the Zombie constructor, and it stamps on eggs.
 * A player who has been told the horde cannot get through anything tonight and then watches
 * it dismantle something has been told a lie, however small the something is.
 *
 * <p>Held rather than removed, so that on the night the horde can break things it can break
 * this too, exactly as vanilla intends.
 */
@Mixin(RemoveBlockGoal.class)
public abstract class RemoveBlockGoalMixin {

    @Shadow @Final private Mob removerMob;

    @Inject(method = "canUse", at = @At("HEAD"), cancellable = true)
    private void skull$onlyUnderAFullMoon(CallbackInfoReturnable<Boolean> cir) {
        if (this.removerMob instanceof Zombie
                && !Breakables.breaching(this.removerMob, this.removerMob.level())) {
            cir.setReturnValue(false);
        }
    }
}
