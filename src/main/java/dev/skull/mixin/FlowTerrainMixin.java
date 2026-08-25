package dev.skull.mixin;

import dev.skull.gpu.SwarmFields;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Tells the flow field when the world underneath it changes.
 *
 * <p>Without this the field would have to re-read its whole box on a timer to stay honest,
 * which is four hundred thousand block lookups on the server thread for a world that
 * usually has not changed at all. With it, the common case costs nothing and the rare case
 * costs one chunk section -- a player walling themselves in re-reads the section they built
 * in, and the rest of the box stays exactly as it was.
 *
 * <p>This runs on every block placement in the world, including the busy ones nobody thinks
 * about: falling sand, fire spreading, water levelling out. So the work it does when there
 * is no field nearby has to be nothing, and it is -- an empty map check, then a few integer
 * comparisons against at most a handful of boxes.
 */
@Mixin(Level.class)
public abstract class FlowTerrainMixin {

    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("RETURN"))
    private void skull$terrainChanged(BlockPos pos, BlockState state, int flags, int recursion,
                                      CallbackInfoReturnable<Boolean> cir) {
        // Only a change that actually happened, and only on the server: the client copy of a
        // level has no fields and the return value tells us the placement was not refused.
        if (!cir.getReturnValueZ() || !((Object) this instanceof ServerLevel level)) {
            return;
        }
        SwarmFields.blockChanged(level, pos);
    }
}
