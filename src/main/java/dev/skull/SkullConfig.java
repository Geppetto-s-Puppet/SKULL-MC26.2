package dev.skull;

/** Runtime switches. Kept mutable so behaviour can be toggled without a restart. */
public final class SkullConfig {
    private SkullConfig() {
    }

    /** Master switch: replaces zombie navigation with SKULL's. */
    public static volatile boolean enabled = true;

    /** Adds gap-jump edges to the navigation graph. */
    public static volatile boolean jumpEdges = true;

    /** Base cost charged per block of horizontal jump distance. */
    public static volatile float jumpCostBase = 1.0F;

    /** Extra cost per block of drop, so zombies prefer flat landings. */
    public static volatile float fallCostPerBlock = 0.5F;

    /** Rolls SKULL variant stats onto spawning zombies. */
    public static volatile boolean variants = true;

    /**
     * The MOVEMENT_SPEED attribute that moves a mob as fast as a sprinting player
     * (5.612 blocks/s). Measured in game: 0.23 gave 2.33 b/s and 0.35 gave ~4.37 b/s, so
     * this is extrapolated from that slope. The attribute is NOT linear in speed and it is
     * not comparable to the player's 0.1, so treat this as an approximation.
     */
    public static volatile double playerSprintSpeedAttribute = 0.42D;

    /** MOVEMENT_SPEED of an ordinary vanilla zombie, the reference Climber speed is built on. */
    public static volatile double vanillaZombieSpeedAttribute = 0.23D;

    /** Lets Climbers walk up any solid wall, the way a spider does. */
    public static volatile boolean climberWallClimb = true;

    /** Share of normal fall damage a Runner takes. Climbers ignore it outright. */
    public static volatile float runnerFallDamageScale = 0.2F;

    /**
     * Lets blows from zombies bypass the post-hit invulnerability window, so being
     * surrounded actually costs what it looks like it should.
     */
    public static volatile boolean zombieHitsIgnoreInvulnerability = true;

    /** Lets Climbers ignore fall damage entirely. */
    public static volatile boolean climberFallImmunity = true;

    /**
     * Per-individual cost bias, in path cost units. Zero makes every zombie walk the same
     * line; too much makes them wander. Around half a block of cost is enough to split a
     * crowd across parallel routes without anyone taking an absurd one.
     */
    public static volatile double routeJitter = 0.6D;

    /**
     * Floor on the A* node budget. Vanilla sizes this from the follow range at the moment
     * the navigation object is built, which is before spawn finishes, and the jump and
     * climb edges make the search fan out much faster than vanilla assumes.
     */
    public static volatile int minVisitedNodes = 1500;

    /** Ticks a zombie waits after a jump attempt before trying another. */
    public static volatile int jumpCooldownTicks = 12;

    /** Failed attempts at one take-off before the zombie gives up and re-plans. */
    public static volatile int jumpAttemptLimit = 3;

    /** Ticks a zombie stops attempting jumps for after giving up on one. */
    public static volatile int jumpBanTicks = 80;

    /** Lets a Climber cross a ceiling to reach a point directly above its quarry. */
    public static volatile boolean climberCeilingCrawl = true;

    /** Cost per block of travel along a ceiling or across a face. */
    public static volatile double ceilingCostPerBlock = 1.6D;

    /** Cost charged per block climbed, so climbers still prefer walking where they can. */
    public static volatile double climbCostPerBlock = 0.6D;

    /**
     * Drop below which the Climber lets go instead of lowering itself. A Climber takes no
     * fall damage, so past this it is simply faster to fall.
     */
    public static volatile double clingReleaseDrop = 2.5D;

    /**
     * Blocks per tick a Climber moves while holding on, in any direction.
     *
     * <p>A clinging Climber is steered directly rather than through the vanilla climbing
     * machinery, because that machinery cannot express what a climber does. It supplies a
     * fixed upward speed and nothing else: horizontal control while airborne is 0.02 a
     * tick, and {@code handleOnClimbable} then clamps sideways movement to 0.15 and the
     * fall to 0.15. Coming out from under an overhang -- moving outwards, away from the
     * only thing being held -- is not slow under those rules, it is unavailable.
     */
    public static volatile double climbSpeed = 0.135D;

    /** Degrees a Climber turns per tick while on a wall. */
    public static volatile float climbTurnRate = 20.0F;

    /** Blocks a Climber will plan to drop straight off a wall or ceiling in one edge. */
    public static volatile int clingDropHeight = 24;

    /**
     * Ticks a Climber may hang without reaching the next waypoint before it lets go and
     * re-plans. Ordinary stuck detection is switched off while clinging -- going straight
     * up covers no horizontal ground and trips it immediately -- so this is the only thing
     * standing between a wedged Climber and hanging there for the rest of the night.
     */
    public static volatile int clingStallTicks = 70;

    /** Cost of a deliberate drop off a wall, per edge rather than per block: it is free. */
    public static volatile double clingDropCost = 1.0D;

    /**
     * Fall distance a Climber pretends it can survive, which is what lets the vanilla
     * evaluator hand it the long drop edges it can genuinely take.
     */
    public static volatile int climberMaxFallDistance = 64;

    // --- Flanker ---------------------------------------------------------------

    // --- targeting --------------------------------------------------------------

    /** Ticks between re-checking who the nearest victim is. */
    public static volatile int retargetInterval = 60;

    /** A new candidate must be this much nearer before a mob switches, to stop dithering. */
    public static volatile double retargetSwitchMargin = 0.55D;

    /**
     * How far a creature looks for a victim that is not a player. Deliberately far shorter
     * than the follow range: a player is found with a cheap nearest-player query, while
     * villagers and livestock need a box sweep, and a 160 block box is a tick eater.
     */
    public static volatile double secondaryTargetRange = 28.0D;

    /**
     * How close a player has to be to settle it outright, whatever else is standing there.
     *
     * <p>Inside this, the horde wants you and nothing else, and it costs nothing to decide:
     * no lookup of what else is around happens at all. Which is also the hot path -- during
     * a siege every creature in the horde is inside this radius of somebody.
     */
    public static volatile double playerOutranksWithin = 16.0D;

    /**
     * How many times nearer than the player a villager has to be before the horde turns
     * aside for it. Three, so a player twenty blocks off keeps a zombie that is standing on
     * top of a villager, and a player eighty blocks off does not.
     *
     * <p>This is the number that decides whether a village is ever actually attacked.
     * Preference used to be absolute: a player anywhere in the follow range -- which is
     * between thirty-two and a hundred and twenty blocks depending on the breed, through
     * walls, with no line of sight needed -- outranked a villager standing next to the
     * creature. With one player online that is every zombie in the world, so nothing ever
     * touched a villager, a golem or an animal while anybody was logged in.
     */
    public static volatile double villagerPreference = 3.0D;

    /** The same for golems. Between the villagers they guard and the livestock. */
    public static volatile double guardPreference = 4.0D;

    /** And for livestock: five times nearer, or the horde walks past the cow. */
    public static volatile double friendlyPreference = 5.0D;

    /** Hunts villagers when no player is in reach. */
    public static volatile boolean targetVillagers = true;

    /** Hunts livestock and other friendly mobs when neither a player nor a villager is. */
    public static volatile boolean targetFriendlyMobs = true;

    /**
     * How far past its follow range a creature will hold on to a victim before giving up
     * on it. Nothing in vanilla drops the target once the vanilla target goals are gone,
     * so without this a zombie chases the same person across the world for ever.
     */
    public static volatile double targetDropRangeSlack = 1.15D;

    // --- last known position ------------------------------------------------------

    /**
     * Sends a Climber that has lost its victim to the place it last had them. Climbers
     * only: the other breeds are meant to differ on exactly this point.
     */
    public static volatile boolean quarrySearch = true;

    /**
     * Requires line of sight before the position is worth remembering. Off by default: a
     * SKULL creature knows where you are within its follow range whether or not it can see
     * you, and turning this on makes Climbers hunt by sight instead.
     */
    public static volatile boolean quarryRequiresSight = false;

    /** Ticks a remembered position stays worth walking to. One minute. */
    public static volatile int quarryMemoryTicks = 1200;

    /** Ticks spent trying to reach it before the trail is called cold. */
    public static volatile int quarryPatienceTicks = 600;

    /** Ticks between re-issuing the move order while searching. */
    public static volatile int quarryRepathTicks = 20;

    /** How near counts as having got there. */
    public static volatile double quarryArriveRange = 2.0D;

    public static volatile double quarrySearchSpeed = 1.0D;

    // --- drops ------------------------------------------------------------------

    /** SKULL creatures drop no rotten flesh. Equipment and rare drops are untouched. */
    public static volatile boolean suppressFleshDrops = true;

    /** SKULL creatures give no experience. */
    public static volatile boolean suppressExperience = true;

    // --- Leech ------------------------------------------------------------------

    public static volatile boolean leechEnabled = true;
    public static volatile double leechMinScale = 0.3D;
    public static volatile double leechMaxScale = 0.5D;

    /** Health, in half-hearts: 3 to 6 hearts. */
    public static volatile double leechMinHealth = 6.0D;
    public static volatile double leechMaxHealth = 12.0D;

    /** Half a heart a bite. The horror is that it does not stop, not that it hits hard. */
    public static volatile double leechAttackDamage = 1.0D;

    public static volatile double leechSpeed = 1.1D;
    public static volatile double leechFollowRange = 64.0D;
    public static volatile double leechChaseSpeed = 2.2D;
    public static volatile int leechBiteCooldown = 16;
    public static volatile int leechRepathTicks = 5;

    /**
     * A Leech out of water is a fish out of water. This scales its movement speed on land
     * only; the attribute is restored the moment it is swimming again, so the chase across
     * open water is untouched.
     */
    public static volatile double leechLandSpeedScale = 0.25D;
    public static volatile double leechBeachedSpeed = 0.6D;
    public static volatile int leechBeachedRepathTicks = 30;

    /** How far a stranded Leech will look for water to get back into. */
    public static volatile int leechWaterSearchRadius = 16;

    /**
     * Share of fish that come up a Leech. Fish shoal, and there are a great many of them in
     * open water, so replacing every one of them buries the coast in Leeches.
     */
    public static volatile double leechFromFishChance = 0.14D;

    /** No new Leech appears if this many are already within the radius below. */
    public static volatile int leechAreaCap = 5;
    public static volatile double leechCapRadius = 24.0D;

    /**
     * Removes salmon and cod that do not become Leeches, rather than leaving them swimming.
     * The water is meant to hold Leeches and nothing else; an ordinary fish in it is the
     * visible remains of a roll the player never saw.
     */
    public static volatile boolean removeVanillaFish = true;

    // --- Hound -----------------------------------------------------------------

    /** Turns every untamed wolf into a Hound. */
    public static volatile boolean houndsReplaceWolves = true;

    /** Enables the pack hunt; off leaves them as plain angry wolves. */
    public static volatile boolean houndPack = true;

    /**
     * Chance a zombie that would have spawned naturally comes up a Hound instead. Set to
     * roughly seven tenths of the Flanker share.
     */
    public static volatile double houndInsteadOfZombieChance = 0.064D;

    public static volatile double houndMinHealth = 1.0D;
    public static volatile double houndMaxHealth = 6.0D;
    public static volatile double houndAttackDamage = 2.0D;
    public static volatile double houndMinFollowRange = 96.0D;
    public static volatile double houndMaxFollowRange = 160.0D;
    public static volatile double houndMinSpeed = 0.38D;
    public static volatile double houndMaxSpeed = 0.48D;

    /** Blocks a Hound flows over without breaking stride. */
    public static volatile double houndStepHeight = 1.0D;

    /** Hounds arrive together: this many at least, and at most. */
    public static volatile int houndMinPack = 3;
    public static volatile int houndMaxPack = 10;

    /** How far apart a newly arrived pack is scattered. */
    public static volatile double houndPackSpread = 6.0D;

    /**
     * Hounds are wolves, which the vanilla mob cap counts as animals rather than monsters,
     * so nothing else stops them accumulating. No new pack appears if this many are already
     * within the radius below.
     */
    public static volatile int houndAreaCap = 14;
    public static volatile double houndCapRadius = 64.0D;

    /** How far off a Hound counts another as part of this hunt. */
    public static volatile double houndPackAwareness = 24.0D;

    /** Radius of the ring the pack holds around its prey. */
    public static volatile double houndRingRadius = 7.0D;

    /** How fast the whole ring creeps round, in radians per tick. */
    public static volatile double houndOrbitSpeed = 0.02D;

    /** Ticks each member gets before the turn to go in passes to the next. */
    public static volatile int houndLungeTicks = 40;

    /** Blocks per tick above which the prey counts as running, switching the pack to a chase. */
    public static volatile double houndFleeingSpeed = 0.12D;

    /** How many of the pack are committed at once: the one going in, plus its backup. */
    public static volatile int houndCommittedCount = 2;

    /** Share of the pack that hangs back covering the escape instead of circling. */
    public static volatile double houndMarkerShare = 0.3D;

    /** Radius the markers hold, well outside the ring. */
    public static volatile double houndMarkRadius = 14.0D;

    /** How far ahead of running prey a flanker aims. */
    public static volatile double houndLeadDistance = 6.0D;

    /** Sideways offset of the cut-off point, widening for each further-out flanker. */
    public static volatile double houndFlankSpread = 3.5D;

    /** Ticks between bites. */
    public static volatile int houndBiteCooldown = 20;

    public static volatile double houndChargeSpeed = 1.35D;
    public static volatile double houndLungeSpeed = 1.45D;
    public static volatile double houndCircleSpeed = 1.15D;

    /** Ticks before the pack rotates who holds which slot. */
    public static volatile int houndShuffleTicks = 300;

    /** Ticks between re-issuing a move order, so the pack is not re-pathing every tick. */
    public static volatile int houndRepathTicks = 6;

    // --- Dragger ------------------------------------------------------------------

    public static volatile boolean draggerEnabled = true;

    /** Stops squid arriving on their own, so the only ones about are the ones on Draggers. */
    public static volatile boolean suppressSquidSpawns = true;

    /** How far a Dragger will cast. Beyond this it just walks at you like anything else. */
    public static volatile double dragCastRange = 32.0D;

    /** Ticks between casts. Ten seconds, and only while nothing is on the line already. */
    public static volatile int dragCastInterval = 200;

    /**
     * Blocks per tick the hook travels: a bow held about six tenths of the way to full,
     * which is fast enough to be hard to sidestep and slow enough that running across the
     * line beats running along it.
     */
    public static volatile double dragHookSpeed = 1.6D;

    /** How much of the victim's own motion the cast leads by. One is a perfect lead. */
    public static volatile double dragLeadFactor = 1.0D;

    /** Ticks a cast stays in the air before it is a miss. */
    public static volatile int dragFlightTicks = 40;

    /** Speed added towards the Dragger each tick while the line holds. */
    public static volatile double dragPull = 0.09D;

    /** Distance at which the line parts, the same way a rod's does. */
    public static volatile double dragSnapDistance = 28.0D;

    /** Most ink dots drawn along the line at once. */
    public static volatile int dragLineDots = 24;

    /**
     * Ticks between sweeps for tackle squid that have come loose from their Dragger.
     * A backstop for worlds saved before the pair started dying together properly, and for
     * anything else that manages to separate them; twenty seconds is often enough that
     * nobody will ever see one and rare enough to cost nothing.
     */
    public static volatile int draggerSweepInterval = 400;

    /**
     * How much of the victim's measured speed carries over between ticks when the lead is
     * worked out. Higher is steadier and slower to react; a single tick of a player's
     * movement is far too noisy to aim by on its own.
     */
    public static volatile double dragDriftSmoothing = 0.75D;

    /**
     * How much of the line the Dragger takes in by backing away reaches the victim. One
     * would be a rope with no give in it at all; rather less than that reads as a rope.
     */
    public static volatile double dragHaulShare = 0.6D;

    /** Makes a Dragger back away once the hook is in, to drag its catch into the horde. */
    public static volatile boolean dragRetreat = true;

    public static volatile double dragRetreatSpeed = 1.0D;
    public static volatile int dragRetreatRepathTicks = 10;

    /**
     * How far the retreat goes, as a share of the distance at which the line parts. Backing
     * off past that would break the very drag it is trying to make use of.
     */
    public static volatile double dragRetreatHoldShare = 0.6D;

    /**
     * Ticks of failing to find anywhere to retreat to before the Dragger gives the movement
     * back to the melee goal. Holding MOVE while achieving nothing is how it ends up stood
     * still with a line out.
     */
    public static volatile int dragRetreatBaulkTicks = 20;

    // --- spawning ---------------------------------------------------------------

    /**
     * How far from every player one of ours may be before it is sent home. Zero disables it.
     *
     * <p>A hundred and twenty-eight because that is the entity tracking range: past it a mob
     * is not sent to any client at all, so removing it is something nobody can witness. Lower
     * would turn over faster and would also mean creatures winking out in plain sight, which
     * is worse than the cost of carrying them.
     *
     * <p>Vanilla culls at the same distance and that is the point -- this is not meant to be
     * more aggressive, it is meant to be unconditional. Vanilla asks the creature first, and
     * two of the three things this mod adds were answering no: a Hound because a wolf is
     * livestock and livestock never despawns, a Leech because it had been marked permanent.
     * Both are fixed at the source; this catches whatever the next one turns out to be.
     */
    public static volatile double cullDistance = 128.0D;

    /** Ticks between culls. Not hot: it is a backstop, not a scheduler. */
    public static volatile int cullInterval = 100;

    /**
     * Most SKULL mobs allowed within {@link #localCrowdRadius} of a spawn attempt.
     *
     * <p>The one number that decides whether several people can play at once. Vanilla caps
     * hostiles globally and by loaded chunk count, which is the wrong shape twice over here:
     * the companion draws are summoned and so are not counted against it at all, and four
     * players in four places are granted four areas worth of allowance while the tick is
     * only ever spent where they actually are.
     *
     * <p>It is a ceiling on the worst place, not a reduction everywhere. Nothing thins out
     * until a spot is genuinely crowded, and each player has their own budget, so a siege at
     * one of them costs the other three nothing.
     *
     * <p>This is the <b>full moon</b> number, not the every-night one: the cap in force is
     * this scaled by {@link dev.skull.spawn.Moon#share}, which divides half of it evenly
     * across the nights before the last and then doubles for the last. On the four night
     * cycle that is 40, 80, 120 and then 240 -- the full moon is worth as much as the three
     * nights leading up to it put together, which is what makes it the one that is looked
     * forward to rather than the top of a ramp.
     */
    public static volatile int localCrowdCap = 240;

    /** Radius the crowd cap counts over. About one player render distance of trouble. */
    public static volatile double localCrowdRadius = 48.0D;

    /**
     * Share of the cap at which companion draws start thinning, rather than stopping dead.
     * A horde that arrives at full strength and then halts reads as the spawner breaking.
     */
    public static volatile double localCrowdTaper = 0.7D;

    // --- the moon -------------------------------------------------------------------

    /**
     * Whether the mod keeps its own moon at all. Off makes every night a full one: the cap
     * sits at its ceiling and breaching is never held back.
     */
    public static volatile boolean moonCycle = true;

    /**
     * Nights from one full moon to the next. Vanilla is eight, which is a week of waiting.
     *
     * <p>It is also the number the population is divided into: the moon fills by one part
     * of this each night and the crowd cap fills with it, so four days means quarters.
     */
    public static volatile int moonCycleDays = 4;

    /** Whether the crowd cap follows the moon, or simply sits at its ceiling every night. */
    public static volatile boolean moonScalesCrowdCap = true;

    /**
     * Ticks at the start of a new world during which nothing of ours turns up on its own.
     * Twenty minutes, which is exactly one Minecraft day. Zero switches the window off.
     */
    public static volatile int spawnGraceTicks = 24000;

    /**
     * Extra zombies drawn alongside each naturally spawned one, each at the chance below.
     * Two draws at a half gives twice the population on average. The companions spawn with
     * a different reason so they cannot draw companions of their own -- without that the
     * first natural spawn would recurse until the tick timed out.
     */
    public static volatile int companionDraws = 2;
    public static volatile double companionChance = 0.5D;

    // --- food ---------------------------------------------------------------------

    /** Food carries an age and goes off. */
    public static volatile boolean foodExpiry = true;

    /**
     * Ticks a portion lasts: three Minecraft days. Long enough to carry a meal to where it
     * is needed, short enough that a chest of cooked meat is not a solved food problem.
     */
    public static volatile int foodSpoilTicks = 72000;

    /** Stamps are rounded into buckets this size, so food gathered together still stacks. */
    public static volatile int foodStampBucketTicks = 7200;

    /** Ticks between inventory sweeps. */
    public static volatile int pantrySweepTicks = 20;

    /** Hunger inflicted by eating something spoiled. */
    public static volatile int spoiledHungerTicks = 600;

    // --- world rules --------------------------------------------------------------

    /** Beds stop ending the night. */
    public static volatile boolean nightCannotBeSlept = true;

    /** Nether portals stop being an exit. */
    public static volatile boolean portalsNeverTransit = true;
    public static volatile int portalDelayTicks = 2000000000;

    // --- inventory ----------------------------------------------------------------

    /** Restricts the player to the hotbar by filling the main inventory with blockers. */
    public static volatile boolean hotbarOnly = true;

    /**
     * Interaction reach for Flankers, in blocks: the survival player default.
     *
     * <p>Setting the attribute is not by itself enough. A mob's melee reach comes from
     * {@code Mob.DEFAULT_ATTACK_REACH} -- about 0.83 of a block -- and ENTITY_INTERACTION_RANGE
     * is only consulted for players, so the value written here did nothing until
     * {@code MobMeleeRangeMixin} started reading it.
     */
    public static volatile double flankerInteractionRange = 3.0D;

    /** Makes ENTITY_INTERACTION_RANGE govern melee reach for SKULL creatures. */
    public static volatile boolean attributeMeleeRange = true;

    /** Inclusive range of inventory slots to lock. 9 to 35 is the main grid; 0-8 is the belt. */
    public static volatile int lockedFirstSlot = 9;
    public static volatile int lockedLastSlot = 35;

    /** Ticks between refilling any locked slot that has come free. */
    public static volatile int hotbarLockSweepTicks = 20;

    // --- what an idle crowd costs -----------------------------------------------------

    /**
     * Ticks creatures with nothing to hunt, and nobody near them, at a reduced rate.
     *
     * <p>The single biggest lever on a server carrying a horde, and the least visible: it
     * changes nothing about how anything behaves, only how often the question is asked. See
     * {@link dev.skull.spawn.Drowse}.
     */
    public static volatile boolean drowseEnabled = true;

    /**
     * Everything within this of a player, or of anything being hunted, thinks every tick.
     *
     * <p>This is the fighting, and it has to be exact. Thirty-two blocks is comfortably
     * outside anything a creature does to a player and comfortably inside the range at which
     * a stutter would be noticeable.
     */
    public static volatile double drowseNearDistance = 32.0D;

    /** Past this, decisions are at their coarsest. Between the two they are halved. */
    public static volatile double drowseFarDistance = 64.0D;

    /**
     * Ticks between decisions in the middle band, and beyond the far one.
     *
     * <p>These can be much larger than they look, because a throttled creature keeps moving:
     * its navigation and controls still run every tick, so it follows the path it already has
     * at full resolution and only re-decides occasionally. Sixteen is eight tenths of a
     * second between decisions, which at sixty-four blocks and behind a building is not
     * something anyone can see -- what it costs is that the creature commits a little longer
     * to a plan that has gone stale.
     */
    public static volatile int drowseMidStride = 4;
    public static volatile int drowseFarStride = 16;

    // --- breaking in -----------------------------------------------------------------

    /**
     * Lets zombies break through the things players put in their way.
     *
     * <p>Glass in every colour, glass panes, every door wooden or iron, every trapdoor and
     * every fence gate. None of those is soft -- a wooden door is harder than stone -- so
     * this is not a rule about materials; it is a rule about what a barrier is for. A horde
     * that a pane of glass stops forever is a horde that can be ignored.
     */
    public static volatile boolean breachEnabled = true;

    /**
     * Confines all of that to the night of a full moon.
     *
     * <p>A horde that can be through the wall on any given night makes a base a thing you
     * rebuild every morning rather than a thing you hold, and there is no evening on which
     * the player is allowed to be somewhere other than behind it. Once every four nights,
     * announced by a moon that has been filling all week, the walls are the point again --
     * and on the other three the doors hold, so the night is about what is outside them.
     *
     * <p>This is every kind of breaking, not only the defence set: it is also what stops a
     * Stalker digging through the dirt and what shuts off the one vanilla goal that would
     * still take a block, the turtle egg.
     */
    public static volatile boolean breachOnlyOnFullMoon = true;

    /** Also lets a Stalker go through anything no harder than dirt. */
    public static volatile boolean stalkerBreachesSoftBlocks = true;

    /**
     * The softness a Stalker will dig through. Dirt is exactly 0.5, which is the intent.
     *
     * <p>Worth knowing where the line falls: sand, gravel, glass, leaves, snow, netherrack
     * and mud are all at or under it; a grass block is 0.6 and so is <em>not</em> included,
     * which surprises people. Raise it to 0.6 to take in grass and clay.
     */
    public static volatile double stalkerBreachHardness = 0.5D;

    /** Ticks of work before anything gives, plus this much again per point of hardness. */
    public static volatile int breachBaseTicks = 20;
    public static volatile int breachTicksPerHardness = 40;

    /** Ticks between swings while breaking, for the sound and the arm. */
    public static volatile int breachSwingInterval = 5;

    /** How many blocks ahead to look for something worth breaking. */
    public static volatile int breachReach = 2;

    /**
     * Ticks between looking around for something to break. Not hot on its own, but it is one
     * of the few things every mob in a horde does, so it is on a timer rather than a tick.
     */
    public static volatile int breachScanInterval = 10;

    // --- Stalker ---------------------------------------------------------------------

    /**
     * Whether Stalkers hide at all. Off leaves the breed intact and simply visible, which is
     * the setting to reach for if the invisibility is ever doing something strange -- a
     * Stalker that never cloaks is a Climber that hits harder, not a broken creature.
     */
    public static volatile boolean stalkerCloaks = true;

    /**
     * Silences the Stalker outright, in both of its states.
     *
     * <p>A creature whose whole method is arriving unannounced cannot be groaning its way
     * across the floor towards you: the idle moan is the one thing in the game that reliably
     * tells a player a zombie is in the room, and hearing it from something they cannot see
     * gives away the position that is the entire creature. It stays silent when revealed as
     * well -- there is no moment where the noise would be a warning rather than a giveaway,
     * and a Stalker that starts making sounds the instant it becomes visible would simply be
     * telling the player when it had decided to attack.
     */
    public static volatile boolean stalkerSilent = true;

    /**
     * Ticks a Stalker stays revealed after being hurt. Five seconds.
     *
     * <p>Long enough that vanishing again mid-fight is not an option, and that a player who
     * has landed a hit gets to see what they hit.
     */
    public static volatile int stalkerAssaultAfterHurt = 100;

    /**
     * How close prey has to be before a Stalker stops hiding. Five blocks.
     *
     * <p>Comfortably outside its reach, so the reveal comes fractionally before the blow
     * rather than with it. Being hit by something that was never there at all is a bug
     * report; being hit by something that appeared a moment earlier is the creature working.
     */
    public static volatile double stalkerAssaultRange = 5.0D;

    // --- afflictions --------------------------------------------------------------

    /**
     * Half a Minecraft day. Long enough that an injury shapes what is left of it, short
     * enough that it is not the whole of the next one as well.
     */
    public static volatile int afflictionTicks = 12000;

    /** A fall that hurts leaves the player slowed for half a day. */
    public static volatile boolean fallLeavesLimp = true;

    // --- durability -------------------------------------------------------------

    /** Durability spent per use, as a multiple of vanilla, for ordinary gear. */
    public static volatile int durabilityMultiplier = 7;

    /** The same for diamond and netherite: the best kit is the most fragile. */
    public static volatile int premiumDurabilityMultiplier = 77;

    /** Forces hardcore regardless of how the world was created. */
    public static volatile boolean forceHardcore = true;

    /** Forces every zombie to spawn adult. */
    public static volatile boolean noBabies = true;

    /** Ticks between blackboard updates. */
    public static volatile int blackboardInterval = 10;

    /** Master switch for the Flanker brain; off makes them ordinary zombies. */
    public static volatile boolean flankerBrain = true;

    /** Ticks of player trail kept, sampled once per blackboard tick. */
    public static volatile int trailLength = 60;

    /** Per-tick decay on the revisit heat map. */
    public static volatile float revisitDecay = 0.995F;

    /** Heat at which a place counts as somewhere the player definitely keeps returning to. */
    public static volatile float revisitFullWeight = 40.0F;

    /** Radius over which other zombies count towards the pressure bearing. */
    public static volatile double pressureRadius = 32.0D;

    /** How long a claimed post stays claimed without being renewed. */
    public static volatile int claimTicks = 200;

    /** Cosine of half the player's assumed field of view; about 70 degrees each side. */
    public static volatile double viewConeCosine = 0.34D;

    /** Beyond this a Flanker assumes it will not be picked out. */
    public static volatile double playerSightRange = 48.0D;

    /** Extra path cost for a cell the player can currently see. */
    public static volatile double flankerViewCost = 2.5D;

    // --- shared bookkeeping ---------------------------------------------------------

    /**
     * Ticks between rebuilds of the shared level census.
     *
     * <p>The census is what stops this mod being quadratic in the size of the horde: one
     * pass indexes every mob for every system that wants to know what is nearby, instead of
     * each mob asking the world for itself. Half a second of staleness is invisible in every
     * question asked of it -- who is worth hunting, how crowded is it here, which Hounds are
     * in this pack -- and turning it down buys nothing but sweeps.
     */
    public static volatile int censusInterval = 10;

    /**
     * Ticks between surveys of the places worth ambushing one player from.
     *
     * <p>A survey reads six hundred columns of terrain and casts a few hundred rays, so it
     * is the most expensive single thing on the server thread. It is shared by every Flanker
     * hunting that player, only runs while at least one of them is, and only one survey
     * anywhere runs per pass.
     */
    public static volatile int postSurveyInterval = 100;

    /**
     * Posts kept per compass sector on the shortlist. Eight sectors, so this times eight is
     * how many candidates a Flanker chooses between.
     *
     * <p>Per sector rather than a flat best-N on purpose: a flat list collapses onto whichever
     * side of the player scores highest, and then every Flanker is bidding for the same side.
     * Keeping a few in each direction is what leaves the one coming from the north somewhere
     * northerly to go, which is the whole pincer.
     */
    public static volatile int postsPerSector = 4;

    /** Sweep radius around the player when looking for a post. */
    public static volatile int postSearchRadius = 24;

    /** Posts nearer than this are just an attack with extra steps. */
    public static volatile double postMinDistance = 6.0D;

    public static volatile double postInterceptWeight = 3.0D;
    public static volatile double postConcealmentWeight = 2.5D;
    public static volatile double postChokeWeight = 2.0D;
    public static volatile double postRevisitWeight = 2.5D;
    public static volatile double postComplementWeight = 1.5D;
    public static volatile double postTravelWeight = 0.06D;
    public static volatile double postClaimedPenalty = 6.0D;

    /** Inside this, scheming stops and the Flanker simply attacks. */
    public static volatile double flankerCommitRadius = 6.0D;

    /** Total ticks of manoeuvring before a Flanker gives up and charges. */
    public static volatile int flankerPatienceTicks = 1200;

    /** How often a Flanker reconsiders its post. */
    public static volatile int flankerRepostTicks = 100;

    /** Distance at which a Flanker considers itself to have arrived. */
    public static volatile int flankerPostArriveRange = 2;

    /** Ticks spent lying in wait at an ordinary ambush before forcing the issue. */
    public static volatile int flankerAmbushTicks = 400;

    /** Ticks spent holding a chokepoint, which is worth far more than an open ambush. */
    public static volatile int flankerBlockTicks = 900;

    /** Grace period before a shadowing Flanker reacts to being spotted. */
    public static volatile int flankerShadowGrace = 40;

    /** How far behind the player a shadowing Flanker tries to sit. */
    public static volatile double flankerShadowRange = 10.0D;

    /** Ticks of open pressure before committing. */
    public static volatile int flankerPressTicks = 200;

    /** Share of Climbers that carry the hidden Strength I effect. */
    public static volatile float strengthChance = 0.5F;

    /** Lets every SKULL zombie break wooden doors, on any difficulty. */
    public static volatile boolean breakDoors = true;

    /** Makes SKULL zombies immune to sunlight. */
    public static volatile boolean sunImmune = true;

    /** Blocks of fall a zombie takes for free (vanilla starts hurting past this). */
    public static volatile int safeFallDistance = 3;

    /** Ceiling on the extra drop a bold zombie will accept beyond the safe distance. */
    public static volatile int maxExtraFallBlocks = 8;

    /** Health a zombie insists on keeping in reserve when deciding to take a drop. */
    public static volatile float fallHealthReserve = 1.0F;

    /** Shortest hop worth generating an edge for; below this the walk edges cover it. */
    public static volatile double minJumpSpan = 1.9D;

    /**
     * Emits the corner hop: block to block across a shared corner, where the two squares
     * beside it are holes. Vanilla will not take a diagonal in that situation and the jump
     * candidates are all too long to describe it, so without this a staircase of offset
     * blocks stops a Runner that can clear four block gaps.
     */
    public static volatile boolean cornerHops = true;

    /** Suppresses natural spawning of every hostile except SKULL zombies. */
    public static volatile boolean hostileZombiesOnly = true;

    /** Drives the jump signal and sprint from the path instead of vanilla's step-up nudge. */
    public static volatile boolean jumpExecutor = true;

    /**
     * Shortest jump that gets the sprint impulse. A plain jump already carries about 2.2
     * blocks, so sprinting into a 2-block gap overshoots the landing and the zombie sails
     * past it; only the 3 and 4 block jumps actually need the extra push.
     */
    public static volatile double sprintJumpMinSpan = 2.5D;

    /** Paths to the block a target is really standing on, not the block under its centre. */
    public static volatile boolean supportBlockTargeting = true;

    /** Lets composed zombies trim their approach speed instead of charging everything. */
    public static volatile boolean speedRegulation = true;

    /** Approach speed multipliers a fully composed zombie uses. */
    public static volatile double shortJumpApproach = 0.62D;
    public static volatile double stepUpApproach = 0.70D;
    public static volatile double cornerApproach = 0.55D;

    /** Cosine of the worst heading error a fully composed zombie will take off with. */
    public static volatile double takeoffAlignment = 0.88D;

    /** Ticks a zombie will spend lining up before it jumps anyway. */
    public static volatile int takeoffPatience = 20;

    /**
     * Composure every zombie has regardless of nerve. Basic parkour should not be a
     * lottery: at zero composure a zombie takes off from the middle of the block and loses
     * half its range, which reads as broken rather than as character. Composure is for
     * telling apart the hard jumps.
     */
    public static volatile float composureFloor = 0.45F;

    // --- GPU swarm pathfinding -----------------------------------------------------

    /**
     * Runs pathfinding on the GPU instead of per-mob A*. Off is the CPU behaviour this mod
     * shipped with, unchanged, and is what everything falls back to whenever the field has
     * no answer -- so this is a switch between two live systems, not a feature flag over
     * half-finished code.
     */
    public static volatile boolean gpu = true;

    /** Half-width of a field box, in blocks. The box is this squared, times the height. */
    public static volatile int gpuFieldRadius = 64;

    /** Height of a field box. Enough for a hillside and the cave under it. */
    public static volatile int gpuFieldHeight = 48;

    /** Ticks between solves. One second is the age a chase field can carry unnoticed. */
    public static volatile int gpuRebuildInterval = 20;

    /**
     * How far a victim may drift from the middle of its box before the box follows.
     *
     * <p>Reading the terrain into a box is the only part of GPU mode that costs the server
     * thread anything, and a box that recentres every cycle re-reads all of it on every step
     * the victim takes. This is the hysteresis: nothing is re-read at all while a fight stays
     * in one place, and a player running flat out costs one re-read for every this-many
     * blocks of ground they cover.
     *
     * <p>Turning it up saves re-reads and lets the coverage go lopsided, which strands the
     * mobs on the far side; turning it down keeps the coverage even and pays for it in scans.
     */
    public static volatile int gpuRecentre = 16;

    /**
     * Blocks of margin a victim needs inside a box before it counts as covered.
     *
     * <p>Has to exceed the solver skirt, which is one cell, and wants to be comfortably more:
     * a victim near the edge is one about to leave, and moving the box is the expensive thing.
     */
    public static volatile int gpuSeedMargin = 12;

    /**
     * Ticks before a box re-reads its terrain from scratch regardless.
     *
     * <p>Individual block changes are noticed as they happen, so this is purely a backstop
     * for anything that changes the world without going through a block update -- a chunk
     * finishing generation next door, another mod moving terrain about. Long, because a full
     * re-read is four hundred thousand block lookups and the thing it is guarding against is
     * rare.
     */
    public static volatile int gpuFullRescanInterval = 600;

    /** Ticks an unused box is kept standing, in case its victim comes back to it. */
    public static volatile int gpuBoxKeepTicks = 200;

    /** Past this age a field is not used at all, however little else is on offer. */
    public static volatile int gpuFieldMaxAge = 90;

    /** Most fields solved at once, across every dimension. One per cluster of players. */
    public static volatile int gpuMaxFields = 4;

    /**
     * Chunk sections read per tick while a field is being scanned. This is the only part of
     * GPU mode that costs the server thread anything, so it is the number to turn down if
     * the tick time moves: lower is slower to refresh, never worse.
     */
    public static volatile int gpuSectionsPerTick = 64;

    /** Relaxation passes the solver will spend before it settles for what it has. */
    public static volatile int gpuMaxPasses = 400;

    /**
     * Blocks of drop the field will route down.
     *
     * <p>Deliberately the most any creature in the mod would ever accept, rather than a safe
     * middle: {@code safeFallDistance} plus {@code maxExtraFallBlocks}. The field is solved
     * once for everyone, and every individual is then checked against the steps it is offered
     * -- so being generous here costs a timid zombie nothing, while being cautious here would
     * quietly delete routes a bold one has always been able to take.
     */
    public static volatile int gpuMaxDrop = 11;

    /** Longest gap the field will jump. Matches the expert four-block hop. */
    public static volatile double gpuMaxJumpSpan = 4.3D;

    /** Extra cost for wading, which is slow enough to be worth walking round. */
    public static volatile double gpuFluidCost = 2.0D;

    /**
     * Inside this range of its goal a mob goes back to A*. Short searches are cheap and the
     * field is up to a second old, which is precisely the wrong thing to be at knife range.
     */
    public static volatile double gpuNearRange = 14.0D;

    /** Blocks up or down to look for a cell with a route, when the mob's own has none. */
    public static volatile int gpuStartReach = 3;

    /** Blocks below a player to look for the ground the field should be seeded on. */
    public static volatile int gpuSeedReach = 4;

    /** Longest route read out of a field in one go. */
    public static volatile int gpuMaxPathNodes = 160;

    /**
     * Sends Climbers, Stalkers, Flankers and Leeches through fields of their own, solved for
     * the way each of them moves. Off puts those breeds, and only those, back on A*.
     */
    public static volatile boolean gpuIncludeSpecialists = true;

    /** Ticks a breed's field goes on being solved after the last of that breed asked for one. */
    public static volatile int gpuGaitKeepTicks = 200;

    /** Ticks of unbroken pursuit after which the focus bonus is fully applied. */
    public static volatile int focusFullTicks = 600;

    /**
     * Composure a zombie gains by fixating on one target. Escaping over an obstacle works
     * once; stay in sight and the clumsy ones start making the jump.
     */
    public static volatile float focusComposureGain = 0.35F;
}
