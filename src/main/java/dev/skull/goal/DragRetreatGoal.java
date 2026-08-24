package dev.skull.goal;

import dev.skull.SkullConfig;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;

/**
 * Once the hook is in, the Dragger walks the other way.
 *
 * <p>Backing off is what turns the line from a tether into a winch. A Dragger that keeps
 * closing is only ever pulling its victim towards a single zombie; one that retreats is
 * pulling them off whatever they were standing on, away from whatever they were fighting
 * from, and into everything behind it. The horde does not have to do anything clever -- the
 * Dragger delivers.
 *
 * <p>It does not retreat for ever. Past a certain distance the line parts on its own, which
 * would end the drag it just started, so it gives ground only until it has enough and then
 * holds there.
 *
 * <p>Priority above the melee goal, because while a line is out this is what the body is
 * for; the melee goal takes the movement back the moment the line goes.
 */
public class DragRetreatGoal extends Goal {

    private final Zombie mob;
    private final DragGoal line;
    private int repathCooldown;

    public DragRetreatGoal(Zombie mob, DragGoal line) {
        this.mob = mob;
        this.line = line;
        setFlags(EnumSet.of(Flag.MOVE));
    }

    /** Ticks in a row the retreat has had nowhere to go. */
    private int baulked;

    @Override
    public boolean canUse() {
        return SkullConfig.enabled && SkullConfig.draggerEnabled
                && SkullConfig.dragRetreat && this.line.isDragging() && tooClose();
    }

    /**
     * Gives the movement back the moment the retreat is done or cannot be made.
     *
     * <p>This goal holds MOVE and outranks the melee goal, so anything it does badly it
     * does exclusively. Both of the ways it can fail were doing exactly that: standing at
     * the hold distance with the navigation deliberately stopped, and standing anywhere at
     * all when the random position search came back empty -- which on open ground with
     * nothing behind it is most of the time. Either way the Dragger froze on the spot with
     * a line out, which is not a winch, it is a statue.
     */
    @Override
    public boolean canContinueToUse() {
        return SkullConfig.enabled && SkullConfig.draggerEnabled
                && SkullConfig.dragRetreat && this.line.isDragging()
                && tooClose() && this.baulked <= SkullConfig.dragRetreatBaulkTicks;
    }

    private boolean tooClose() {
        LivingEntity prey = this.line.prey();
        if (prey == null) {
            return false;
        }
        // Past this the line is near enough to parting that backing off any further would
        // break the very drag it is making use of.
        double hold = SkullConfig.dragSnapDistance * SkullConfig.dragRetreatHoldShare;
        return this.mob.distanceToSqr(prey) < hold * hold;
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        this.repathCooldown = 0;
        this.baulked = 0;
    }

    @Override
    public void stop() {
        this.mob.getNavigation().stop();
    }

    @Override
    public void tick() {
        LivingEntity prey = this.line.prey();
        if (prey == null) {
            return;
        }
        this.mob.getLookControl().setLookAt(prey, 30.0F, 30.0F);
        if (this.repathCooldown-- > 0) {
            return;
        }
        this.repathCooldown = SkullConfig.dragRetreatRepathTicks;

        Vec3 away = DefaultRandomPos.getPosAway(this.mob, 12, 6, prey.position());
        if (away == null) {
            // The random search wants somewhere it can already path to, and out in the open
            // with the victim on one side it often finds nowhere at all. Straight back from
            // the prey is a worse answer than the one it was looking for and a far better
            // one than standing still.
            Vec3 back = this.mob.position().subtract(prey.position());
            if (back.lengthSqr() < 1.0E-4D) {
                this.baulked++;
                return;
            }
            away = this.mob.position().add(back.normalize().scale(8.0D));
        }
        boolean moving = this.mob.getNavigation().moveTo(
                away.x, away.y, away.z, SkullConfig.dragRetreatSpeed);
        this.baulked = moving ? 0 : this.baulked + SkullConfig.dragRetreatRepathTicks;
    }
}
