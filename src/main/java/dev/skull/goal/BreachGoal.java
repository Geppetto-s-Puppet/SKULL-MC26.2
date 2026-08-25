package dev.skull.goal;

import dev.skull.SkullConfig;
import dev.skull.siege.Breakables;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;

/**
 * Goes through what is in the way rather than looking for a way round it.
 *
 * <p>Vanilla has one goal of this kind and it does one thing: a zombie on Hard can break a
 * wooden door that is on its path. That leaves glass, iron doors, trapdoors and fence gates
 * as permanent answers to a horde, which makes a horde into weather -- something you close
 * the shutters on and wait out. This replaces that goal rather than sitting beside it, so
 * there is one thing deciding what gets broken and no two goals hammering the same door.
 *
 * <p>What it does not do is change the pathfinder, and that is deliberate. Teaching the
 * search to route through glass would mean teaching it what glass costs, and getting that
 * wrong takes away routes that used to work -- the one thing this mod is not allowed to do.
 * So the search is left exactly as it is: it walks the zombie to whatever it considers the
 * nearest reachable point to its victim, which for a player behind a window is the window.
 * The breaking then happens because the creature is standing in front of it, which is also
 * how it reads: it came for you, and the wall is simply in the way.
 *
 * <p>Nothing drops. A besieged base should not end the night carpeted in the glass its own
 * windows were made of, and item entities are exactly the sort of thing that quietly turns
 * a busy server into a slow one.
 */
public class BreachGoal extends Goal {

    private final Zombie mob;

    /** What is being worked on, how long it has taken, and how long it needs. */
    private BlockPos aim;
    private int spent;
    private int needed;

    /** Ticks until the next look around, so a horde is not probing the world every tick. */
    private int scanCooldown;

    /** The crack overlay is addressed by breaker id, and the mob is its own breaker. */
    private int shownStage = -1;

    /** Which swing has been played, so a stride bigger than one does not skip them all. */
    private int lastSwing = -1;

    public BreachGoal(Zombie mob) {
        this.mob = mob;
        // No flags. The mob goes on trying to walk at its victim while it works, which is
        // what keeps it pressed against the block and what makes it step through the moment
        // the block goes.
        setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        // Asked before anything else and before the scan timer, so that on the three nights
        // in four when nothing may be broken a horde is not still probing the world for
        // something to break every ten ticks each.
        if (!Breakables.breaching(this.mob, this.mob.level())) {
            return false;
        }
        if (!(this.mob.level() instanceof ServerLevel)) {
            return false;
        }
        LivingEntity quarry = this.mob.getTarget();
        if (quarry == null || !quarry.isAlive()) {
            return false;
        }
        if (this.scanCooldown-- > 0) {
            return false;
        }
        this.scanCooldown = Math.max(1, SkullConfig.breachScanInterval);
        this.aim = obstruction(quarry);
        return this.aim != null;
    }

    @Override
    public boolean canContinueToUse() {
        // The moon setting mid-break stops it: breakableBy below asks the same question, so
        // the block it was most of the way through simply stops being breakable.
        if (this.aim == null) {
            return false;
        }
        LivingEntity quarry = this.mob.getTarget();
        if (quarry == null || !quarry.isAlive()) {
            return false;
        }
        // Somebody else may have taken it out, or it may have been opened, or the creature
        // may have been pushed away from it.
        if (this.mob.distanceToSqr(Vec3.atCenterOf(this.aim)) > reachSquared()) {
            return false;
        }
        BlockState state = this.mob.level().getBlockState(this.aim);
        return Breakables.breakableBy(this.mob, this.mob.level(), this.aim, state);
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        this.spent = 0;
        this.lastSwing = -1;
        this.needed = Math.max(1, Breakables.effortFor(this.mob.level(), this.aim,
                this.mob.level().getBlockState(this.aim)));
    }

    @Override
    public void stop() {
        clearProgress();
        this.aim = null;
        this.spent = 0;
        this.lastSwing = -1;
    }

    @Override
    public void tick() {
        if (this.aim == null || !(this.mob.level() instanceof ServerLevel level)) {
            return;
        }
        this.mob.getLookControl().setLookAt(Vec3.atCenterOf(this.aim));
        // Advanced by the creature's stride, not by one. A distant mob has its brain ticked
        // one time in four, and counting ticks rather than time would quietly make a door
        // take four times as long to break for no reason the player could ever see -- while
        // they are barricaded inside listening to it.
        this.spent += dev.skull.spawn.Drowse.strideFor(this.mob);

        if (this.spent / SkullConfig.breachSwingInterval != this.lastSwing) {
            this.lastSwing = this.spent / SkullConfig.breachSwingInterval;
            this.mob.swing(InteractionHand.MAIN_HAND);
            BlockState state = level.getBlockState(this.aim);
            level.playSound(null, this.aim, state.getSoundType().getHitSound(),
                    SoundSource.HOSTILE, 0.6F, 0.7F + this.mob.getRandom().nextFloat() * 0.3F);
        }

        int stage = Math.min(9, this.spent * 10 / this.needed);
        if (stage != this.shownStage) {
            this.shownStage = stage;
            level.destroyBlockProgress(this.mob.getId(), this.aim, stage);
        }

        if (this.spent < this.needed) {
            return;
        }
        clearProgress();
        // No drops, and the mob is passed as the breaker so the game credits it properly.
        level.destroyBlock(this.aim, false, this.mob);
        this.aim = null;
        // Straight on to whatever is behind it, if anything: a double door, or the second
        // pane of a window, should not need the whole search to notice and come back round.
        this.scanCooldown = 0;
    }

    private void clearProgress() {
        if (this.shownStage >= 0 && this.aim != null
                && this.mob.level() instanceof ServerLevel level) {
            level.destroyBlockProgress(this.mob.getId(), this.aim, -1);
        }
        this.shownStage = -1;
    }

    /**
     * The first thing worth breaking between this creature and its victim.
     *
     * <p>Sampled along the bearing to the victim rather than by asking the path, because the
     * path has usually already given up by the time this matters -- it ends at the wall,
     * which is the last place the search could reach. Feet and head height both, because a
     * window is at head height and a trapdoor is underfoot.
     */
    private BlockPos obstruction(LivingEntity quarry) {
        Vec3 bearing = quarry.position().subtract(this.mob.position());
        bearing = new Vec3(bearing.x, 0.0D, bearing.z);
        if (bearing.lengthSqr() < 1.0E-4D) {
            return null;
        }
        bearing = bearing.normalize();

        double from = this.mob.getBbWidth() * 0.5D;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int step = 0; step < SkullConfig.breachReach; step++) {
            Vec3 ahead = this.mob.position().add(bearing.scale(from + 0.5D + step));
            for (int dy = 0; dy <= 1; dy++) {
                cursor.set(Mth.floor(ahead.x), Mth.floor(this.mob.getY()) + dy,
                        Mth.floor(ahead.z));
                BlockState state = this.mob.level().getBlockState(cursor);
                if (Breakables.breakableBy(this.mob, this.mob.level(), cursor, state)) {
                    return cursor.immutable();
                }
            }
        }
        return null;
    }

    private double reachSquared() {
        double reach = SkullConfig.breachReach + this.mob.getBbWidth() + 1.5D;
        return reach * reach;
    }

    /** @return what this creature is breaking, for the debug command. */
    public String describe() {
        if (this.aim == null) {
            return "nothing";
        }
        return this.mob.level().getBlockState(this.aim).getBlock().getName().getString()
                + " at " + this.aim.toShortString()
                + " (" + this.spent + "/" + this.needed + ")";
    }
}
