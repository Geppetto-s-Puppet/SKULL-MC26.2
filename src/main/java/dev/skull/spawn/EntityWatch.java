package dev.skull.spawn;

import dev.skull.SkullConfig;
import dev.skull.hound.HoundSetup;
import dev.skull.leech.FishReplacement;
import dev.skull.leech.LeechSetup;
import dev.skull.variant.VariantApplier;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.zombie.Drowned;
import net.minecraft.world.entity.monster.zombie.Zombie;

/**
 * Puts the SKULL brain back on every creature that enters the world.
 *
 * <p>Attributes save with an entity; goals do not. A mob read back off disk is rebuilt by
 * its own constructor and comes back with the vanilla behaviour it was born with, so
 * anything installed during spawn survives exactly until the chunk unloads. That is the
 * whole reason a Leech turned back into a drowned overnight -- walking onto land, biting
 * from the beach, no interest in getting wet again -- and the same held, less visibly, for
 * every zombie's targeting and every Hound's pack.
 *
 * <p>Entity load fires for freshly spawned entities as well as for reloaded ones, so this
 * is the only place the behaviour needs installing.
 */
public final class EntityWatch {

    private EntityWatch() {
    }

    public static void register() {
        ServerEntityEvents.ENTITY_LOAD.register(EntityWatch::onLoad);
    }

    private static void onLoad(Entity entity, ServerLevel level) {
        if (!SkullConfig.enabled) {
            return;
        }
        if (FishReplacement.convert(entity, level)) {
            return;
        }
        if (entity instanceof Drowned drowned) {
            if (LeechSetup.isLeech(drowned)) {
                LeechSetup.applyBehaviour(drowned);
            }
            return;
        }
        if (entity instanceof Zombie zombie) {
            VariantApplier.applyBehaviour(zombie);
            if (dev.skull.variant.SkullVariant.of(zombie).drags()) {
                // The squid saves as a passenger, so this normally finds one already there
                // and does nothing. It matters for the Dragger that lost its tackle some
                // other way, which would otherwise come back as a zombie in a squid hat.
                dev.skull.dragger.Dragger.fitTackle(zombie, level);
            }
            return;
        }
        if (entity instanceof Wolf wolf && HoundSetup.isHound(wolf)) {
            HoundSetup.applyBehaviour(wolf);
        }
    }
}
