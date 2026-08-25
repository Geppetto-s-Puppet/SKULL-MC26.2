package dev.skull.debug;

import dev.skull.SkullMod;
import dev.skull.siege.Breakables;
import dev.skull.variant.SkullVariant;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * Checks what a zombie will and will not break its way through.
 *
 * <p>Two halves. The classification is pure and can simply be asked, block by block, which
 * is the half that would otherwise be a guess -- there are sixteen colours of stained glass,
 * sixteen more panes, a door and a trapdoor and a fence gate per wood type, and a rule that
 * quietly misses one colour is a rule nobody notices is wrong until a player hides behind
 * exactly that colour.
 *
 * <p>The other half is whether a creature standing in front of one actually gets through it,
 * which needs a real zombie, a real wall and time to pass.
 *
 * <p>Enable with SKULL_BREACHTEST.
 */
public final class BreachProbe {

    private BreachProbe() {
    }

    public static void register() {
        if (System.getenv("SKULL_BREACHTEST") == null) {
            return;
        }
        SkullMod.LOG.info("[SKULL] breach probe armed");
        ServerTickEvents.END_SERVER_TICK.register(new Runner());
    }

    private static final class Runner implements ServerTickEvents.EndTick {

        private int tick = -1;
        private int failures;
        private BlockPos origin;
        private Zombie runner;
        private Zombie stalker;
        private Pig runnerBait;
        private Pig stalkerBait;
        private Pig stoneBait;
        private Zombie stoneDigger;
        private BlockPos glassWall;
        private BlockPos dirtWall;
        private BlockPos stoneWall;

        @Override
        public void onEndTick(MinecraftServer server) {
            this.tick++;
            ServerLevel level = server.overworld();
            switch (this.tick) {
                case 1 -> {
                    ProbeArena.purgeOurs(level);
                    this.origin = ProbeArena.platform(level,
                            level.getRespawnData().pos(), 40, 20);
                    // Noon, so the calendar half below is deterministic: whatever the moon
                    // is doing, broad daylight is never a siege night. Through the command
                    // because 26.2 drives time from a world clock and there is no setter.
                    server.getCommands().performPrefixedCommand(
                            server.createCommandSourceStack(), "time set noon");
                }
                case 3 -> checkClassification(level);
                case 5 -> buildWalls(level);
                case 8 -> placeCreatures(level);
                case 9 -> checkCalendar(level);
                case 400 -> checkBreached(level);
                case 410 -> finish(server);
                default -> {
                    if (this.tick > 8 && this.tick % 10 == 0) {
                        keepInterested();
                    }
                }
            }
        }

        /** Every colour, every wood, and the things that must survive. */
        private void checkClassification(ServerLevel level) {
            List<Block> shouldBreak = new ArrayList<>(List.of(
                    Blocks.GLASS, Blocks.TINTED_GLASS, Blocks.GLASS_PANE,
                    Blocks.OAK_DOOR, Blocks.IRON_DOOR, Blocks.WARPED_DOOR, Blocks.BAMBOO_DOOR,
                    Blocks.OAK_TRAPDOOR, Blocks.IRON_TRAPDOOR, Blocks.CRIMSON_TRAPDOOR,
                    Blocks.OAK_FENCE_GATE, Blocks.CHERRY_FENCE_GATE));
            // Both stained families, all sixteen of each, by asking the registry rather than
            // by listing them -- a list is exactly the thing that goes one colour short.
            for (Block block : net.minecraft.core.registries.BuiltInRegistries.BLOCK) {
                String path = String.valueOf(
                        net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block));
                if (path.endsWith("_stained_glass") || path.endsWith("_stained_glass_pane")) {
                    shouldBreak.add(block);
                }
            }

            int missed = 0;
            for (Block block : shouldBreak) {
                if (!Breakables.isDefence(block.defaultBlockState())) {
                    missed++;
                    SkullMod.LOG.error("[SKULL] breach probe:   would not break {}",
                            block.getName().getString());
                }
            }
            check("every glass, door, trapdoor and fence gate counts as a defence ("
                    + shouldBreak.size() + " checked)", missed == 0);

            check("ladders are not on the list", !Breakables.isDefence(
                    Blocks.LADDER.defaultBlockState()));
            check("iron bars are not on the list", !Breakables.isDefence(
                    Blocks.IRON_BARS.defaultBlockState()));
            check("stone is not on the list", !Breakables.isDefence(
                    Blocks.STONE.defaultBlockState()));
            check("chests are not on the list", !Breakables.isDefence(
                    Blocks.CHEST.defaultBlockState()));
        }

        private void buildWalls(ServerLevel level) {
            // Sealed boxes, not walls. The first version used a thirteen block wall and both
            // creatures simply walked round the end of it -- which is correct behaviour and
            // proves nothing at all. A shell with the bait inside leaves no way in except
            // through, so reaching the bait and breaching are the same event.
            this.glassWall = this.origin.offset(-14, 1, 0);
            this.dirtWall = this.origin.offset(0, 1, 0);
            this.stoneWall = this.origin.offset(14, 1, 0);
            shell(level, this.glassWall, Blocks.GLASS.defaultBlockState());
            shell(level, this.dirtWall, Blocks.DIRT.defaultBlockState());
            shell(level, this.stoneWall, Blocks.STONE.defaultBlockState());
        }

        /** A closed five-by-five shell, two high with a lid, centred on the bait. */
        private void shell(ServerLevel level, BlockPos centre, BlockState state) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    boolean edge = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                    for (int dy = 0; dy <= 1; dy++) {
                        level.setBlockAndUpdate(centre.offset(dx, dy, dz),
                                edge ? state : Blocks.AIR.defaultBlockState());
                    }
                    level.setBlockAndUpdate(centre.offset(dx, 2, dz), state);
                }
            }
        }

        /**
         * When a thing may be broken, which is a different rule from what may be broken.
         *
         * <p>Checked at noon, so this is any night that is not a full moon: the ordinary
         * horde is held and the named breeds are not. Then the calendar is lifted for the
         * rest of the run, because the four hundred ticks that follow are about whether a
         * creature can get through a wall at all.
         */
        private void checkCalendar(ServerLevel level) {
            if (this.runner == null || this.stalker == null) {
                return;
            }
            check("off the full moon an ordinary zombie breaks nothing",
                    !Breakables.breaching(this.runner, level));
            check("but a Stalker is not held by the calendar",
                    Breakables.breaching(this.stalker, level));
            check("and nobody is sieging at noon",
                    !Breakables.breachingTonight(level));
            dev.skull.SkullConfig.breachOnlyOnFullMoon = false;
            check("with the calendar lifted, an ordinary zombie breaks things again",
                    Breakables.breaching(this.runner, level));
        }

        private void placeCreatures(ServerLevel level) {
            ProbeArena.clearArena(level, this.origin, 20);
            this.runnerBait = ProbeArena.bait(level, this.glassWall, 400.0F);
            this.stalkerBait = ProbeArena.bait(level, this.dirtWall, 400.0F);
            this.stoneBait = ProbeArena.bait(level, this.stoneWall, 400.0F);

            this.runner = put(level, SkullVariant.RUNNER, this.glassWall.offset(0, 0, -5));
            this.stalker = put(level, SkullVariant.STALKER, this.dirtWall.offset(0, 0, -5));
            // A Stalker on the stone as well, because it is the most capable breaker in the
            // mod: if anything is going to get through something it should not, it is this.
            this.stoneDigger = put(level, SkullVariant.STALKER, this.stoneWall.offset(0, 0, -5));
        }

        private Zombie put(ServerLevel level, SkullVariant variant, BlockPos at) {
            Zombie zombie = ProbeArena.drawBreed(level, variant);
            if (zombie == null) {
                fail("could not draw a " + variant);
                return null;
            }
            zombie.snapTo(at.getX() + 0.5D, at.getY(), at.getZ() + 0.5D, 0.0F, 0.0F);
            zombie.finalizeSpawn(level, level.getCurrentDifficultyAt(at),
                    EntitySpawnReason.COMMAND, null);
            zombie.setPersistenceRequired();
            level.addFreshEntity(zombie);
            return zombie;
        }

        private void checkBreached(ServerLevel level) {
            check("an ordinary zombie broke into the glass box",
                    holed(level, this.glassWall));
            check("a Stalker dug into the dirt box",
                    holed(level, this.dirtWall));
            // Nothing in the mod should get through stone, and the creature trying is the
            // most capable breaker in it. If this ever fails, the softness rule has come
            // loose from what it is supposed to mean.
            check("and a Stalker did not get into the stone box",
                    !holed(level, this.stoneWall));
        }

        /** @return whether any part of this shell has been opened. */
        private boolean holed(ServerLevel level, BlockPos centre) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    boolean edge = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                    if (edge) {
                        for (int dy = 0; dy <= 1; dy++) {
                            if (level.getBlockState(centre.offset(dx, dy, dz)).isAir()) {
                                return true;
                            }
                        }
                    }
                    if (level.getBlockState(centre.offset(dx, 2, dz)).isAir()) {
                        return true;
                    }
                }
            }
            return false;
        }

        /** The bait must stay alive and stay hunted for the whole run. */
        private void keepInterested() {
            hold(this.runner, this.runnerBait);
            hold(this.stalker, this.stalkerBait);
            hold(this.stoneDigger, this.stoneBait);
        }

        private static void hold(Zombie hunter, Pig bait) {
            if (bait != null && bait.isAlive()) {
                bait.setHealth(400.0F);
            }
            if (hunter != null && hunter.isAlive() && bait != null && hunter.getTarget() != bait) {
                hunter.setTarget(bait);
            }
        }

        private void finish(MinecraftServer server) {
            if (this.failures == 0) {
                SkullMod.LOG.info("[SKULL] breach probe: ALL PASS");
            } else {
                SkullMod.LOG.error("[SKULL] breach probe: {} FAILURES", this.failures);
            }
            server.halt(false);
        }

        private void check(String what, boolean ok) {
            if (ok) {
                SkullMod.LOG.info("[SKULL] breach probe PASS  {}", what);
            } else {
                this.failures++;
                SkullMod.LOG.error("[SKULL] breach probe FAIL  {}", what);
            }
        }

        private void fail(String what) {
            this.failures++;
            SkullMod.LOG.error("[SKULL] breach probe FAIL  {}", what);
        }
    }
}
