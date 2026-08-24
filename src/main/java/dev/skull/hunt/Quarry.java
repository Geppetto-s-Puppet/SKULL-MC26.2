package dev.skull.hunt;

import dev.skull.SkullConfig;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

/**
 * Where one creature last had its victim.
 *
 * <p>Losing track of somebody is not the same as forgetting they existed. Without this a
 * SKULL creature that drops its target simply stops -- which for a Climber is most of the
 * time, since a climb routinely ends with the mob on a roof and the player somewhere it can
 * no longer reach. The place is remembered, and the mob goes there, so a lost trail turns
 * into a search instead of into standing still.
 *
 * <p>Kept as a plain object rather than saved data on purpose: it is a state of mind, and
 * one that should not survive the chunk unloading.
 */
public final class Quarry {

    private Vec3 lastSeen;
    private int age = Integer.MAX_VALUE;

    /**
     * Records where the victim is, if there still is one. Called every tick, before
     * anything gets a chance to drop the target, so the memory is always the last position
     * the creature genuinely had.
     */
    public void observe(Mob mob) {
        LivingEntity target = mob.getTarget();
        if (target != null && target.isAlive()
                && (!SkullConfig.quarryRequiresSight || mob.getSensing().hasLineOfSight(target))) {
            this.lastSeen = target.position();
            this.age = 0;
            return;
        }
        if (this.age < Integer.MAX_VALUE) {
            this.age++;
        }
    }

    /** @return the remembered position while it is still worth walking to, else null. */
    public Vec3 lastSeen() {
        return this.age <= SkullConfig.quarryMemoryTicks ? this.lastSeen : null;
    }

    public void forget() {
        this.lastSeen = null;
        this.age = Integer.MAX_VALUE;
    }
}
