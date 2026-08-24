package dev.skull.mixin;

import dev.skull.gpu.FlowRouting;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.pathfinder.Path;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

/**
 * Where GPU mode actually attaches to the game.
 *
 * <p>Every public {@code createPath} overload -- from a position, from a set, from an entity
 * -- funnels into this one protected method before it builds a region and runs A*. Taking it
 * at the head means the swap covers every mob and every caller in the mod without any of
 * them knowing about it, and covers them all identically, which is what makes the two modes
 * comparable at all. A single injection is also the whole of the risk surface: if
 * {@link FlowRouting} declines, or the field has nothing to say, the method carries on into
 * vanilla's search exactly as before.
 *
 * <p>That fall-through is deliberate and permanent. The CPU search is not a legacy path
 * being kept for politeness -- it is the reference implementation, it is what runs when the
 * mob is close, off the field, or of a breed with its own graph, and it is what the whole
 * mod reverts to the moment {@code /skull gpu false} is typed.
 */
@Mixin(PathNavigation.class)
public abstract class GpuNavigationMixin {

    @Shadow @Final protected Mob mob;

    @Inject(method = "createPath(Ljava/util/Set;IZIF)Lnet/minecraft/world/level/pathfinder/Path;",
            at = @At("HEAD"), cancellable = true)
    private void skull$flowFieldInstead(Set<BlockPos> goals, int regionOffset, boolean offsetUpward,
                                        int accuracy, float followRange,
                                        CallbackInfoReturnable<Path> cir) {
        Path path = FlowRouting.route(this.mob, goals, accuracy);
        if (path != null) {
            cir.setReturnValue(path);
        }
    }
}
