package dev.skull.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.skull.debug.BenchProbe;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;

import java.util.function.BooleanSupplier;

@Mixin(value = MinecraftServer.class, priority = 2000)
public abstract class BenchTickMixin {
    @WrapMethod(method = "tickServer(Ljava/util/function/BooleanSupplier;)V")
    private void bench$tick(BooleanSupplier haveTime, Operation<Void> original) {
        long began = System.nanoTime();
        original.call(haveTime);
        BenchProbe.afterTick((MinecraftServer) (Object) this, System.nanoTime() - began);
    }
}
