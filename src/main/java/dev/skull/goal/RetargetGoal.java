package dev.skull.goal;

import dev.skull.SkullConfig;
import dev.skull.hunt.Census;
import dev.skull.hunt.Quarry;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;

import java.util.EnumSet;

/**
 * Decides who a creature is after, in a fixed order of preference: a player, failing that a
 * villager, failing that anything else alive and friendly.
 *
 * <p>The order is a price rather than an absolute. It used to be absolute, and that was
 * wrong in a way that took the villagers, the golems and the animals out of the mod
 * entirely: a creature's follow range is between thirty-two and a hundred and twenty blocks
 * depending on the breed, it is measured through walls, and a player anywhere inside it
 * outranked a villager standing on the creature's toes. With one player logged in that is
 * every zombie in the world, so nothing ever attacked anything else while anybody was
 * online.
 *
 * <p>So a player is still preferred, and inside {@link SkullConfig#playerOutranksWithin} is
 * preferred absolutely -- but past that the preference is worth a fixed multiple of
 * distance, and a victim that is near enough wins. Three times nearer for a villager, four
 * for a golem, five for livestock. The horde is still hunting people; it has simply stopped
 * walking past a village to do it.
 *
 * <p>Distance then decides between candidates that score alike, and only with a margin,
 * because two victims at similar range otherwise make the mob dither between them and commit
 * to neither.
 *
 * <p>Vanilla target goals hold on to a target for as long as it stays valid, which with the
 * follow ranges in this mod means the first thing seen is the only thing ever chased. This
 * re-checks on a timer instead.
 *
 * <p>Carries no goal flags, so it runs alongside whatever the mob is doing rather than
 * competing for control of movement.
 */
public class RetargetGoal extends Goal {

    /** Ranks, best first; the order itself lives on {@link Census} so the sweep agrees. */
    private static final int RANK_PLAYER = Census.RANK_PLAYER;
    private static final int RANK_NONE = Census.RANK_NONE;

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
        // Upwards is free and immediate: a player displaces a cow the moment one is offered,
        // and a villager displaces a chicken, with no margin to clear. Nothing should ever
        // have to be talked into taking a better victim.
        if (rankOf(offered) < rankOf(current)) {
            this.mob.setTarget(offered);
            return;
        }
        // Downwards has to be earned, on the same weighted distance the offer was chosen
        // with, and by the margin -- otherwise a creature stands between two victims that
        // score alike and swaps between them for ever.
        if (score(offered) < score(current) * SkullConfig.retargetSwitchMargin) {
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
     * A player is found with the level's own nearest-player query, which walks a handful of
     * entries and is always current. Everything else comes out of the shared {@link Census},
     * and the two are then weighed against each other by {@link #score}.
     *
     * <p>This used to be a box sweep, sixty blocks across, run by every mob that had no
     * player in range. In a horde that box is full of the horde, so each mob paid for
     * looking at all the others, every time -- the cost of finding one cow rose with the
     * number of zombies looking for it. The census pays that once for the whole level.
     */
    private LivingEntity findBest() {
        Player player = this.mob.level().getNearestPlayer(this.mob, this.range);
        if (player != null && !isPrey(player)) {
            player = null;
        }
        // Settled without looking at anything else, and deliberately: this is the case that
        // happens a thousand times a night in a siege, and it must not cost a lookup.
        if (player != null && this.mob.distanceToSqr(player)
                <= SkullConfig.playerOutranksWithin * SkullConfig.playerOutranksWithin) {
            return player;
        }
        if (!SkullConfig.targetVillagers && !SkullConfig.targetFriendlyMobs) {
            return player;
        }
        if (!(this.mob.level() instanceof ServerLevel level)) {
            return player;
        }

        double reach = Math.min(this.range, SkullConfig.secondaryTargetRange);
        Choice choice = new Choice();
        Census.of(level).forEachPreyNear(this.mob.getX(), this.mob.getY(), this.mob.getZ(),
                reach, candidate -> {
                    if (!isPrey(candidate)) {
                        return;
                    }
                    int rank = rankOf(candidate);
                    if (rank == RANK_NONE || rank == RANK_PLAYER) {
                        return;
                    }
                    double score = score(candidate, rank);
                    if (score < choice.score) {
                        choice.score = score;
                        choice.best = candidate;
                    }
                });
        if (choice.best == null) {
            return player;
        }
        if (player == null) {
            return choice.best;
        }
        // The one comparison the whole thing turns on: a distant player against a near
        // victim, both priced in the same units.
        return choice.score < score(player, RANK_PLAYER) ? choice.best : player;
    }

    /**
     * Distance to a victim, weighted by how reluctant this creature is to settle for that
     * kind of one. Squared throughout, which is why the weights are squared too -- taking a
     * square root here would be a per-candidate cost for a comparison that does not need it.
     */
    private double score(LivingEntity candidate) {
        return score(candidate, rankOf(candidate));
    }

    private double score(LivingEntity candidate, int rank) {
        double reluctance = Census.reluctanceOf(rank);
        return reluctance == Double.POSITIVE_INFINITY
                ? Double.POSITIVE_INFINITY
                : this.mob.distanceToSqr(candidate) * reluctance;
    }

    /** Ranked pick, carried through the census callback. */
    private static final class Choice {
        private LivingEntity best;
        private double score = Double.POSITIVE_INFINITY;
    }

    private boolean isPrey(LivingEntity candidate) {
        return candidate.isAlive() && candidate != this.mob && this.mob.canAttack(candidate);
    }

    private static int rankOf(LivingEntity candidate) {
        return Census.rankOf(candidate);
    }
}
