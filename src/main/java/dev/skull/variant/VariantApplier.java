package dev.skull.variant;

import dev.skull.SkullConfig;
import dev.skull.mixin.MobSelectorAccessor;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ServerLevelAccessor;

/**
 * Rolls a variant's stats onto a freshly spawned zombie and gives it its head.
 *
 * <p>Split in two on purpose. Stats are rolled once, at spawn, and then saved with the
 * entity. Behaviour is not saved: goals are rebuilt by the constructor every time a zombie
 * is read back off disk, so anything installed at spawn is gone the next time the chunk
 * loads. Applying it on load instead of on spawn covers both cases, since a freshly spawned
 * entity is also a loaded one.
 */
public final class VariantApplier {

    private VariantApplier() {
    }

    /** Everything that is rolled once and then saved with the entity. */
    public static void applyStats(Zombie zombie, ServerLevelAccessor level) {
        if (zombie instanceof net.minecraft.world.entity.monster.zombie.Drowned) {
            // Drowned are Leeches and get their own treatment entirely.
            return;
        }
        RandomSource random = zombie.getRandom();
        SkullVariant variant = SkullVariant.of(zombie);

        setBase(zombie, Attributes.FOLLOW_RANGE, variant.rollFollowRange(random));
        setBase(zombie, Attributes.MOVEMENT_SPEED, variant.rollSpeedAttribute(zombie, random));
        setBase(zombie, Attributes.ATTACK_DAMAGE, variant.barehandedDamage());

        double health = variant.rollHealth(random);
        setBase(zombie, Attributes.MAX_HEALTH, health);
        zombie.setHealth((float) health);

        if (variant == SkullVariant.CLIMBER && Boldness.hasStrength(zombie)) {
            // Infinite, and deliberately invisible: no particles, no icon, no ambient haze.
            zombie.addEffect(new MobEffectInstance(MobEffects.STRENGTH,
                    MobEffectInstance.INFINITE_DURATION, 0, false, false, false));
        }

        if (variant.longReach()) {
            setBase(zombie, Attributes.ENTITY_INTERACTION_RANGE, SkullConfig.flankerInteractionRange);
        }

        equipHead(zombie, variant);
        // The squid is deliberately not fitted here. finalizeSpawn runs before the zombie
        // is in the world, and mounting something that does not exist yet is asking for a
        // half-formed link. EntityWatch does it on load, which is after.
    }

    /** Everything that has to be rebuilt every time the entity comes back into the world. */
    public static void applyBehaviour(Zombie zombie) {
        if (!SkullConfig.enabled || !SkullConfig.variants) {
            return;
        }
        if (zombie instanceof net.minecraft.world.entity.monster.zombie.Drowned) {
            return;
        }
        SkullVariant variant = SkullVariant.of(zombie);

        // Silence is a property of the breed rather than of what it is doing, so it is set
        // here where it is reapplied on every load -- which also catches the Stalkers that
        // were already in a world before this existed. It saves with the entity either way.
        // Nothing else is touched: a zombie that was silenced by whoever summoned it stays
        // that way, because only Stalkers are ever spoken to.
        if (variant.stalks()) {
            zombie.setSilent(SkullConfig.stalkerSilent);
        }

        // Vanilla targeting is a stack of independent goals that each grab whatever they
        // were told to hate, in no particular order, and hold it for as long as it stays
        // alive. Ranked preference has to be decided in one place, so it replaces the lot;
        // leaving even a retaliation goal in would let a stray hit outrank a player.
        ((MobSelectorAccessor) zombie).skull$targetSelector().removeAllGoals(goal -> true);

        zombie.getGoalSelector().removeAllGoals(goal -> goal instanceof dev.skull.goal.RetargetGoal
                || goal instanceof dev.skull.goal.FlankerGoal
                || goal instanceof dev.skull.goal.StalkerGoal
                || goal instanceof dev.skull.goal.BreachGoal
                || goal instanceof dev.skull.goal.LastSeenGoal
                || goal instanceof dev.skull.goal.DragGoal
                || goal instanceof dev.skull.goal.DragRetreatGoal);

        if (variant.flanks()) {
            // Priority 2 puts it above wandering but below the melee attack, so closing in
            // always wins over scheming once the player is actually within reach.
            zombie.getGoalSelector().addGoal(2, new dev.skull.goal.FlankerGoal(zombie));
        }

        dev.skull.goal.RetargetGoal retarget = new dev.skull.goal.RetargetGoal(
                zombie, zombie.getAttributeValue(Attributes.FOLLOW_RANGE));
        zombie.getGoalSelector().addGoal(0, retarget);

        // Searching the last known position is the Climber's trait and nobody else's. It
        // is the breed whose method routinely ends somewhere the chase cannot continue
        // from -- a roof, a ceiling, the far side of a shaft -- so it is the one that keeps
        // losing people. A Runner that loses you has simply lost you. A Flanker never needs
        // it: knowing where you have been is the whole of what a Flanker is.
        if (variant.climbs()) {
            // Below the attack goal at 2 and above wandering at 6: only worth doing when
            // there is nothing left to chase.
            zombie.getGoalSelector().addGoal(4,
                    new dev.skull.goal.LastSeenGoal(zombie, retarget.quarry()));
        }

        if (variant.stalks()) {
            // No flags and nothing to do with movement: it only decides whether the creature
            // can be seen. Priority is irrelevant for a goal that never competes, so it sits
            // at the top where it is obvious.
            zombie.getGoalSelector().addGoal(0, new dev.skull.goal.StalkerGoal(zombie));
        }

        if (variant.drags()) {
            // The line itself carries no goal flags, so it runs alongside whatever the body
            // is doing. The retreat does carry MOVE, and sits above the melee goal, so that
            // once a hook is in the body stops closing and starts winching instead.
            dev.skull.goal.DragGoal line = new dev.skull.goal.DragGoal(zombie);
            zombie.getGoalSelector().addGoal(3, line);
            zombie.getGoalSelector().addGoal(1, new dev.skull.goal.DragRetreatGoal(zombie, line));
        }

        enableDoorBreaking(zombie);
    }

    private static void setBase(Zombie zombie, Holder<Attribute> attribute, double value) {
        AttributeInstance instance = zombie.getAttribute(attribute);
        if (instance != null) {
            instance.setBaseValue(value);
        }
    }

    /**
     * The breed head, cursed so it can neither be taken off the zombie nor picked up from
     * its corpse. A Stalker takes its own off and puts it back on for the rest of its life,
     * so the fitting lives on {@link VariantHead} where both callers can share it.
     */
    private static void equipHead(Zombie zombie, SkullVariant variant) {
        VariantHead.equip(zombie, variant);
    }

    /**
     * Lets a zombie go through what is in its way.
     *
     * <p>Vanilla's own goal is not used at all any more. It only ever knew about wooden
     * doors, only on Hard, and having it alongside {@link dev.skull.goal.BreachGoal} would
     * mean two goals hammering the same door on different timers and each cancelling the
     * other's progress overlay. One thing decides what gets broken.
     */
    private static void enableDoorBreaking(Zombie zombie) {
        if (!SkullConfig.breakDoors) {
            return;
        }
        zombie.setCanBreakDoors(false);
        zombie.getGoalSelector().addGoal(1, new dev.skull.goal.BreachGoal(zombie));
        if (zombie.getNavigation() instanceof GroundPathNavigation ground) {
            ground.setCanOpenDoors(false);
        }
    }

    private static Holder<Enchantment> enchantment(Zombie zombie,
                                                   net.minecraft.resources.ResourceKey<Enchantment> key) {
        return zombie.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
    }
}
