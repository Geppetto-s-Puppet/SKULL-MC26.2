package dev.skull.command;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.skull.SkullConfig;
import dev.skull.goal.FlankerGoal;
import dev.skull.variant.SkullVariant;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.Locale;

/** {@code /skull spawn}, {@code /skull debug}, {@code /skull course} and {@code /skull gpu}. */
public final class SkullCommand {

    /**
     * A zombie's breed comes from its UUID, so the only way to order a specific one is to
     * keep creating them until the right sort turns up. At worst a few hundred throwaway
     * objects, which is nothing next to being able to test a breed on demand.
     */
    private static final int MAX_DRAWS = 4000;

    /** Everything the mod can put in the world, zombie breeds and the rest alike. */
    private static final java.util.List<String> KINDS = java.util.List.of(
            "runner", "climber", "flanker", "dragger", "hound", "leech");

    private SkullCommand() {
    }

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) ->
                dispatcher.register(Commands.literal("skull")
                        // Permission levels are a PermissionCheck against the
                        // source's set now, not an integer comparison.
                        .requires(source -> Commands.LEVEL_GAMEMASTERS.check(source.permissions()))
                        .then(Commands.literal("spawn")
                                .then(Commands.argument("variant", StringArgumentType.word())
                                        .suggests((context, builder) ->
                                                SharedSuggestionProvider.suggest(KINDS, builder))
                                        .executes(context -> spawn(context, 1))
                                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 64))
                                                .executes(context -> spawn(context,
                                                        IntegerArgumentType.getInteger(context, "count"))))))
                        .then(Commands.literal("debug")
                                .executes(SkullCommand::debug))
                        .then(Commands.literal("course")
                                .executes(SkullCommand::course))
                        .then(Commands.literal("gpu")
                                .executes(SkullCommand::gpuStatus)
                                .then(Commands.argument("on", BoolArgumentType.bool())
                                        .executes(context -> gpuSet(context,
                                                BoolArgumentType.getBool(context, "on")))))));
    }

    /**
     * {@code /skull gpu <true|false>}: which pathfinder the mod's mobs use.
     *
     * <p>False is not a degraded mode. It is the CPU implementation this mod was built on,
     * still the reference the GPU one is judged against, and still what runs for anything
     * the field declines -- close-range searches, Climbers, Flankers, mobs outside every
     * box. Switching is immediate in both directions and nothing needs a restart: turning it
     * off drops the fields, and the next path any mob asks for comes from A* again.
     */
    private static int gpuSet(CommandContext<CommandSourceStack> context, boolean on) {
        CommandSourceStack source = context.getSource();
        if (on && !dev.skull.gpu.FlowSolver.ready()) {
            source.sendFailure(Component.literal(
                    "SKULL: GPU unavailable -- " + dev.skull.gpu.FlowSolver.status()
                            + ". Staying on CPU."));
            return 0;
        }
        SkullConfig.gpu = on;
        if (!on) {
            dev.skull.gpu.SwarmFields.clear();
        }
        source.sendSuccess(() -> Component.literal(on
                ? "SKULL pathfinding: GPU flow field on " + dev.skull.gpu.FlowSolver.device()
                        + " (close range and specialists stay on A*)"
                : "SKULL pathfinding: CPU A*, every mob"), true);
        return 1;
    }

    /** Says which mode is live and, if the GPU is, what it has been doing. */
    private static int gpuStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        boolean on = SkullConfig.gpu;
        source.sendSystemMessage(Component.literal(
                "SKULL pathfinding: " + (on ? "GPU flow field" : "CPU A*")));
        source.sendSystemMessage(Component.literal(
                "  device: " + (dev.skull.gpu.FlowSolver.ready()
                        ? dev.skull.gpu.FlowSolver.device()
                        : "unavailable -- " + dev.skull.gpu.FlowSolver.status())));
        if (on) {
            for (String line : dev.skull.gpu.SwarmFields.report()) {
                source.sendSystemMessage(Component.literal("  " + line));
            }
        }
        return 1;
    }

    /**
     * Builds the climbing course in front of whoever ran it, and says where its two ends
     * are. Watching a Climber attempt it is the only way to judge the half of this that a
     * path search cannot answer -- whether the route it found is one the body can follow.
     */
    private static int course(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerLevel level = source.getLevel();
        Vec3 at = source.getPosition();
        net.minecraft.core.BlockPos origin = net.minecraft.core.BlockPos.containing(
                at.x + 4.0D, at.y - 1.0D, at.z + 4.0D);

        dev.skull.debug.Gauntlet.Course built = dev.skull.debug.Gauntlet.build(level, origin);
        source.sendSuccess(() -> Component.literal(
                "SKULL course built. start " + built.start().toShortString()
                        + "  goal " + built.goal().toShortString()
                        + "  -- stand on the start, /skull spawn climber, then get onto the goal"),
                false);
        return 1;
    }

    private static int spawn(CommandContext<CommandSourceStack> context, int count) {
        CommandSourceStack source = context.getSource();
        String name = StringArgumentType.getString(context, "variant").toLowerCase(Locale.ROOT);
        ServerLevel level = source.getLevel();
        Vec3 at = source.getPosition();

        int spawned = switch (name) {
            case "hound" -> spawnHounds(level, at, source, count);
            case "leech" -> spawnLeeches(level, at, source, count);
            default -> spawnZombies(level, at, source, name, count);
        };
        if (spawned < 0) {
            return 0;
        }
        int total = spawned;
        source.sendSuccess(() -> Component.literal(
                "Spawned " + total + " " + name + (total == 1 ? "" : "s")), true);
        return total;
    }

    private static int spawnZombies(ServerLevel level, Vec3 at, CommandSourceStack source,
                                    String name, int count) {
        SkullVariant wanted;
        try {
            wanted = SkullVariant.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            source.sendFailure(Component.literal("Unknown kind: " + name
                    + " (try " + String.join(", ", KINDS) + ")"));
            return -1;
        }
        int spawned = 0;
        for (int i = 0; i < count; i++) {
            Zombie zombie = draw(level, wanted);
            if (zombie == null) {
                break;
            }
            zombie.snapTo(at.x, at.y, at.z, source.getRotation().y, 0.0F);
            zombie.finalizeSpawn(level, level.getCurrentDifficultyAt(zombie.blockPosition()),
                    EntitySpawnReason.COMMAND, null);
            level.addFreshEntity(zombie);
            spawned++;
        }
        return spawned;
    }

    private static int spawnHounds(ServerLevel level, Vec3 at, CommandSourceStack source, int count) {
        int spawned = 0;
        for (int i = 0; i < count; i++) {
            var hound = EntityTypes.WOLF.create(level, EntitySpawnReason.COMMAND);
            if (hound == null) {
                break;
            }
            hound.snapTo(at.x, at.y, at.z, source.getRotation().y, 0.0F);
            hound.finalizeSpawn(level, level.getCurrentDifficultyAt(hound.blockPosition()),
                    EntitySpawnReason.COMMAND, null);
            dev.skull.hound.HoundSetup.applyStats(hound, level);
            level.addFreshEntity(hound);
            spawned++;
        }
        return spawned;
    }

    private static int spawnLeeches(ServerLevel level, Vec3 at, CommandSourceStack source, int count) {
        int spawned = 0;
        for (int i = 0; i < count; i++) {
            var leech = EntityTypes.DROWNED.create(level, EntitySpawnReason.COMMAND);
            if (leech == null) {
                break;
            }
            leech.snapTo(at.x, at.y, at.z, source.getRotation().y, 0.0F);
            dev.skull.leech.LeechSetup.applyStats(leech);
            level.addFreshEntity(leech);
            spawned++;
        }
        return spawned;
    }

    private static Zombie draw(ServerLevel level, SkullVariant wanted) {
        for (int attempt = 0; attempt < MAX_DRAWS; attempt++) {
            Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
            if (zombie == null) {
                return null;
            }
            if (SkullVariant.of(zombie) == wanted) {
                return zombie;
            }
            zombie.discard();
        }
        return null;
    }

    /** Reports what the Flankers within sight are actually doing. */
    private static int debug(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerLevel level = source.getLevel();
        AABB box = AABB.ofSize(source.getPosition(), 96.0D, 64.0D, 96.0D);

        int found = 0;
        for (Zombie zombie : level.getEntitiesOfClass(Zombie.class, box, Zombie::isAlive)) {
            if (!SkullVariant.of(zombie).flanks()) {
                continue;
            }
            String stance = zombie.getGoalSelector().getAvailableGoals().stream()
                    .map(wrapped -> wrapped.getGoal())
                    .filter(FlankerGoal.class::isInstance)
                    .map(goal -> ((FlankerGoal) goal).describe())
                    .findFirst()
                    .orElse("no brain");
            int distance = (int) Math.round(zombie.position().distanceTo(source.getPosition()));
            found++;
            source.sendSystemMessage(Component.literal(
                    "FLANKER " + distance + "m  " + stance));
        }
        for (net.minecraft.world.entity.animal.wolf.Wolf wolf
                : level.getEntitiesOfClass(net.minecraft.world.entity.animal.wolf.Wolf.class,
                        box, w -> w.isAlive() && !w.isTame())) {
            String role = wolf.getGoalSelector().getAvailableGoals().stream()
                    .map(wrapped -> wrapped.getGoal())
                    .filter(dev.skull.goal.HoundPackGoal.class::isInstance)
                    .map(goal -> ((dev.skull.goal.HoundPackGoal) goal).describe())
                    .findFirst()
                    .orElse("no brain");
            int distance = (int) Math.round(wolf.position().distanceTo(source.getPosition()));
            found++;
            source.sendSystemMessage(Component.literal("HOUND " + distance + "m  " + role));
        }
        if (found == 0) {
            source.sendSystemMessage(Component.literal("Nothing of ours nearby."));
        }
        return found;
    }
}
