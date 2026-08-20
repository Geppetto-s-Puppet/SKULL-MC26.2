package dev.skull.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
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

/** {@code /skull spawn <variant> [count]} and {@code /skull debug}. */
public final class SkullCommand {

    /**
     * A zombie's breed comes from its UUID, so the only way to order a specific one is to
     * keep creating them until the right sort turns up. At worst a few hundred throwaway
     * objects, which is nothing next to being able to test a breed on demand.
     */
    private static final int MAX_DRAWS = 4000;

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
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                                Arrays.stream(SkullVariant.values())
                                                        .map(v -> v.name().toLowerCase(Locale.ROOT)),
                                                builder))
                                        .executes(context -> spawn(context, 1))
                                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 64))
                                                .executes(context -> spawn(context,
                                                        IntegerArgumentType.getInteger(context, "count"))))))
                        .then(Commands.literal("debug")
                                .executes(SkullCommand::debug))));
    }

    private static int spawn(CommandContext<CommandSourceStack> context, int count) {
        CommandSourceStack source = context.getSource();
        String name = StringArgumentType.getString(context, "variant");
        SkullVariant wanted;
        try {
            wanted = SkullVariant.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            source.sendFailure(Component.literal("Unknown variant: " + name));
            return 0;
        }

        ServerLevel level = source.getLevel();
        Vec3 at = source.getPosition();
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

        int total = spawned;
        source.sendSuccess(() -> Component.literal(
                "Spawned " + total + " " + wanted.name().toLowerCase(Locale.ROOT)
                        + (total == 1 ? "" : "s")), true);
        return total;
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
