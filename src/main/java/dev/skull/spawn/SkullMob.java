package dev.skull.spawn;

import dev.skull.hound.HoundSetup;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.zombie.Zombie;

/** One place to ask "is this one of ours", since several rules apply to all of them. */
public final class SkullMob {

    private SkullMob() {
    }

    public static boolean isOurs(Entity entity) {
        return entity instanceof Zombie
                || (entity instanceof Wolf wolf && HoundSetup.isHound(wolf));
    }
}
