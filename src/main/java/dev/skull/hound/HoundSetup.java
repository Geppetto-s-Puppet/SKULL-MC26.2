package dev.skull.hound;

import dev.skull.SkullConfig;
import dev.skull.goal.HoundPackGoal;
import dev.skull.mixin.MobSelectorAccessor;
import dev.skull.mixin.WolfInvoker;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.animal.wolf.WolfVariant;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ServerLevelAccessor;

import java.util.EnumSet;

/** Turns an ordinary wolf into a Hound. */
public final class HoundSetup {

    private HoundSetup() {
    }

    public static boolean isHound(Wolf wolf) {
        return SkullConfig.enabled && SkullConfig.houndsReplaceWolves && !wolf.isTame();
    }

    public static void apply(Wolf wolf, ServerLevelAccessor level) {
        if (!isHound(wolf)) {
            return;
        }
        RandomSource random = wolf.getRandom();

        wolf.setTame(false, false);
        randomiseCoat(wolf, level, random);

        double health = SkullConfig.houndMinHealth
                + random.nextDouble() * (SkullConfig.houndMaxHealth - SkullConfig.houndMinHealth);
        setBase(wolf, Attributes.MAX_HEALTH, health);
        wolf.setHealth((float) health);

        setBase(wolf, Attributes.ATTACK_DAMAGE, SkullConfig.houndAttackDamage);
        setBase(wolf, Attributes.FOLLOW_RANGE, SkullConfig.houndMinFollowRange
                + random.nextDouble() * (SkullConfig.houndMaxFollowRange - SkullConfig.houndMinFollowRange));
        setBase(wolf, Attributes.MOVEMENT_SPEED, SkullConfig.houndMinSpeed
                + random.nextDouble() * (SkullConfig.houndMaxSpeed - SkullConfig.houndMinSpeed));
        // Flowing over a one-block step without stopping is what makes a pack hard to
        // shake by building: a fence or a raised lip no longer buys any time.
        setBase(wolf, Attributes.STEP_HEIGHT, SkullConfig.houndStepHeight);

        rebuildBrain(wolf);
    }

    /** Coats are drawn at random rather than by biome, so a pack is visibly mongrel. */
    private static void randomiseCoat(Wolf wolf, ServerLevelAccessor level, RandomSource random) {
        level.registryAccess().lookupOrThrow(Registries.WOLF_VARIANT).getRandom(random)
                .ifPresent(variant -> ((WolfInvoker) wolf).skull$setVariant((Holder<WolfVariant>) variant));
    }

    /**
     * A wolf's own behaviour is all about its owner: following, begging, sitting, avoiding
     * things it should not fight. None of it applies. The brain is replaced outright with
     * the hunt.
     */
    private static void rebuildBrain(Wolf wolf) {
        wolf.getGoalSelector().removeAllGoals(goal -> true);
        ((MobSelectorAccessor) wolf).skull$targetSelector().removeAllGoals(goal -> true);

        wolf.getGoalSelector().addGoal(0, new FloatGoal(wolf));
        wolf.getGoalSelector().addGoal(1, new HoundAwareness(wolf));
        // Nothing else may hold MOVE. A melee goal at any usable priority outranks the
        // pack goal, seizes movement and walks the Hound straight at the player, which is
        // exactly the head-on charge the formation exists to avoid. The pack goal bites
        // for itself instead.
        wolf.getGoalSelector().addGoal(2, new HoundPackGoal(wolf));
        wolf.getGoalSelector().addGoal(8, new LookAtPlayerGoal(wolf, Player.class, 12.0F));
    }

    private static void setBase(Wolf wolf, Holder<Attribute> attribute, double value) {
        AttributeInstance instance = wolf.getAttribute(attribute);
        if (instance != null) {
            instance.setBaseValue(value);
        }
    }

    /**
     * Always angry, and aware from much further off than anything else in the mod. A Hound
     * does not need to see you to know roughly where you are.
     */
    private static final class HoundAwareness extends Goal {

        private final Wolf mob;

        private HoundAwareness(Wolf mob) {
            this.mob = mob;
            setFlags(EnumSet.noneOf(Flag.class));
        }

        @Override
        public boolean canUse() {
            return SkullConfig.enabled;
        }

        @Override
        public boolean canContinueToUse() {
            return true;
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        @Override
        public void tick() {
            LivingEntity current = this.mob.getTarget();
            if (current instanceof Player held && held.isAlive() && !held.isSpectator()
                    && this.mob.distanceTo(held) <= SkullConfig.houndMaxFollowRange) {
                return;
            }
            Player nearest = this.mob.level().getNearestPlayer(this.mob,
                    SkullConfig.houndMaxFollowRange);
            if (nearest != null && nearest.isAlive() && !nearest.isSpectator()) {
                this.mob.setTarget(nearest);
            }
        }
    }
}
