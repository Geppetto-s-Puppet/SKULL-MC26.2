package dev.skull.debug;

import dev.skull.SkullConfig;
import dev.skull.SkullMod;
import dev.skull.dragger.Dragger;
import dev.skull.hound.HoundSetup;
import dev.skull.leech.LeechSetup;
import dev.skull.spawn.SkullMob;
import dev.skull.spawn.Turnover;
import dev.skull.variant.SkullVariant;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.zombie.Drowned;
import net.minecraft.world.entity.monster.zombie.Zombie;

/**
 * Checks that the creatures this mod adds can actually leave again, and that killing them
 * pays nothing.
 *
 * <p>Written after a server ground down to eleven ticks a second under an entity count that
 * only ever went up. The cause was not one bug but two, and both were invisible for the same
 * reason: nothing anywhere asserted that a SKULL creature is <em>allowed</em> to despawn.
 * A Hound is a wolf, a wolf is livestock, and {@code Animal.removeWhenFarAway} is a hard
 * false -- so no Hound ever left, while the area cap quietly hid it by spreading them out
 * instead. Leeches were marked persistence-required so a converted fish could not evaporate,
 * which had the same effect by a different route.
 *
 * <p>Whether a mob then <em>does</em> despawn cannot be tested here: vanilla only culls
 * relative to a nearest player, and this server deliberately has none. So what is checked is
 * every precondition -- which is exactly what was wrong both times -- and that the mod's own
 * cull refuses to run when there is nobody to measure distance from.
 *
 * <p>Enable with SKULL_POPTEST.
 */
public final class PopulationProbe {

    private PopulationProbe() {
    }

    public static void register() {
        if (System.getenv("SKULL_POPTEST") == null) {
            return;
        }
        SkullMod.LOG.info("[SKULL] population probe armed");
        ServerTickEvents.END_SERVER_TICK.register(new Runner());
    }

    private static final class Runner implements ServerTickEvents.EndTick {

        private int tick = -1;
        private int failures;
        private BlockPos origin;

        @Override
        public void onEndTick(MinecraftServer server) {
            this.tick++;
            ServerLevel level = server.overworld();
            switch (this.tick) {
                case 1 -> {
                    ProbeArena.purgeOurs(level);
                    this.origin = ProbeArena.platform(level,
                            level.getRespawnData().pos(), 40, 12);
                }
                case 5 -> checkAll(level);
                case 25 -> finish(server);
                default -> {
                }
            }
        }

        private void checkAll(ServerLevel level) {
            checkHound(level);
            checkLeech(level);
            checkZombie(level);
            checkLivestockUntouched(level);
            checkCullSafety(level);
        }

        /** The leak: a Hound is a monster wearing a wolf, and has to leave like one. */
        private void checkHound(ServerLevel level) {
            Wolf hound = EntityTypes.WOLF.create(level, EntitySpawnReason.COMMAND);
            if (hound == null) {
                fail("could not create a Hound");
                return;
            }
            place(level, hound, this.origin.offset(-4, 1, 0));
            HoundSetup.applyStats(hound, level);
            HoundSetup.applyBehaviour(hound);

            check("a Hound counts as one of ours", SkullMob.isOurs(hound));
            check("a Hound is allowed to despawn when far away",
                    hound.removeWhenFarAway(1.0E6D));
            check("a Hound is not marked permanent", !hound.isPersistenceRequired());
            check("a Hound gives no experience", !hound.shouldDropExperience());
            hound.discard();
        }

        /** Leeches were permanent so a converted fish could not evaporate. */
        private void checkLeech(ServerLevel level) {
            Drowned leech = EntityTypes.DROWNED.create(level, EntitySpawnReason.COMMAND);
            if (leech == null) {
                fail("could not create a Leech");
                return;
            }
            place(level, leech, this.origin.offset(0, 1, -4));
            LeechSetup.applyStats(leech);

            check("a Leech is one of ours", SkullMob.isOurs(leech));
            check("a Leech is not marked permanent", !leech.isPersistenceRequired());
            check("a Leech is allowed to despawn when far away",
                    leech.removeWhenFarAway(1.0E6D));
            check("a Leech gives no experience", !leech.shouldDropExperience());
            leech.discard();
        }

        private void checkZombie(ServerLevel level) {
            Zombie zombie = ProbeArena.drawBreed(level, SkullVariant.RUNNER);
            if (zombie == null) {
                fail("could not create a zombie");
                return;
            }
            place(level, zombie, this.origin.offset(4, 1, 0));
            check("a zombie is allowed to despawn when far away",
                    zombie.removeWhenFarAway(1.0E6D));
            check("a zombie is not marked permanent", !zombie.isPersistenceRequired());
            check("a zombie gives no experience", !zombie.shouldDropExperience());

            Zombie dragger = ProbeArena.drawBreed(level, SkullVariant.DRAGGER);
            if (dragger != null) {
                place(level, dragger, this.origin.offset(0, 1, 4));
                Dragger.fitTackle(dragger, level);
                LivingEntity tackle = Dragger.tackleOf(dragger);
                check("a Dragger has its tackle", tackle != null);
                if (tackle != null) {
                    check("the tackle gives no experience either",
                            !tackle.shouldDropExperience());
                }
                dragger.discard();
            }
            zombie.discard();
        }

        /** Nothing above may have made ordinary animals despawn. */
        private void checkLivestockUntouched(ServerLevel level) {
            var pig = ProbeArena.bait(level, this.origin.offset(0, 1, 8), 0.0F);
            if (pig == null) {
                fail("could not create a pig");
                return;
            }
            check("an ordinary animal still never despawns", !pig.removeWhenFarAway(1.0E6D));
            check("an ordinary animal still gives experience", pig.shouldDropExperience());
            pig.discard();

            Wolf tame = EntityTypes.WOLF.create(level, EntitySpawnReason.COMMAND);
            if (tame != null) {
                place(level, tame, this.origin.offset(8, 1, 0));
                tame.setTame(true, false);
                check("a tamed wolf is not treated as a Hound", !HoundSetup.isHound(tame));
                check("a tamed wolf still never despawns", !tame.removeWhenFarAway(1.0E6D));
                tame.discard();
            }
        }

        /**
         * The cull must do nothing without players. "Far from every player" is meaningless
         * when there are none, and reading it as "far from all zero of them" would empty a
         * force-loaded arena the moment its owner logged out.
         */
        private void checkCullSafety(ServerLevel level) {
            Zombie stray = ProbeArena.drawBreed(level, SkullVariant.RUNNER);
            if (stray == null) {
                return;
            }
            place(level, stray, this.origin.offset(-8, 1, 0));
            int culled = Turnover.cull(level.getServer());
            check("the cull leaves everything alone when nobody is online", culled == 0);
            check("and the stray is still there", !stray.isRemoved());
            stray.discard();
        }

        private static void place(ServerLevel level, Mob mob, BlockPos at) {
            mob.snapTo(at.getX() + 0.5D, at.getY(), at.getZ() + 0.5D, 0.0F, 0.0F);
            level.addFreshEntity(mob);
        }

        private void finish(MinecraftServer server) {
            SkullMod.LOG.info("[SKULL] population probe: cullDistance={} afflictionTicks={}",
                    SkullConfig.cullDistance, SkullConfig.afflictionTicks);
            if (this.failures == 0) {
                SkullMod.LOG.info("[SKULL] population probe: ALL PASS");
            } else {
                SkullMod.LOG.error("[SKULL] population probe: {} FAILURES", this.failures);
            }
            server.halt(false);
        }

        private void check(String what, boolean ok) {
            if (ok) {
                SkullMod.LOG.info("[SKULL] population probe PASS  {}", what);
            } else {
                this.failures++;
                SkullMod.LOG.error("[SKULL] population probe FAIL  {}", what);
            }
        }

        private void fail(String what) {
            this.failures++;
            SkullMod.LOG.error("[SKULL] population probe FAIL  {}", what);
        }
    }
}
