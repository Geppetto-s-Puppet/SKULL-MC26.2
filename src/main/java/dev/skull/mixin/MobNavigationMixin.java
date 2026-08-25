package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.nav.SkullClimberNavigation;
import dev.skull.nav.SkullFlankerNavigation;
import dev.skull.nav.SkullGroundNavigation;
import dev.skull.variant.FallNerve;
import dev.skull.variant.SkullVariant;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Zombie does not override {@code createNavigation}, so the swap has to happen on Mob and
 * be filtered down to zombies here.
 *
 * <p>This runs from the constructor, well before finalizeSpawn, which is exactly why the
 * breed is derived from the UUID instead of rolled: it has to be knowable this early.
 */
@Mixin(Mob.class)
public abstract class MobNavigationMixin {

    @Inject(method = "createNavigation", at = @At("RETURN"), cancellable = true)
    private void skull$useSkullNavigation(Level level, CallbackInfoReturnable<PathNavigation> cir) {
        if (!SkullConfig.enabled) {
            return;
        }
        if (!((Object) this instanceof Zombie zombie)
                || zombie instanceof net.minecraft.world.entity.monster.zombie.Drowned) {
            return;
        }
        SkullVariant variant = SkullVariant.of(zombie);
        if (variant.drags()) {
            // A Dragger walks like any other zombie. The whole creature is the line, and
            // giving the body tricks as well would only make it harder to get away from
            // something that is already dragging you back.
            return;
        }
        PathNavigation navigation = switch (variant) {
            case CLIMBER, STALKER -> new SkullClimberNavigation(zombie, level);
            case FLANKER -> new SkullFlankerNavigation(zombie, level);
            default -> new SkullGroundNavigation(zombie, level);
        };
        cir.setReturnValue(navigation);
    }

    /**
     * The walk evaluator asks the mob how far it can drop before it will hand out a
     * descending edge, and vanilla answers with about three blocks plus whatever health is
     * spare -- which for a Runner on three hearts is barely four. A Runner pays a fifth of
     * the usual fall damage and a Climber pays none, so telling the truth here is what
     * turns "there is no way down from this ledge" into a route, and it is most of what
     * separates a zombie that can do a drop course from one that stands at the top of it.
     */
    @Inject(method = "getMaxFallDistance", at = @At("HEAD"), cancellable = true)
    private void skull$fallReach(CallbackInfoReturnable<Integer> cir) {
        if (!SkullConfig.enabled) {
            return;
        }
        if (!((Object) this instanceof Zombie zombie)
                || zombie instanceof net.minecraft.world.entity.monster.zombie.Drowned) {
            return;
        }
        if (SkullVariant.of(zombie).climbs() && !SkullConfig.climberFallImmunity) {
            return;
        }
        cir.setReturnValue(FallNerve.maxDrop(zombie));
    }
}
