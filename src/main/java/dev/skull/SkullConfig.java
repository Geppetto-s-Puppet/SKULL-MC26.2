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
    public static volatile int minVisitedNodes = 4000;

    /** Ticks a zombie waits after a jump attempt before trying another. */
    public static volatile int jumpCooldownTicks = 12;

    /** Failed attempts at one take-off before the zombie gives up and re-plans. */
    public static volatile int jumpAttemptLimit = 3;

    /** Ticks a zombie stops attempting jumps for after giving up on one. */
    public static volatile int jumpBanTicks = 80;

    /** How many blocks of wall a Climber will plan to scale in one go. */
    public static volatile int climbEdgeHeight = 6;

    /** Cost charged per block climbed, so climbers still prefer walking where they can. */
    public static volatile double climbCostPerBlock = 1.0D;

    /**
     * Fall distance a Climber pretends it can survive, which is what lets the vanilla
     * evaluator hand it the long drop edges it can genuinely take.
     */
    public static volatile int climberMaxFallDistance = 64;

    // --- Flanker ---------------------------------------------------------------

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

    // --- spawning ---------------------------------------------------------------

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

    /** Ticks of unbroken pursuit after which the focus bonus is fully applied. */
    public static volatile int focusFullTicks = 600;

    /**
     * Composure a zombie gains by fixating on one target. Escaping over an obstacle works
     * once; stay in sight and the clumsy ones start making the jump.
     */
    public static volatile float focusComposureGain = 0.35F;
}
