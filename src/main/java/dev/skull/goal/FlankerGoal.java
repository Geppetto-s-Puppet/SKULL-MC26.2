package dev.skull.goal;

import dev.skull.SkullConfig;
import dev.skull.hunt.HuntBlackboard;
import dev.skull.hunt.PostScout;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;

/**
 * The Flanker's head.
 *
 * <p>It runs instead of the ordinary chase whenever the player is far enough away to be
 * worth outmanoeuvring, and hands control back the moment closing in is the better move.
 * The states are the five things it can be doing: getting somewhere, waiting there,
 * following at a distance out of sight, showing itself on purpose to herd the player, and
 * finally just attacking.
 *
 * <p>There is a deliberate safety valve. A Flanker that waits forever is not frightening,
 * it is absent -- the player never learns it was ever there. So patience runs out, and
 * when it does the Flanker stops being clever and comes at them.
 */
public class FlankerGoal extends Goal {

    private enum Stance {
        /** Travelling to a chosen post. */
        APPROACH,
        /** Sitting still at the post, not pathing, waiting to be walked into. */
        LIE_IN_WAIT,
        /** Keeping station near the player while staying out of the view cone. */
        SHADOW,
        /** Deliberately visible, to push the player somewhere worse. */
        PRESS
    }

    private final Zombie mob;

    private Stance stance = Stance.APPROACH;
    private BlockPos post;
    private boolean postIsChoke;
    private int stanceTicks;
    private int patience;
    private int repostCooldown;

    public FlankerGoal(Zombie mob) {
        this.mob = mob;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!SkullConfig.enabled || !SkullConfig.flankerBrain) {
            return false;
        }
        LivingEntity target = this.mob.getTarget();
        if (!(target instanceof ServerPlayer player) || !player.isAlive()) {
            return false;
        }
        // Close enough that scheming is just a way of not attacking.
        return this.mob.distanceToSqr(player) > square(SkullConfig.flankerCommitRadius);
    }

    @Override
    public boolean canContinueToUse() {
        return canUse() && this.patience < SkullConfig.flankerPatienceTicks;
    }

    @Override
    public boolean isInterruptable() {
        return true;
    }

    @Override
    public void start() {
        this.stance = Stance.APPROACH;
        this.stanceTicks = 0;
        this.patience = 0;
        this.repostCooldown = 0;
        this.post = null;
    }

    @Override
    public void stop() {
        HuntBlackboard board = board();
        if (board != null) {
            board.release(this.mob.getUUID());
        }
        this.post = null;
        this.mob.getNavigation().stop();
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        LivingEntity target = this.mob.getTarget();
        if (!(target instanceof ServerPlayer player)) {
            return;
        }
        HuntBlackboard board = HuntBlackboard.of(player);
        // The board only surveys, and only tracks the pressure bearing, while something is
        // actually scheming about this player. Saying so is how it knows.
        board.noticeFlanker();
        this.stanceTicks++;
        this.patience++;
        if (this.repostCooldown > 0) {
            this.repostCooldown--;
        }

        this.mob.getLookControl().setLookAt(player, 30.0F, 30.0F);

        if (this.post == null || (this.repostCooldown == 0 && this.stance == Stance.APPROACH)) {
            choosePost(player, board);
        }

        switch (this.stance) {
            case APPROACH -> tickApproach(player, board);
            case LIE_IN_WAIT -> tickWait(player, board);
            case SHADOW -> tickShadow(player, board);
            case PRESS -> tickPress(player);
        }
    }

    /**
     * Takes a post off the victim's shared shortlist.
     *
     * <p>This used to survey the terrain itself, which meant six hundred columns of block
     * reads and a few hundred raycasts, per Flanker, every time one wanted a new spot -- and
     * every Flanker hunting the same player was computing the identical numbers. The survey
     * now happens once per victim on the blackboard; what is left here is the part that
     * genuinely differs between Flankers, which is how far away it is and whether somebody
     * else called it first.
     */
    private void choosePost(ServerPlayer player, HuntBlackboard board) {
        if (!(this.mob.level() instanceof ServerLevel level)) {
            return;
        }
        PostScout.Post chosen = PostScout.pick(board.posts(), this.mob, board);
        this.repostCooldown = SkullConfig.flankerRepostTicks;
        if (chosen == null) {
            // Nothing on the board yet -- either it has never been surveyed or the last one
            // found nothing. Ask for a fresh survey and shadow until it arrives.
            board.invalidatePosts();
            this.post = null;
            return;
        }
        board.release(this.mob.getUUID());
        board.claim(HuntBlackboard.cellOf(Vec3.atCenterOf(chosen.pos())), this.mob.getUUID());
        this.post = chosen.pos();
        this.postIsChoke = chosen.choke();
    }

    private void tickApproach(ServerPlayer player, HuntBlackboard board) {
        if (this.post == null) {
            setStance(Stance.SHADOW);
            return;
        }
        if (this.mob.blockPosition().closerThan(this.post, SkullConfig.flankerPostArriveRange)) {
            setStance(Stance.LIE_IN_WAIT);
            return;
        }
        this.mob.getNavigation().moveTo(this.post.getX() + 0.5D, this.post.getY(),
                this.post.getZ() + 0.5D, 1.0D);
    }

    /**
     * Standing perfectly still is the whole point: no path, no shuffling, nothing to catch
     * the eye. A blocked corridor is worth holding much longer than an open ambush.
     */
    private void tickWait(ServerPlayer player, HuntBlackboard board) {
        this.mob.getNavigation().stop();

        int limit = this.postIsChoke
                ? SkullConfig.flankerBlockTicks
                : SkullConfig.flankerAmbushTicks;
        if (this.stanceTicks > limit) {
            setStance(Stance.PRESS);
            return;
        }
        // Walked into: stop pretending and let the attack goal take it.
        if (this.mob.distanceToSqr(player) <= square(SkullConfig.flankerCommitRadius)) {
            this.patience = SkullConfig.flankerPatienceTicks;
        }
        // The player wandered off somewhere this post no longer covers.
        if (this.post != null && player.distanceToSqr(Vec3.atCenterOf(this.post))
                > square(SkullConfig.postSearchRadius * 1.5)) {
            setStance(Stance.APPROACH);
            this.repostCooldown = 0;
        }
    }

    /** Keep pace, stay behind them. If it ends up in the open, look for a new post. */
    private void tickShadow(ServerPlayer player, HuntBlackboard board) {
        if (!(this.mob.level() instanceof ServerLevel level)) {
            return;
        }
        boolean seen = PostScout.visible(level, board.eyePosition(), board.look(),
                this.mob.getEyePosition(), player);
        if (seen && this.stanceTicks > SkullConfig.flankerShadowGrace) {
            setStance(Stance.APPROACH);
            this.repostCooldown = 0;
            return;
        }
        Vec3 behind = player.position().subtract(board.look().scale(SkullConfig.flankerShadowRange));
        this.mob.getNavigation().moveTo(behind.x, behind.y, behind.z, 1.0D);
    }

    /** Walk at them in the open, from the side nothing else is coming from. */
    private void tickPress(ServerPlayer player) {
        this.mob.getNavigation().moveTo(player, 1.0D);
        if (this.stanceTicks > SkullConfig.flankerPressTicks) {
            this.patience = SkullConfig.flankerPatienceTicks;
        }
    }

    private void setStance(Stance next) {
        this.stance = next;
        this.stanceTicks = 0;
    }

    private HuntBlackboard board() {
        return this.mob.getTarget() instanceof ServerPlayer player ? HuntBlackboard.of(player) : null;
    }

    /** @return a one-word description of what this Flanker is up to, for the debug command. */
    public String describe() {
        return this.stance + (this.post == null ? "" : " @" + this.post.toShortString())
                + (this.postIsChoke ? " (choke)" : "");
    }

    private static double square(double value) {
        return value * value;
    }
}
