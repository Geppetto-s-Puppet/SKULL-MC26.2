package dev.skull.debug;

import dev.skull.SkullMod;
import dev.skull.variant.SkullVariant;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;

/**
 * Builds isolated test structures in the world, asks a real zombie to path across them,
 * and prints the answer.
 *
 * <p>Every arena is raised well above the terrain and has no floor between its two halves,
 * so there is no way round. If a path comes back at all, the jump or climb edge exists and
 * was chosen; if it does not, the edge was never generated. That distinction is impossible
 * to make by watching zombies in a village, which is how several wrong guesses got made.
 *
 * <p>Enable with the SKULL_PATHTEST environment variable.
 */
public final class PathProbe {

    /** Height above ground for the arenas, so nothing can walk around underneath. */
    private static final int ARENA_LIFT = 25;

    /** Spacing between arenas so they cannot interfere with one another. */
    private static final int ARENA_STRIDE = 24;

    private PathProbe() {
    }

    public static void register() {
        if (System.getenv("SKULL_PATHTEST") == null) {
            return;
        }
        SkullMod.LOG.info("[SKULL] path probe armed");
        ServerTickEvents.END_SERVER_TICK.register(new Runner());
    }

    /** One arena awaiting its result. */
    private record Case(String label, Zombie zombie, BlockPos goal) {
    }

    /** A Dragger under observation, and where it and its victim started. */
    private record Watch(Zombie body, net.minecraft.world.entity.Mob bait,
                         net.minecraft.world.phys.Vec3 bodyFrom,
                         net.minecraft.world.phys.Vec3 baitFrom) {
    }

    private static final class Runner implements ServerTickEvents.EndTick {
        private int tick = -1;
        private final java.util.List<Case> cases = new java.util.ArrayList<>();
        private final java.util.List<Watch> watches = new java.util.ArrayList<>();

        @Override
        public void onEndTick(MinecraftServer server) {
            this.tick++;
            ServerLevel level = server.overworld();

            if (this.tick == 0) {
                for (int cx = -2; cx <= 80; cx++) {
                    for (int cz = -2; cz <= 4; cz++) {
                        level.setChunkForced(cx, cz, true);
                    }
                }
                return;
            }
            // Results come a second after the build: a zombie that has not ticked yet is
            // not on the ground, and canUpdatePath() rejects every request until it is.
            if (this.tick == 100) {
                SkullMod.LOG.info("[SKULL] ================= PATH PROBE =================");
                SkullMod.LOG.info("[SKULL] gap = blocks of empty air between the platforms");
                for (Case probe : this.cases) {
                    report(probe.label(), probe.zombie(), 
                            probe.zombie().getNavigation().createPath(probe.goal(), 0), probe.goal());
                    probe.zombie().discard();
                }
                for (Watch watch : this.watches) {
                    reportDragger(watch);
                    watch.body().discard();
                    watch.bait().discard();
                }
                SkullMod.LOG.info("[SKULL] ==============================================");
                this.cases.clear();
                this.watches.clear();
                return;
            }
            // Give the forced chunks a moment to finish loading before building in them.
            if (this.tick != 60) {
                return;
            }

            // Height has to clear the tallest ground anywhere along the row of arenas.
            // Sampling only the origin was fine on a superflat and buries half the arenas
            // inside hillsides on real terrain, which reads as random pathfinding failures.
            int highest = level.getMinY();
            for (int probeSlot = 0; probeSlot < 64; probeSlot++) {
                highest = Math.max(highest, level.getHeight(
                        Heightmap.Types.MOTION_BLOCKING, probeSlot * ARENA_STRIDE, 0));
            }
            // Capped, because the probe stamps its arenas into a persistent world: their
            // own tops become the terrain height on the next run, so an uncapped lift
            // climbs by the height of the course every time it is run and eventually
            // exceeds the build limit. Above that, setBlock silently does nothing and
            // every case reports NO PATH against a course made entirely of air.
            int base = Math.min(highest + ARENA_LIFT, level.getMaxY() - 40);
            SkullMod.LOG.info("[SKULL] arena base y={} (terrain {}, limit {})",
                    base, highest, level.getMaxY());

            int slot = 0;
            for (int gap = 1; gap <= 4; gap++) {
                for (int rise : new int[]{0, 1}) {
                    runJumpCase(level, base, slot++, gap, rise, 0.00F, 0.20F, "basic    ");
                    runJumpCase(level, base, slot++, gap, rise, 0.20F, 0.60F, "competent");
                    runJumpCase(level, base, slot++, gap, rise, 0.60F, 1.01F, "expert   ");
                }
            }
            for (int height : new int[]{2, 3, 5, 9}) {
                runClimbCase(level, base, slot++, height);
            }
            // The shape from the screenshot: a pillar capped by a platform that overhangs
            // it, so the climb ends underneath a lip that has to be got around.
            for (int lip : new int[]{1, 2, 3}) {
                runOverhangCase(level, base, slot++, 5, lip);
            }
            // A face that leans back out over itself part way up. Unlike the overhang above
            // the climb does not end here -- it has to come out from under the lip, round
            // its edge, and carry on up the wall above it.
            for (int lip : new int[]{1, 2, 3}) {
                runReturnCliffCase(level, base, slot++, 10, lip);
            }
            // Climb, traverse, climb again, carved out of solid rock so there is no way
            // round any of it. Tests that the three moves compose into one route rather
            // than each working on its own.
            runChimneyCase(level, base, slot++, 6, 6, true);
            runChimneyCase(level, base, slot++, 6, 6, false);
            // A gap too wide to jump with a solid roof over it: the only way across is
            // along the underside of the ceiling.
            for (int gap : new int[]{3, 5, 8}) {
                runCeilingCase(level, base, slot++, gap);
            }
            // Nothing to walk down. A Climber takes no fall damage, so the drop is a route.
            for (int drop : new int[]{6, 14, 30}) {
                runDropCase(level, base, slot++, drop);
            }
            // Everything at once, in one route.
            runGauntletCase(level, base, slot++);
            // Not a path question: does the body actually walk, and does the lead land?
            runDraggerCase(level, base, slot++);
        }

        /**
         * Take-off platform, a gap of empty air, then a landing platform offset in height.
         * Nothing else is reachable, so a path proves the jump edge exists.
         */
        private void runJumpCase(ServerLevel level, int base, int slot, int gap, int rise,
                                 float minNerve, float maxNerve, String who) {
            int x0 = slot * ARENA_STRIDE;
            int z0 = 0;

            fill(level, x0 - 2, base, z0 - 1, x0, base, z0 + 1);
            int landX = x0 + gap + 1;
            fill(level, landX, base + rise, z0 - 1, landX + 2, base + rise, z0 + 1);

            BlockPos start = new BlockPos(x0, base + 1, z0);
            BlockPos goal = new BlockPos(landX + 1, base + rise + 1, z0);

            Zombie zombie = spawnRunner(level, start, minNerve, maxNerve);
            if (zombie == null) {
                return;
            }
            this.cases.add(new Case(
                    String.format("JUMP %s gap=%d rise=%+d span=%d", who, gap, rise, gap + 1),
                    zombie, goal));
        }

        /** A solid pillar with the goal on top and no ramp: only a climb gets there. */
        private void runClimbCase(ServerLevel level, int base, int slot, int height) {
            int x0 = slot * ARENA_STRIDE;
            int z0 = 0;

            fill(level, x0 - 2, base, z0 - 1, x0, base, z0 + 1);
            int wallX = x0 + 1;
            fill(level, wallX, base, z0 - 1, wallX, base + height, z0 + 1);

            BlockPos start = new BlockPos(x0, base + 1, z0);
            BlockPos goal = new BlockPos(wallX, base + height + 1, z0);

            Zombie zombie = spawnClimber(level, start);
            if (zombie == null) {
                return;
            }
            this.cases.add(new Case(String.format("CLIMB wall=%d", height), zombie, goal));
        }

        /**
         * A pillar with a wider slab on top of it. Reaching the top means climbing to the
         * underside of the slab, working out to its edge and coming up round the lip --
         * the transition that used to drop the mob every time.
         */
        private void runOverhangCase(ServerLevel level, int base, int slot, int height, int lip) {
            int x0 = slot * ARENA_STRIDE;
            int z0 = 0;

            fill(level, x0 - 2, base, z0 - 1, x0, base, z0 + 1);
            int wallX = x0 + 1;
            fill(level, wallX, base, z0 - 1, wallX, base + height, z0 + 1);
            int capY = base + height + 1;
            fill(level, wallX - lip, capY, z0 - lip - 1, wallX + lip, capY, z0 + lip + 1);

            BlockPos start = new BlockPos(x0, base + 1, z0);
            BlockPos goal = new BlockPos(wallX, capY + 1, z0);
            queue(level, String.format("OVERHANG h=%d lip=%d", height, lip), start, goal, true);
        }

        /**
         * A wall that overhangs itself half way up: the climb has to break outwards from
         * under the lip, come up round its edge, and rejoin the face above it. Going up and
         * then across cannot do this, because what is directly overhead is the lip.
         */
        private void runReturnCliffCase(ServerLevel level, int base, int slot, int height,
                                        int lip) {
            int x0 = slot * ARENA_STRIDE;
            int z0 = 0;

            fill(level, x0 - 2, base, z0 - 1, x0, base, z0 + 1);
            int wallX = x0 + 1;
            fill(level, wallX, base, z0 - 1, wallX, base + height, z0 + 1);
            int lipY = base + height / 2;
            fill(level, wallX - lip, lipY, z0 - 1, wallX - 1, lipY, z0 + 1);

            BlockPos start = new BlockPos(x0, base + 1, z0);
            BlockPos goal = new BlockPos(wallX, base + height + 1, z0);
            queue(level, String.format("RETURN h=%d lip=%d", height, lip), start, goal, true);
        }

        /**
         * A shaft, a passage across, and a second shaft, carved out of solid rock. Every
         * leg on its own is covered by another case; the point of this one is whether the
         * search will string them together, which is what a cave actually asks of it.
         *
         * @param floored whether the passage has a floor. Without one it has to be crossed
         *                hanging, or gone round the long way underneath.
         */
        private void runChimneyCase(ServerLevel level, int base, int slot, int rise, int run,
                                    boolean floored) {
            int x0 = slot * ARENA_STRIDE;
            int z0 = 0;
            int topY = base + rise * 2 + 2;

            fill(level, x0 - 1, base - 1, z0 - 1, x0 + run + 1, topY, z0 + 1);
            carve(level, x0, base, z0, x0, base + rise, z0);
            carve(level, x0, base + rise, z0, x0 + run, base + rise + 2, z0);
            carve(level, x0 + run, base + rise, z0, x0 + run, topY + 1, z0);
            if (!floored) {
                carve(level, x0 + 1, base + 1, z0, x0 + run - 1, base + rise - 1, z0);
            }

            BlockPos start = new BlockPos(x0, base, z0);
            BlockPos goal = new BlockPos(x0 + run, topY + 1, z0);
            queue(level, String.format("CHIMNEY rise=%d run=%d floor=%s", rise, run,
                    floored ? "yes" : "no"), start, goal, true);
        }

        /**
         * A corridor with a hole in its floor, cut out of solid rock.
         *
         * <p>The first version of this was a roof slab on stilts, which measured nothing:
         * the slab had a walkable top, so the shortest route was over it rather than under
         * it, and the case failed for want of a last step onto the far ledge rather than
         * for want of a ceiling crawl. Burying the whole thing removes the choice.
         */
        private void runCeilingCase(ServerLevel level, int base, int slot, int gap) {
            int x0 = slot * ARENA_STRIDE;
            int z0 = 0;
            int farX = x0 + gap + 1;

            fill(level, x0 - 3, base - 1, z0 - 2, farX + 3, base + 5, z0 + 2);
            // A passage exactly two blocks tall, so the roof is right on top of the head.
            carve(level, x0 - 2, base, z0 - 1, farX + 2, base + 1, z0 + 1);
            // Nothing underfoot in the middle of it, and open sky below that.
            carve(level, x0 + 1, base - 1, z0 - 1, farX - 1, base - 1, z0 + 1);

            BlockPos start = new BlockPos(x0, base, z0);
            BlockPos goal = new BlockPos(farX + 1, base, z0);
            queue(level, String.format("CEILING gap=%d", gap), start, goal, true);
        }

        /** A tower with the goal on the ground and no way down but off the side. */
        private void runDropCase(ServerLevel level, int base, int slot, int drop) {
            int x0 = slot * ARENA_STRIDE;
            int z0 = 0;

            int topY = base + drop;
            fill(level, x0 - 1, topY, z0 - 1, x0 + 1, topY, z0 + 1);
            // Wide enough that stepping off any edge of the tower lands on it.
            fill(level, x0 - 3, base, z0 - 3, x0 + 3, base, z0 + 3);

            BlockPos start = new BlockPos(x0, topY + 1, z0);
            BlockPos goal = new BlockPos(x0 + 2, base + 1, z0);
            queue(level, String.format("DROP h=%d", drop), start, goal, true);
        }

        /**
         * A Dragger on a flat slab with a victim ten blocks away, watched for two seconds.
         *
         * <p>Nothing here is about pathfinding. The questions are the two that cannot be
         * answered by asking for a route: whether the body walks at all -- it has a squid
         * riding it, which is the one thing no other breed has -- and whether the cast is
         * led far enough to land on something that is moving.
         */
        private void runDraggerCase(ServerLevel level, int base, int slot) {
            int x0 = slot * ARENA_STRIDE;
            int z0 = 0;
            fill(level, x0 - 4, base, z0 - 4, x0 + 20, base, z0 + 4);

            Zombie body = spawn(level, new BlockPos(x0, base + 1, z0), false, 0.0F, 1.01F,
                    dev.skull.variant.SkullVariant.DRAGGER);
            if (body == null) {
                return;
            }
            net.minecraft.world.entity.Mob bait = net.minecraft.world.entity.EntityTypes.COW
                    .create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
            if (bait == null) {
                return;
            }
            bait.snapTo(x0 + 10.5D, base + 1, z0 + 0.5D, 0.0F, 0.0F);
            level.addFreshEntity(bait);
            dev.skull.dragger.Dragger.fitTackle(body, level);
            body.setTarget(bait);

            this.watches.add(new Watch(body, bait, body.position(), bait.position()));
        }

        private void reportDragger(Watch watch) {
            Zombie body = watch.body();
            double walked = body.position().distanceTo(watch.bodyFrom());
            boolean tackled = dev.skull.dragger.Dragger.tackleOf(body) != null;
            net.minecraft.world.level.pathfinder.Path path = body.getNavigation().getPath();
            net.minecraft.world.level.pathfinder.Path asked =
                    body.getNavigation().createPath(watch.bait(), 0);
            StringBuilder running = new StringBuilder();
            for (net.minecraft.world.entity.ai.goal.WrappedGoal wrapped
                    : body.getGoalSelector().getAvailableGoals()) {
                running.append(wrapped.getGoal().getClass().getSimpleName())
                        .append(wrapped.isRunning() ? "*" : "").append(' ');
            }
            SkullMod.LOG.info("[SKULL] DRAGGER onGround={} askedPath={} goals={}",
                    body.onGround(),
                    asked == null ? "NULL" : asked.getNodeCount() + " nodes",
                    running);
            SkullMod.LOG.info("[SKULL] DRAGGER walked={} squid={} target={} rider={} noAi={}"
                            + " vehicle={} speed={} path={} delta={}",
                    String.format("%.2f", walked),
                    tackled ? "fitted" : "MISSING",
                    body.getTarget() == null ? "none" : body.getTarget().getType().toShortString(),
                    body.getControllingPassenger() == null ? "none"
                            : body.getControllingPassenger().getType().toShortString(),
                    body.isNoAi(), body.isVehicle(),
                    String.format("%.3f", body.getAttributeValue(
                            net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)),
                    path == null ? "none" : path.getNodeCount() + " nodes",
                    body.getDeltaMovement());
        }

        /** The whole repertoire in one route. See {@link Gauntlet}. */
        private void runGauntletCase(ServerLevel level, int base, int slot) {
            Gauntlet.Course course = Gauntlet.build(level,
                    new BlockPos(slot * ARENA_STRIDE, base, 0));
            queue(level, "GAUNTLET column+collar+bridge+drop", course.start(), course.goal(), true);
        }

        private void queue(ServerLevel level, String label, BlockPos start, BlockPos goal,
                           boolean climber) {
            Zombie zombie = climber ? spawnClimber(level, start) : spawnRunner(level, start, 0.0F, 1.01F);
            if (zombie != null) {
                this.cases.add(new Case(label, zombie, goal));
            }
        }

        private void report(String label, Zombie zombie, Path path, BlockPos goal) {
            if (path == null) {
                SkullMod.LOG.info("[SKULL] {} -> NO PATH (onGround={} at {},{},{})", label,
                        zombie.onGround(), zombie.getBlockX(), zombie.getBlockY(), zombie.getBlockZ());
                return;
            }
            Node end = path.getEndNode();
            boolean reached = end != null
                    && end.x == goal.getX()
                    && end.z == goal.getZ()
                    && Math.abs(end.y - goal.getY()) <= 1;

            StringBuilder route = new StringBuilder();
            for (int i = 0; i < path.getNodeCount() && i < 12; i++) {
                Node node = path.getNode(i);
                route.append('(').append(node.x).append(',').append(node.y).append(',')
                        .append(node.z).append(' ').append(node.type)
                        .append('/').append(String.format("%.1f", node.costMalus)).append(')');
            }
            dev.skull.variant.JumpSkill skill = dev.skull.variant.JumpSkill.of(zombie);
            SkullMod.LOG.info("[SKULL] {} skill={} flat<={} rise<={} spd={} -> {} nodes={} {}",
                    label, skill,
                    String.format("%.0f", skill.maxFlatSpan()),
                    String.format("%.0f", skill.maxRisingSpan()),
                    String.format("%.2f", zombie.getAttributeValue(
                            net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)),
                    reached ? "REACHED" : "stops short@" + (end == null ? "?"
                            : end.x + "," + end.y + "," + end.z + " goal=" + goal.getX() + ","
                              + goal.getY() + "," + goal.getZ()),
                    path.getNodeCount(), route);
        }

        private Zombie spawnRunner(ServerLevel level, BlockPos at, float minNerve, float maxNerve) {
            return spawn(level, at, false, minNerve, maxNerve);
        }

        private Zombie spawnClimber(ServerLevel level, BlockPos at) {
            return spawn(level, at, true, 0.0F, 1.0F);
        }

        /** Keeps drawing zombies until one of the wanted breed turns up. */
        private Zombie spawn(ServerLevel level, BlockPos at, boolean wantClimber,
                             float minNerve, float maxNerve) {
            return spawn(level, at, wantClimber, minNerve, maxNerve, null);
        }

        private Zombie spawn(ServerLevel level, BlockPos at, boolean wantClimber,
                             float minNerve, float maxNerve, SkullVariant wanted) {
            for (int attempt = 0; attempt < 20000; attempt++) {
                Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
                if (zombie == null) {
                    return null;
                }
                float nerve = dev.skull.variant.Boldness.jump(zombie);
                boolean wrongBreed = wanted != null
                        ? SkullVariant.of(zombie) != wanted
                        : SkullVariant.of(zombie).climbs() != wantClimber;
                if (wrongBreed || nerve < minNerve || nerve >= maxNerve) {
                    zombie.discard();
                    continue;
                }
                zombie.snapTo(at.getX() + 0.5D, at.getY(), at.getZ() + 0.5D, 0.0F, 0.0F);
                zombie.finalizeSpawn(level, level.getCurrentDifficultyAt(at),
                        EntitySpawnReason.COMMAND, null);
                level.addFreshEntity(zombie);
                return zombie;
            }
            SkullMod.LOG.warn("[SKULL] probe could not draw a {}", wantClimber ? "CLIMBER" : "RUNNER");
            return null;
        }

        private void carve(ServerLevel level, int x1, int y1, int z1, int x2, int y2, int z2) {
            for (int x = x1; x <= x2; x++) {
                for (int y = y1; y <= y2; y++) {
                    for (int z = z1; z <= z2; z++) {
                        level.setBlockAndUpdate(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }

        private void fill(ServerLevel level, int x1, int y1, int z1, int x2, int y2, int z2) {
            for (int x = x1; x <= x2; x++) {
                for (int y = y1; y <= y2; y++) {
                    for (int z = z1; z <= z2; z++) {
                        level.setBlockAndUpdate(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
                    }
                }
            }
        }
    }
}
