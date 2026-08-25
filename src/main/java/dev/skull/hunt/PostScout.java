package dev.skull.hunt;

import dev.skull.SkullConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Picks somewhere worth waiting.
 *
 * <p>Candidates are scored on five things a person would weigh up: is the player likely to
 * come past, can they see me from where they are, how hard is it to get away from here,
 * does it come at them from a side nothing else is coming from, and how far is it.
 *
 * <p>The search is split in two, and the split is the whole reason this is affordable. Five
 * of those seven terms depend only on the player -- their heading, their view cone, the
 * terrain, where they keep returning to, where the pressure is coming from. Every Flanker
 * hunting the same person was computing all five independently and arriving at the same
 * numbers, which meant six hundred columns of terrain reads and a few hundred raycasts
 * <em>each</em>. So {@link #survey} does that once per victim and puts the result on their
 * blackboard, and {@link #pick} does the two genuinely per-Flanker terms -- how far I have
 * to walk, and has somebody already taken it -- over a shortlist.
 *
 * <p>The shortlist is kept per compass sector rather than as a flat best-N. A flat list
 * collapses onto whichever side of the player happens to score highest, and then every
 * Flanker in the world is bidding for posts on that one side; keeping the best few in each
 * of eight directions is what leaves a Flanker coming from the north somewhere northerly to
 * go, which is the pincer the whole design is for.
 */
public final class PostScout {

    /** Sweep step in blocks. Two is coarse enough to be cheap, fine enough for doorways. */
    private static final int STEP = 2;

    /** Vertical band searched for standable ground at each column. */
    private static final int VERTICAL_REACH = 5;

    /** Compass sectors the shortlist is spread across. */
    private static final int SECTORS = 8;

    private PostScout() {
    }

    /**
     * @param score everything about this spot that does not depend on which Flanker is
     *              asking. The per-Flanker terms are added in {@link #pick}.
     */
    public record Post(BlockPos pos, double score, boolean choke) {
    }

    /**
     * The shared half: every candidate around this victim, scored on the terms that are the
     * same for all of them, trimmed to a shortlist. Run once per victim on a timer.
     */
    public static List<Post> survey(ServerLevel level, HuntBlackboard board) {
        Vec3 player = board.position();
        Vec3 heading = board.heading();
        Vec3 pressure = board.pressureBearing();
        Vec3 eye = board.eyePosition();
        Vec3 look = board.look();
        Entity viewer = board.viewer(level);

        int radius = SkullConfig.postSearchRadius;
        int perSector = Math.max(1, SkullConfig.postsPerSector);
        // A bounded shortlist per sector, kept by insertion. Nothing is sorted and nothing
        // is allocated per candidate; at six hundred candidates that matters more than it
        // looks.
        Post[] best = new Post[SECTORS * perSector];

        for (int dx = -radius; dx <= radius; dx += STEP) {
            for (int dz = -radius; dz <= radius; dz += STEP) {
                double flat = Math.sqrt(dx * dx + dz * dz);
                if (flat < SkullConfig.postMinDistance || flat > radius) {
                    continue;
                }
                BlockPos ground = standableNear(level,
                        (int) Math.floor(player.x) + dx,
                        (int) Math.floor(player.y),
                        (int) Math.floor(player.z) + dz);
                if (ground == null) {
                    continue;
                }
                Post post = score(level, board, ground, player, heading, pressure, eye, look, viewer);
                if (post != null) {
                    offer(best, perSector, sectorOf(dx, dz), post);
                }
            }
        }

        List<Post> shortlist = new ArrayList<>(best.length);
        for (Post post : best) {
            if (post != null) {
                shortlist.add(post);
            }
        }
        return shortlist;
    }

    /**
     * The per-Flanker half: how far is it, and has anyone else called it. Cheap enough to
     * run whenever a Flanker wants, over a list of a few dozen.
     *
     * @return the best post for this Flanker, or null if the shortlist is empty.
     */
    public static Post pick(List<Post> shortlist, Zombie flanker, HuntBlackboard board) {
        Post best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (Post post : shortlist) {
            Vec3 centre = Vec3.atCenterOf(post.pos());
            double travel = flanker.position().distanceTo(centre);
            double claimed = board.isTaken(HuntBlackboard.cellOf(centre), flanker.getUUID())
                    ? SkullConfig.postClaimedPenalty : 0.0D;
            double total = post.score() - SkullConfig.postTravelWeight * travel - claimed;
            if (total > bestScore) {
                bestScore = total;
                best = post;
            }
        }
        return best;
    }

    /** Keeps the best {@code perSector} in one sector's slice of the array. */
    private static void offer(Post[] best, int perSector, int sector, Post post) {
        int from = sector * perSector;
        int weakest = from;
        for (int i = from; i < from + perSector; i++) {
            if (best[i] == null) {
                best[i] = post;
                return;
            }
            if (best[i].score() < best[weakest].score()) {
                weakest = i;
            }
        }
        if (post.score() > best[weakest].score()) {
            best[weakest] = post;
        }
    }

    private static int sectorOf(int dx, int dz) {
        return (int) Math.round(Math.atan2(dz, dx) / (Math.PI * 2.0D / SECTORS)) & (SECTORS - 1);
    }

    private static Post score(ServerLevel level, HuntBlackboard board, BlockPos pos, Vec3 player,
                              Vec3 heading, Vec3 pressure, Vec3 eye, Vec3 look, Entity viewer) {
        Vec3 centre = Vec3.atCenterOf(pos);
        Vec3 fromPlayer = centre.subtract(player);
        double distance = fromPlayer.length();
        if (distance < 1.0E-3D) {
            return null;
        }
        Vec3 bearing = fromPlayer.scale(1.0D / distance);

        // Ahead of where they are already going.
        double intercept = heading.lengthSqr() < 1.0E-4D ? 0.0D : Math.max(0.0D, bearing.dot(heading));

        // Out of sight: outside the view cone, or behind something.
        double concealment = visible(level, eye, look, centre, viewer) ? 0.0D : 1.0D;

        // A place that is hard to walk past without meeting whatever is standing in it.
        int openSides = openSides(level, pos);
        boolean choke = openSides <= 2;
        double chokeValue = Math.max(0.0D, (4 - openSides) / 3.0D);

        // Somewhere they keep coming back to.
        double revisit = Math.min(1.0D, board.revisitWeight(centre) / SkullConfig.revisitFullWeight);

        // A side nothing else is threatening from.
        double complement = pressure.lengthSqr() < 1.0E-4D ? 0.0D
                : Math.max(0.0D, -bearing.dot(pressure));

        double score = SkullConfig.postInterceptWeight * intercept
                + SkullConfig.postConcealmentWeight * concealment
                + SkullConfig.postChokeWeight * chokeValue
                + SkullConfig.postRevisitWeight * revisit
                + SkullConfig.postComplementWeight * complement;

        return new Post(pos, score, choke);
    }

    /** In the player's forward cone and with nothing solid in the way. */
    public static boolean visible(ServerLevel level, Vec3 eye, Vec3 look, Vec3 point, Entity viewer) {
        Vec3 toPoint = point.subtract(eye);
        double distance = toPoint.length();
        if (distance < 1.0E-3D) {
            return true;
        }
        if (distance > SkullConfig.playerSightRange) {
            return false;
        }
        // The cone test first, and deliberately: it is arithmetic, the raycast below is not,
        // and it rejects most of the sphere before anything touches the world.
        if (toPoint.scale(1.0D / distance).dot(look) < SkullConfig.viewConeCosine) {
            return false;
        }
        return level.clip(new net.minecraft.world.level.ClipContext(
                eye, point,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE,
                viewer)).getType() == net.minecraft.world.phys.HitResult.Type.MISS;
    }

    /** Walkable horizontal neighbours. Two or fewer means a corridor, a bridge or a doorway. */
    private static int openSides(ServerLevel level, BlockPos pos) {
        int open = 0;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            cursor.setWithOffset(pos, direction);
            if (!level.getBlockState(cursor).blocksMotion()) {
                cursor.move(Direction.UP);
                if (!level.getBlockState(cursor).blocksMotion()) {
                    open++;
                }
            }
        }
        return open;
    }

    /** @return a spot in this column the mob could actually stand, or null. */
    private static BlockPos standableNear(ServerLevel level, int x, int y, int z) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int offset = 0; offset <= VERTICAL_REACH; offset++) {
            for (int sign = 1; sign >= -1; sign -= 2) {
                int cy = y + offset * sign;
                cursor.set(x, cy - 1, z);
                if (level.getBlockState(cursor).blocksMotion()) {
                    cursor.set(x, cy, z);
                    if (!level.getBlockState(cursor).blocksMotion()) {
                        cursor.set(x, cy + 1, z);
                        if (!level.getBlockState(cursor).blocksMotion()) {
                            return new BlockPos(x, cy, z);
                        }
                    }
                }
                if (offset == 0) {
                    break;
                }
            }
        }
        return null;
    }
}
