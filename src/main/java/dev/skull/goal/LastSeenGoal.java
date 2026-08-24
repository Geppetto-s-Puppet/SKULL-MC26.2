package dev.skull.goal;

import dev.skull.SkullConfig;
import dev.skull.hunt.Quarry;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;

/**
 * Goes to where the victim was last. A Climber trait, and only a Climber trait.
 *
 * <p>Each breed loses people differently and should answer differently. A Runner that has
 * lost you has lost you, and that is the end of it. A Flanker never needs this at all --
 * keeping track of where you have been is the entire creature. The Climber is the one with
 * the problem: its method ends by putting it somewhere the chase cannot continue from, a
 * roof or a ceiling or the far side of a shaft, so it drops its quarry far more often than
 * anything else in the mod, and until now that meant it simply stopped being a threat and
 * milled about several floors from anything happening.
 *
 * <p>So it follows the trail instead. Not clever, and not meant to be: walk to the last
 * known position, and once there, forget. If the victim is still anywhere about,
 * {@link RetargetGoal} picks them up again on the way and this quietly ends; if not, the
 * Climber has at least come back down to where the hunt was.
 *
 * <p>Sits below the attack goal in priority, so a real target always wins.
 */
public class LastSeenGoal extends Goal {

    private final Mob mob;
    private final Quarry quarry;

    private Vec3 destination;
    private int repathCooldown;
    private int patience;

    public LastSeenGoal(Mob mob, Quarry quarry) {
        this.mob = mob;
        this.quarry = quarry;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!SkullConfig.enabled || !SkullConfig.quarrySearch) {
            return false;
        }
        if (this.mob.getTarget() != null) {
            return false;
        }
        Vec3 seen = this.quarry.lastSeen();
        return seen != null && !hasArrivedAt(seen);
    }

    @Override
    public boolean canContinueToUse() {
        return SkullConfig.enabled && SkullConfig.quarrySearch
                && this.mob.getTarget() == null
                && this.destination != null
                && this.patience > 0
                && !hasArrivedAt(this.destination);
    }

    @Override
    public void start() {
        this.destination = this.quarry.lastSeen();
        this.patience = SkullConfig.quarryPatienceTicks;
        this.repathCooldown = 0;
    }

    @Override
    public void tick() {
        this.patience--;
        if (this.repathCooldown-- > 0 || this.destination == null) {
            return;
        }
        this.repathCooldown = SkullConfig.quarryRepathTicks;
        this.mob.getLookControl().setLookAt(this.destination.x, this.destination.y + 1.0D,
                this.destination.z);
        boolean moving = this.mob.getNavigation().moveTo(this.destination.x,
                this.destination.y, this.destination.z, SkullConfig.quarrySearchSpeed);
        if (!moving) {
            // Nowhere to walk from here. Holding a destination it cannot path to is how a
            // creature spends the rest of the night facing a wall.
            this.patience = 0;
        }
    }

    @Override
    public void stop() {
        // Whether it got there or gave up, the trail is spent: keeping it would send the
        // creature back to the same empty spot every time it lost anything else.
        this.quarry.forget();
        this.destination = null;
        this.mob.getNavigation().stop();
    }

    private boolean hasArrivedAt(Vec3 where) {
        double arrive = SkullConfig.quarryArriveRange;
        return this.mob.distanceToSqr(where) <= arrive * arrive;
    }
}
