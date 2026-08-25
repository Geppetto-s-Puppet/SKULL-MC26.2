package dev.skull.goal;

import dev.skull.SkullConfig;
import dev.skull.dragger.Dragger;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.squid.Squid;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;

/**
 * The line.
 *
 * <p>A Dragger that can see its victim casts at them, and whatever the hook lands in gets
 * reeled in -- not once, but continuously, for as long as the line holds. Walking away
 * stops being something you decide; it becomes something you have to earn, either by
 * hurting the thing on the other end or by putting enough distance into the line to snap
 * it. The cast leads the target, so running in a straight line is the worst answer.
 *
 * <p>The hook is not an entity. A vanilla {@code FishingHook} deletes itself on the first
 * tick unless its owner is a player, and the client only draws the line for a player
 * holding a rod -- neither is fixable from a server-side mod with vanilla clients
 * connecting. So the hook is flown here and drawn in squid ink, which is at least the right
 * colour and unarguably the right animal.
 *
 * <p>Carries no goal flags: the Dragger keeps walking at its victim the whole time. The
 * line is something that happens to you while it closes, not instead of it closing.
 */
public class DragGoal extends Goal {

    private final Zombie mob;

    private int cooldown;

    /** The hook in flight: where it is, where it is going, and how long it has been going. */
    private Vec3 hookAt;
    private Vec3 hookVelocity;
    private int flightTicks;

    /** Whoever is on the end of the line. */
    private LivingEntity prey;

    /**
     * Who the hook in flight was aimed at, and the only thing it can catch.
     *
     * <p>The hook used to take whatever it touched, on the reasoning that a thrown hook is
     * a physical object. In a crowd that reasoning is worthless: a Dragger stands in a
     * pack, casts through it, and reels in the zombie half a block in front of it, which
     * costs the victim nothing and looks like the line is broken. Worse, several Draggers
     * spend the fight hauling each other about while the player walks away.
     *
     * <p>So the hook is aimed, not thrown. It flies the same arc, is stopped by the same
     * walls, and misses in all the same ways -- it simply passes through everything that is
     * not the thing it was cast at.
     */
    private LivingEntity castAt;

    /** Where the Dragger was last tick, for working out how much line it has taken in. */
    private Vec3 bodyWas;

    /**
     * The victim's real speed, measured here rather than read off the entity.
     *
     * <p>{@code getDeltaMovement} is the wrong source for a player and always has been: a
     * player moves by telling the server where they now are, and the server's copy of their
     * velocity stays at or near zero. Leading a shot by that number is leading it by
     * nothing, which is exactly what a hook landing several blocks behind a walking player
     * looks like. So the lead comes from watching them instead -- position now against
     * position last tick, smoothed, which is a real velocity for players and mobs alike.
     */
    private Vec3 preyDrift = Vec3.ZERO;
    private Vec3 markWas;
    private int markId = Integer.MIN_VALUE;

    /** Casts made, hooks landed and lines lost, for the debug command and the probe. */
    private int casts;
    private int hits;
    private int misses;

    /** Whether a line is out and holding. */
    public boolean isDragging() {
        return this.prey != null;
    }

    /** What this Dragger is doing with its line, in one line. */
    public String describe() {
        String state = this.prey != null ? "reeling " + this.prey.getName().getString()
                : this.hookAt != null ? "hook in flight (" + this.flightTicks + "t)"
                : this.cooldown > 0 ? "reloading (" + this.cooldown + "t)"
                : "ready";
        return state + "  casts=" + this.casts + " hits=" + this.hits
                + " misses=" + this.misses;
    }

    public LivingEntity prey() {
        return this.prey;
    }

    public DragGoal(Zombie mob) {
        this.mob = mob;
        setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        return SkullConfig.enabled && SkullConfig.draggerEnabled;
    }

    @Override
    public boolean canContinueToUse() {
        return canUse();
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void stop() {
        cutLine();
    }

    @Override
    public void tick() {
        if (!(this.mob.level() instanceof ServerLevel level)) {
            return;
        }
        trackDrift();
        if (this.prey != null) {
            reel(level);
            return;
        }
        if (this.hookAt != null) {
            flyHook(level);
            return;
        }
        if (this.cooldown > 0) {
            this.cooldown--;
            return;
        }
        cast(level);
    }

    // --- casting -------------------------------------------------------------------

    private void cast(ServerLevel level) {
        LivingEntity target = this.mob.getTarget();
        Squid tackle = Dragger.tackleOf(this.mob);
        if (target == null || !target.isAlive() || tackle == null) {
            return;
        }
        // Nothing to aim through. A hook that has to go round a corner is a hook that lands
        // in the wall between you and it.
        if (!this.mob.getSensing().hasLineOfSight(target)) {
            return;
        }
        double reach = SkullConfig.dragCastRange;
        if (this.mob.distanceToSqr(target) > reach * reach) {
            return;
        }
        if (!Dragger.claim(target, this.mob)) {
            return;
        }

        Vec3 from = rodTip(tackle);
        Vec3 aim = leadShot(from, target);
        this.castAt = target;
        this.casts++;
        this.hookAt = from;
        this.hookVelocity = aim.subtract(from).normalize().scale(SkullConfig.dragHookSpeed);
        this.flightTicks = 0;
        level.playSound(null, this.mob.blockPosition(),
                net.minecraft.sounds.SoundEvents.FISHING_BOBBER_THROW,
                net.minecraft.sounds.SoundSource.HOSTILE, 1.0F, 0.6F);
    }

    /**
     * Where the victim will be by the time the hook gets there, solved by going round twice
     * -- the first pass gives a flight time, the second corrects it for how far the lead has
     * moved the aim point. Two passes is plenty at these speeds and the third is invisible.
     */
    private Vec3 leadShot(Vec3 from, LivingEntity target) {
        Vec3 here = centreOf(target);
        Vec3 drift = this.preyDrift.scale(SkullConfig.dragLeadFactor);
        double speed = SkullConfig.dragHookSpeed;
        Vec3 mark = here;
        double flight = from.distanceTo(mark) / speed;
        // Four passes rather than two. The lead moves the aim point, which moves the
        // distance, which moves the flight time, and at thirty blocks the first correction
        // is still several blocks out; it settles by the third.
        for (int pass = 0; pass < 4; pass++) {
            mark = here.add(drift.scale(flight));
            flight = from.distanceTo(mark) / speed;
        }
        return mark;
    }

    /**
     * Measures how fast the current target is actually travelling, one tick at a time.
     * Smoothed, because a single tick of a player's movement is noisy enough to throw the
     * lead off on its own; the average over about half a second is what a person aiming
     * would use.
     */
    private void trackDrift() {
        LivingEntity mark = this.prey != null ? this.prey : this.mob.getTarget();
        if (mark == null) {
            this.markId = Integer.MIN_VALUE;
            this.markWas = null;
            this.preyDrift = Vec3.ZERO;
            return;
        }
        Vec3 now = mark.position();
        if (mark.getId() != this.markId || this.markWas == null) {
            this.markId = mark.getId();
            this.markWas = now;
            this.preyDrift = Vec3.ZERO;
            return;
        }
        Vec3 stepped = now.subtract(this.markWas);
        this.markWas = now;
        double keep = SkullConfig.dragDriftSmoothing;
        this.preyDrift = this.preyDrift.scale(keep).add(stepped.scale(1.0D - keep));
    }

    private static Vec3 centreOf(Entity entity) {
        return entity.position().add(0.0D, entity.getBbHeight() * 0.5D, 0.0D);
    }

    /** The squid on the head does the fishing, so the line starts there and not at the feet. */
    private Vec3 rodTip(Squid tackle) {
        return tackle.position().add(0.0D, tackle.getBbHeight() * 0.6D, 0.0D);
    }

    // --- flight --------------------------------------------------------------------

    private void flyHook(ServerLevel level) {
        if (this.castAt == null || !this.castAt.isAlive() || this.castAt.level() != level) {
            missed(level);
            return;
        }
        Vec3 next = this.hookAt.add(this.hookVelocity);

        BlockHitResult wall = level.clip(new ClipContext(this.hookAt, next,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this.mob));
        Vec3 limit = wall.getType() == HitResult.Type.MISS ? next : wall.getLocation();

        EntityHitResult caught = ProjectileUtil.getEntityHitResult(level, this.mob,
                this.hookAt, limit, new AABB(this.hookAt, limit).inflate(1.0D),
                candidate -> candidate == this.castAt && candidate.isAlive(),
                0.4F);

        drawLine(level, rodTipOrSelf(), limit, 2);

        if (caught != null && caught.getEntity() instanceof LivingEntity hooked) {
            hook(level, hooked);
            return;
        }
        if (wall.getType() != HitResult.Type.MISS) {
            missed(level);
            return;
        }
        this.hookAt = next;
        if (++this.flightTicks > SkullConfig.dragFlightTicks) {
            missed(level);
        }
    }

    private void hook(ServerLevel level, LivingEntity hooked) {
        if (!Dragger.claim(hooked, this.mob)) {
            missed(level);
            return;
        }
        this.prey = hooked;
        this.hits++;
        this.castAt = null;
        this.hookAt = null;
        this.hookVelocity = null;
        level.playSound(null, hooked.blockPosition(),
                net.minecraft.sounds.SoundEvents.FISHING_BOBBER_SPLASH,
                net.minecraft.sounds.SoundSource.HOSTILE, 1.0F, 0.5F);
    }

    private void missed(ServerLevel level) {
        this.misses++;
        this.hookAt = null;
        this.hookVelocity = null;
        // The claim was taken out on whoever the cast was aimed at, which by now is not
        // necessarily who the Dragger is chasing; releasing the current target instead
        // leaked the claim and left the real victim unhookable by anyone.
        LivingEntity aimed = this.castAt != null ? this.castAt : this.mob.getTarget();
        if (aimed != null) {
            Dragger.releaseClaimOn(aimed, this.mob);
        }
        this.castAt = null;
        this.cooldown = SkullConfig.dragCastInterval;
    }

    // --- reeling -------------------------------------------------------------------

    private void reel(ServerLevel level) {
        Squid tackle = Dragger.tackleOf(this.mob);
        if (tackle == null || !this.prey.isAlive() || this.prey.level() != level) {
            cutLine();
            return;
        }
        // Hurting the thing on the other end is the answer that always works. Anything that
        // gets through to the Dragger -- or to the squid, which shares nothing with it but
        // this -- lets go of the line.
        if (this.mob.hurtTime > 0 || tackle.hurtTime > 0) {
            cutLine();
            return;
        }
        double snap = SkullConfig.dragSnapDistance;
        if (this.prey.distanceToSqr(this.mob) > snap * snap) {
            // The line's own limit, same as a rod's: get far enough, fast enough, and it
            // simply parts.
            level.playSound(null, this.prey.blockPosition(),
                    net.minecraft.sounds.SoundEvents.FISHING_BOBBER_RETRIEVE,
                    net.minecraft.sounds.SoundSource.HOSTILE, 1.0F, 1.4F);
            cutLine();
            return;
        }

        Vec3 pull = this.mob.position().subtract(this.prey.position());
        if (pull.lengthSqr() > 1.0E-4D) {
            Vec3 towards = pull.normalize();
            // A rope does not pull on its own; it pulls because the far end is going
            // somewhere. Whatever the Dragger backs off this tick is line taken in, and it
            // arrives on the victim on top of the steady haul.
            double reeled = 0.0D;
            Vec3 bodyNow = this.mob.position();
            if (this.bodyWas != null) {
                reeled = Math.max(0.0D, bodyNow.subtract(this.bodyWas).dot(towards));
            }
            this.bodyWas = bodyNow;

            Vec3 haul = towards.scale(SkullConfig.dragPull + reeled * SkullConfig.dragHaulShare);
            this.prey.setDeltaMovement(this.prey.getDeltaMovement().add(haul));
            // Without this a player's own client never hears about the pull and simply
            // walks back out of it: the server only sends a velocity packet when something
            // marks the entity as having been shoved.
            this.prey.hurtMarked = true;
        }
        drawLine(level, rodTip(tackle), centreOf(this.prey), 1);
    }

    private void cutLine() {
        if (this.prey != null) {
            Dragger.releaseClaimOn(this.prey, this.mob);
        }
        // A line can be cut while the hook is still in the air -- the goal stopping, the
        // Dragger being hurt -- and that claim is just as much this Dragger's to give back.
        if (this.castAt != null) {
            Dragger.releaseClaimOn(this.castAt, this.mob);
        }
        this.prey = null;
        this.bodyWas = null;
        this.castAt = null;
        this.hookAt = null;
        this.hookVelocity = null;
        this.cooldown = SkullConfig.dragCastInterval;
    }

    // --- the visible line ----------------------------------------------------------

    private Vec3 rodTipOrSelf() {
        Squid tackle = Dragger.tackleOf(this.mob);
        return tackle == null ? centreOf(this.mob) : rodTip(tackle);
    }

    /**
     * Squid ink, one dot every so often along the line.
     *
     * <p>This is the whole of the visuals, and it is a compromise. A real fishing line is
     * drawn by the client, only for a hook whose owner is a player holding a rod, and a
     * server-side mod cannot reach that code at all.
     */
    private void drawLine(ServerLevel level, Vec3 from, Vec3 to, int density) {
        double length = from.distanceTo(to);
        int dots = Math.min(SkullConfig.dragLineDots, (int) Math.ceil(length * density));
        if (dots <= 0) {
            return;
        }
        Vec3 step = to.subtract(from).scale(1.0D / dots);
        for (int i = 1; i <= dots; i++) {
            Vec3 at = from.add(step.scale(i));
            level.sendParticles(ParticleTypes.SQUID_INK, at.x, at.y, at.z,
                    1, 0.0D, 0.0D, 0.0D, 0.0D);
        }
    }
}
