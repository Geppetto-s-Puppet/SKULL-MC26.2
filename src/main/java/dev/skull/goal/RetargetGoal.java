package dev.skull.goal;

import dev.skull.SkullConfig;
import dev.skull.hunt.Quarry;
import dev.skull.spawn.SkullMob;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.player.Player;

import java.util.EnumSet;
import java.util.List;

/**
 * Decides who a creature is after, in a fixed order of preference: a player, failing that a
 * villager, failing that anything else alive and friendly.
 *
 * <p>The order is absolute rather than a matter of distance. A zombie with a player
 * anywhere in its follow range ignores the villager standing next to it, which is the point
 * -- the horde is hunting people, and livestock is what it settles for when there is nobody
 * to hunt. Distance only decides between candidates of the same rank, and then only with a
 * margin, because two victims at similar range otherwise make the mob dither between them
 * and commit to neither.
 *
 * <p>Vanilla target goals hold on to a target for as long as it stays valid, which with the
 * follow ranges in this mod means the first thing seen is the only thing ever chased. This
 * re-checks on a timer instead.
 *
 * <p>Carries no goal flags, so it runs alongside whatever the mob is doing rather than
 * competing for control of movement.
 */
public class RetargetGoal extends Goal {

    /** Ranks, best first. Anything not listed is not prey. */
    private static final int RANK_PLAYER = 0;
    private static final int RANK_VILLAGER = 1;
    private static final int RANK_FRIENDLY = 2;
    private static final int RANK_NONE = Integer.MAX_VALUE;

    private final Mob mob;
    private final double range;
    private final Quarry quarry = new Quarry();
    private int countdown;

    public RetargetGoal(Mob mob, double range) {
        this.mob = mob;
        this.range = range;
        setFlags(EnumSet.noneOf(Flag.class));
    }

    /** Where this creature last had somebody, for whatever wants to go and look there. */
    public Quarry quarry() {
        return this.quarry;
    }

    @Override
    public boolean canUse() {
        return SkullConfig.enabled;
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
        // Before anything can drop the target, so the memory is always the last position
        // this creature genuinely had somebody at.
        this.quarry.observe(this.mob);
        dropStaleTarget();

        if (--this.countdown > 0) {
            return;
        }
        this.countdown = SkullConfig.retargetInterval;

        LivingEntity offered = findBest();
        if (offered == null) {
            return;
        }

        LivingEntity current = this.mob.getTarget();
        if (current == null || !current.isAlive() || rankOf(current) == RANK_NONE) {
            this.mob.setTarget(offered);
            return;
        }
        if (current == offered) {
            return;
        }
        int held = rankOf(current);
        int candidate = rankOf(offered);
        if (candidate != held) {
            // Rank wins outright: a player always displaces a cow, and never the reverse.
            if (candidate < held) {
                this.mob.setTarget(offered);
            }
            return;
        }
        if (this.mob.distanceToSqr(offered)
                < this.mob.distanceToSqr(current) * SkullConfig.retargetSwitchMargin) {
            this.mob.setTarget(offered);
        }
    }

    /**
     * Lets go of a victim that is dead, gone, out of reach, or no longer prey.
     *
     * <p>Vanilla does this inside the target goals, and those have been replaced -- so
     * without it nothing ever clears a target and a creature chases the same person across
     * the world until one of them dies. Dropping it is also what hands the trail over to
     * {@link LastSeenGoal}, which is the whole point: a lost quarry should turn into a
     * search of the place they were last, not into standing still.
     */
    private void dropStaleTarget() {
        LivingEntity current = this.mob.getTarget();
        if (current == null) {
            return;
        }
        double reach = this.range * SkullConfig.targetDropRangeSlack;
        if (!current.isAlive() || current.isRemoved()
                || current.level() != this.mob.level()
                || rankOf(current) == RANK_NONE
                || this.mob.distanceToSqr(current) > reach * reach) {
            this.mob.setTarget(null);
        }
    }

    /**
     * A player is found with the cheap nearest-player query at the full follow range;
     * everything else needs a box sweep, so it is only looked for when there is no player
     * and only close by. A hundred-block box swept every retarget would cost more than the
     * whole rest of the mod.
     */
    private LivingEntity findBest() {
        Player player = this.mob.level().getNearestPlayer(this.mob, this.range);
        if (player != null && isPrey(player)) {
            return player;
        }
        if (!SkullConfig.targetVillagers && !SkullConfig.targetFriendlyMobs) {
            return null;
        }

        double reach = Math.min(this.range, SkullConfig.secondaryTargetRange);
        List<LivingEntity> found = this.mob.level().getEntitiesOfClass(LivingEntity.class,
                this.mob.getBoundingBox().inflate(reach), this::isCandidate);

        LivingEntity best = null;
        int bestRank = RANK_NONE;
        double bestDistance = reach * reach;
        for (LivingEntity candidate : found) {
            int rank = rankOf(candidate);
            double distance = this.mob.distanceToSqr(candidate);
            if (distance > reach * reach) {
                continue;
            }
            // One sweep, ranked as it goes. Two sweeps read better and cost twice as much,
            // and this box is sixty blocks across.
            if (rank < bestRank || (rank == bestRank && distance < bestDistance)) {
                bestRank = rank;
                bestDistance = distance;
                best = candidate;
            }
        }
        return best;
    }

    private boolean isCandidate(LivingEntity candidate) {
        int rank = rankOf(candidate);
        if (rank == RANK_VILLAGER && !SkullConfig.targetVillagers) {
            return false;
        }
        if (rank == RANK_FRIENDLY && !SkullConfig.targetFriendlyMobs) {
            return false;
        }
        return rank != RANK_NONE && rank != RANK_PLAYER && isPrey(candidate);
    }

    private boolean isPrey(LivingEntity candidate) {
        return candidate.isAlive() && candidate != this.mob && this.mob.canAttack(candidate);
    }

    /** @return the preference rank of a candidate, or RANK_NONE if it is not prey at all. */
    private static int rankOf(LivingEntity candidate) {
        if (candidate instanceof Player player) {
            return player.isSpectator() || player.isCreative() ? RANK_NONE : RANK_PLAYER;
        }
        if (candidate instanceof AbstractVillager) {
            return RANK_VILLAGER;
        }
        // Never a squid. A Dragger wears one, and a horde that mobs its own tackle is both
        // absurd to watch and a way for a Dragger to be killed by its own side.
        if (candidate instanceof net.minecraft.world.entity.animal.squid.Squid) {
            return RANK_NONE;
        }
        // Friendly means everything that is not hostile and not one of ours. Iron golems
        // count: they are on the village's side, which makes them part of the problem.
        if (candidate instanceof Mob && !(candidate instanceof Enemy)
                && !SkullMob.isOurs(candidate)) {
            return RANK_FRIENDLY;
        }
        return RANK_NONE;
    }
}
