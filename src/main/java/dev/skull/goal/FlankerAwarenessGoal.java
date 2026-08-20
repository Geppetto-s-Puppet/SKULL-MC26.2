package dev.skull.goal;

import dev.skull.SkullConfig;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;

import java.util.EnumSet;

/**
 * A Flanker always knows where somebody is.
 *
 * <p>Ordinary target acquisition needs the quarry to come within the follow range and be
 * visible, which is the opposite of how this breed is supposed to work: it is meant to be
 * somewhere the player has not got to yet. So it simply keeps a fix on the nearest player
 * from the moment it exists, and the rest of the brain decides what to do about it.
 *
 * <p>Holds no goal flags, so it runs alongside whatever else the zombie is doing rather
 * than competing with it for control of movement.
 */
public class FlankerAwarenessGoal extends Goal {

    private final Zombie mob;

    public FlankerAwarenessGoal(Zombie mob) {
        this.mob = mob;
        setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        return SkullConfig.enabled && SkullConfig.flankerBrain;
    }

    @Override
    public boolean canContinueToUse() {
        return true;
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        LivingEntity current = this.mob.getTarget();
        if (current instanceof Player held && held.isAlive() && !held.isSpectator()) {
            return;
        }
        Player nearest = this.mob.level().getNearestPlayer(this.mob, -1.0D);
        if (nearest != null && nearest.isAlive() && !nearest.isSpectator()) {
            this.mob.setTarget(nearest);
        }
    }
}
