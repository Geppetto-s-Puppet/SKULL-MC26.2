package dev.skull.spawn;

import dev.skull.SkullConfig;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.entity.EntityTypeTest;

import java.util.ArrayList;
import java.util.List;

/**
 * Sends home whatever has wandered out of the game.
 *
 * <p>Vanilla already culls monsters past a hundred and twenty-eight blocks, and for
 * ordinary play that is the right number. It is the wrong number for a mod whose whole
 * proposition is a crowd: the horde is drawn in packs, it spreads while it hunts, and
 * every one of those that ends up over the hill is a creature still being ticked, still
 * being tracked to every client, and still costing exactly as much as one that is doing
 * something. What a besieged player actually wants is a high turnover -- a lot of them
 * here, now, and no accumulated tail of stragglers three valleys away.
 *
 * <p>So this is a shorter leash, applied only to SKULL creatures, and it is a backstop as
 * much as a policy: it does not care <em>why</em> something failed to despawn. The Hounds
 * that could not despawn at all because a wolf is livestock, and the Leeches that were
 * marked permanent so they would not evaporate, both had specific fixes -- and both went
 * unnoticed for a long time precisely because nothing was watching the total.
 *
 * <p>Anything a player has deliberately kept -- named, tamed, persistence-required -- is
 * left alone, and nothing is culled at all in a level with nobody in it, because "far from
 * every player" is meaningless when there are no players and would empty a force-loaded
 * arena the moment its owner logged off.
 */
public final class Turnover {

    private Turnover() {
    }

    /** @return how many were sent home. */
    public static int cull(MinecraftServer server) {
        if (!SkullConfig.enabled || SkullConfig.cullDistance <= 0) {
            return 0;
        }
        int culled = 0;
        for (ServerLevel level : server.getAllLevels()) {
            culled += cull(level);
        }
        return culled;
    }

    private static int cull(ServerLevel level) {
        List<? extends ServerPlayer> players = level.players();
        if (players.isEmpty()) {
            return 0;
        }
        double limit = SkullConfig.cullDistance * SkullConfig.cullDistance;

        List<Entity> doomed = new ArrayList<>();
        for (Mob mob : level.getEntities(EntityTypeTest.forClass(Mob.class),
                candidate -> candidate.isAlive() && SkullMob.isOurs(candidate)
                        && !candidate.isPersistenceRequired())) {
            if (mob.isVehicle() || mob.isPassenger()) {
                // A Dragger and its tackle are one creature in two bodies, and taking either
                // half out from under the other is exactly the mess this mod spent a while
                // getting rid of. They come and go together, through their own removal path.
                continue;
            }
            double nearest = Double.MAX_VALUE;
            for (ServerPlayer player : players) {
                nearest = Math.min(nearest, player.distanceToSqr(mob));
            }
            if (nearest > limit) {
                doomed.add(mob);
            }
        }
        for (Entity entity : doomed) {
            entity.discard();
        }
        return doomed.size();
    }
}
