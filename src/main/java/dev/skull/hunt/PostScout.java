package dev.skull.hunt;

import dev.skull.SkullConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.phys.Vec3;

/**
 * Picks somewhere worth waiting.
 *
 * <p>Candidates are scored on five things a person would weigh up: is the player likely to
 * come past, can they see me from where they are, how hard is it to get away from here,
 * does it come at them from a side nothing else is coming from, and how far is it. The
 * weights decide the personality; the search itself is a plain sweep of the cells around
 * the player, which is affordable because Flankers are rare.
 */
public final class PostScout {

    /** Sweep step in blocks. Two is coarse enough to be cheap, fine enough for doorways. */
    private static final int STEP = 2;

    /** Vertical band searched for standable ground at each column. */
    private static final int VERTICAL_REACH = 5;

    private PostScout() {
    }

    public record Post(BlockPos pos, double score, boolean choke) {
    }

    /**
     * @return the best post for this Flanker, or null if nothing beats simply attacking.
     */
    public static Post choose(ServerLevel level, Zombie flanker, HuntBlackboard board) {
        Vec3 player = board.position();
        Vec3 heading = board.heading();
        Vec3 pressure = board.pressureBearing();
        Vec3 eye = board.eyePosition();
        Vec3 look = board.look();

        int radius = SkullConfig.postSearchRadius;
        Post best = null;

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
                Post post = score(level, flanker, board, ground, player, heading, pressure, eye, look);
                if (post != null && (best == null || post.score() > best.score())) {
                    best = post;
                }
            }
        }
        return best;
    }

    private static Post score(ServerLevel level, Zombie flanker, HuntBlackboard board,
                              BlockPos pos, Vec3 player, Vec3 heading, Vec3 pressure,
                              Vec3 eye, Vec3 look) {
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
        double concealment = visible(level, eye, look, centre, flanker) ? 0.0D : 1.0D;

        // A place that is hard to walk past without meeting whatever is standing in it.
        int openSides = openSides(level, pos);
        boolean choke = openSides <= 2;
        double chokeValue = Math.max(0.0D, (4 - openSides) / 3.0D);

        // Somewhere they keep coming back to.
        double revisit = Math.min(1.0D, board.revisitWeight(centre) / SkullConfig.revisitFullWeight);

        // A side nothing else is threatening from.
        double complement = pressure.lengthSqr() < 1.0E-4D ? 0.0D
                : Math.max(0.0D, -bearing.dot(pressure));

        double travel = flanker.position().distanceTo(centre);
        double claimed = board.isTaken(HuntBlackboard.cellOf(centre), flanker.getUUID())
                ? SkullConfig.postClaimedPenalty : 0.0D;

        double score = SkullConfig.postInterceptWeight * intercept
                + SkullConfig.postConcealmentWeight * concealment
                + SkullConfig.postChokeWeight * chokeValue
                + SkullConfig.postRevisitWeight * revisit
                + SkullConfig.postComplementWeight * complement
                - SkullConfig.postTravelWeight * travel
                - claimed;

        return new Post(pos, score, choke);
    }

    /** In the player's forward cone and with nothing solid in the way. */
    public static boolean visible(ServerLevel level, Vec3 eye, Vec3 look, Vec3 point, Zombie viewer) {
        Vec3 toPoint = point.subtract(eye);
        double distance = toPoint.length();
        if (distance < 1.0E-3D) {
            return true;
        }
        if (distance > SkullConfig.playerSightRange) {
            return false;
        }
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
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos side = pos.relative(direction);
            if (!level.getBlockState(side).blocksMotion()
                    && !level.getBlockState(side.above()).blocksMotion()) {
                open++;
            }
        }
        return open;
    }

    /** @return a spot in this column the mob could actually stand, or null. */
    private static BlockPos standableNear(ServerLevel level, int x, int y, int z) {
        for (int offset = 0; offset <= VERTICAL_REACH; offset++) {
            for (int sign = 1; sign >= -1; sign -= 2) {
                int cy = y + offset * sign;
                BlockPos pos = new BlockPos(x, cy, z);
                if (level.getBlockState(pos.below()).blocksMotion()
                        && !level.getBlockState(pos).blocksMotion()
                        && !level.getBlockState(pos.above()).blocksMotion()) {
                    return pos;
                }
                if (offset == 0) {
                    break;
                }
            }
        }
        return null;
    }
}
