package dev.letitwalkautopilot.blockentity;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.weapon.WalkerGuns;
import dev.letitwalkautopilot.block.AutopilotBlocks;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.letitwalkautopilot.path.AStarPlanner;
import dev.letitwalkautopilot.path.CoarseTerrain;
import dev.letitwalkautopilot.path.WalkerPlanData;
import dev.letitwalkautopilot.util.ForceLoad;
import dev.letitwalk.walker.WalkerFlight;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.levelgen.Heightmap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import dev.letitwalkautopilot.spawn.MechWorldData;
import dev.letitwalkautopilot.util.Steering;
import dev.letitwalk.content.WalkerCoreBlock;
import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.walker.WalkerBrain;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;

import java.util.List;

/**
 * Holds the autopilot settings and, on the server, drives the linked Walker Core every tick.
 */
public class AutopilotBlockEntity extends BlockEntity {
    public static final int MODE_OFF = 0;
    public static final int MODE_FOLLOW = 1;
    public static final int MODE_WANDER = 2;
    /** The pilot drives; the guns only fire at the target the pilot locks, never on their own or where they look. */
    public static final int MODE_WEAPONS = 3;
    /** Stays where it is, turning on the spot to face what its guns shoot at; walks only on a Walker Plan trip. */
    public static final int MODE_GUARD = 4;
    public static final String[] MODE_NAMES = {"Off", "Follow", "Wander", "Weapons Control", "Guard"};

    public static final int BEHAVIOR_PASSIVE = 0;
    public static final int BEHAVIOR_AGGRESSIVE = 1;
    public static final int BEHAVIOR_CAUTIOUS = 2;
    public static final int BEHAVIOR_SKITTISH = 3;
    public static final int BEHAVIOR_GUARDIAN = 4;
    public static final String[] BEHAVIOR_NAMES = {"Passive", "Aggressive", "Cautious", "Skittish", "Guardian"};

    /** Without a working walker this many ticks, the walker counts as gone. */
    private static final int CORE_GONE = 200;
    private static final int GEAR_CAP = 1;        // wander stays slow so it looks like it is strolling
    private static final int TOP_GEAR = 4;
    private static final int MIN_GEAR = 1;        // gear 2 as shown in game        // LIW gears 0-4, shown as 1-5; capped by the shaft's RPM
    private static final int GEAR_CHANGE_TICKS = 20;
    private static final double FOLLOW_PICK = 64;   // picks a player to follow within this distance
    private static final double LINE_LOOKAHEAD = 48; // furthest straight-line shortcut checked along the route
    private static final int AIM_INTERVAL = 5;
    private static final double AGGRO_LEASH = 96;   // ...and gives up (the player fled) once they are this far
    private static final double SAFE_MESSAGE_RANGE = 128;
    private static final double SHELL_SEARCH = 48;  // cannon shells move fast: look this far around the mech
    private static final double SHOOTER_SEARCH = 128;
    private static final double WANDER_ARRIVE = 2.5;
    private static final double START_ANGLE = 0.35;
    private static final double STOP_ANGLE = 1.0;
    private static final double TURN_DEADBAND = 0.05;
    private static final double TURN_GAIN = 0.2;   // turn per radian of error, sent every tick
    private static final double TURN_EASE = 0.004; // most the turn rate may change per tick (0 to full in 15 ticks)
    private static final double MAX_TURN = 0.06;    // manual piloting sends at most about 0.22 rad per tick (turn byte 127 / 10 degrees)
    /** The most one unit of turn command is believed to turn a walker (about 1 is normal). */
    private static final double MAX_RESPONSE = 4.0;
    private static final double WAYPOINT_STEP = 3.0;
    private static final double WAYPOINT_REACH = 1.2;
    private static final int WAYPOINT_INTERVAL = 10;
    private static final int CALIBRATE_TICKS = 40;
    private static final double CALIBRATE_TURN = 0.02;   // a gentle nudge, so big mechs do not fall over
    private static final int CALIBRATE_MAX_ATTEMPTS = 3;
    private static final int PILOT_YIELD_TICKS = 20;
    private static final int LINK_RADIUS = 6;
    private static final double ROUTE_MIN_DISTANCE = 10.0; // closer targets use the little goal points only
    private static final int ROUTE_INTERVAL = 100;          // re-plan the long route every 5 seconds
    private static final int ROUTE_RADIUS = 128;
    private static final int ROUTE_NODE_LIMIT = 12000;
    /** The limit when the goal itself cannot be stood on: only a way towards it is looked for. */
    private static final int ROUTE_NODE_LIMIT_BLOCKED = 2500;
    /** Fewest ticks between two route plans. */
    private static final int ROUTE_GAP = 20;
    private static final double TRIP_ARRIVE = 4.0;
    private static final double WATER_COST_HOVER = 4.0;
    private static final double WATER_COST_SWIM = 30.0;
    private static final double MAX_TRIP_DISTANCE = 4096.0;
    private static final double CIRCLE_LEAD = 0.6;          // radians ahead on the circle the mech aims for

    public static final int TRIP_NONE = 0;
    public static final int TRIP_WAIT = 1;     // waiting for the timeout so the player can leave
    public static final int TRIP_ROUTE = 2;    // walking the patrol nodes
    public static final int TRIP_ATTACK = 3;   // going to the attack target, then circling it
    public static final int TRIP_RETURN = 4;   // walking back to where the trip started

    private int mode = MODE_OFF;
    /** The behavior's name: one of the built-in ones or a datapack's (see WalkerBehaviors). */
    private String behavior = "passive";

    // Runtime only (not saved)
    private BlockPos linkedCore;
    private int linkTimer;
    private int wanderTimer;
    private Vec3 wanderPoint;
    private Vec3 homePoint;
    private int pauseTicks;
    private boolean walking;
    private int signalTimer;
    private final int[] signals = new int[4]; // N, E, S, W
    private Vec3 waypoint;       // next little goal point, in world space; null = no clear way
    private int waypointTimer;
    private int blockedTicks;
    private int progressTimer;
    private Vec3 lastMech;
    private boolean calibrated;          // true once the turn direction has been measured
    private int turnDirection = 1;       // +1 or -1: the sign that makes a positive turn turn the walker right
    private int calibrateTimer;
    private int calibrateAttempts;
    private Vec3 calibrateStart;
    private long yieldUntil;             // game time until which a manual pilot has control
    private int gearWanted = MIN_GEAR;   // gear chosen from distance this tick
    private int gearTimer;
    private double turnSmoothed;
    private double lastTurnCommand;
    private long lastTurnTime;
    private double turnResponse = -1;    // measured: radians the body turns per tick per unit of turn command
    private Vec3 lastForward;
    private net.minecraft.world.item.ItemStack playerId = net.minecraft.world.item.ItemStack.EMPTY;   // bound card
    private java.util.UUID followed;     // the player being followed, kept until they get too far
    private boolean directLine;          // the straight line to the target is walkable (checked every few ticks)
    private int aimTimer;
    private int routeMaxStep = 1;
    private boolean routeJetFeet;
    private double routeHalfWidth;

    // Walker Plan trip (saved)
    private WalkerPlanData plan;
    private int tripStage = TRIP_NONE;
    private int tripTimer;
    private int tripIndex;
    private Vec3 tripStart;
    // Runtime trip and route state
    private boolean forceLoaded;
    // Wild (naturally spawned) mechs (saved)
    private boolean wild;
    private long wildId;
    private int wildSize;
    // Wild runtime
    private boolean chasing;             // a wild aggressive mech has spotted a player and is after them
    private java.util.UUID chasedWalker; // ...or a walker (by root sub-level) that shot it
    private int gunTimer;
    private int gunLinkTimer;
    private boolean hadCore;             // the core was found at least once since loading
    private double chaseLeash = AGGRO_LEASH;
    private Vec3 fleeFrom;               // where the shots came from
    private int fleeTicks;
    private int shotCooldown;
    private int seenTimer;
    private boolean forceChecked;        // a leftover ticket from before a restart has been looked at
    private int coreMissingTicks;
    private boolean chunkUnloading;
    private List<Vec3> route;
    private int routeIndex;
    private Vec3 routeGoal;
    private int routeTimer;
    private long routePlanned = Long.MIN_VALUE / 2;
    /** The route point it can walk straight to (looked for again every few ticks), and the route that is on. */
    private int routeAim;
    private int routeAimTimer;
    private List<Vec3> routeAimFrom;

    public AutopilotBlockEntity(BlockPos pos, BlockState state) {
        super(AutopilotBlocks.BLOCK_ENTITY.get(), pos, state);
    }

    // ---------------------------------------------------------------- settings

    public int mode() {
        return mode;
    }

    /** The behavior as the HUD's index (the built-in ones; a datapack behavior shows as Passive). */
    public int behavior() {
        return Math.max(0, dev.letitwalkautopilot.data.WalkerBehaviors.BUILT_IN.indexOf(behavior));
    }

    public String behaviorName() {
        return behavior;
    }

    /** What the behavior does (its data file's values). */
    private dev.letitwalkautopilot.data.WalkerBehaviors.Behavior traits() {
        return dev.letitwalkautopilot.data.WalkerBehaviors.get(behavior);
    }

    /** Whether this autopilot is in Weapons Control: the pilot drives and locks targets for the guns. */
    public boolean weaponsControl() {
        return mode == MODE_WEAPONS;
    }

    /** Whether the walker stands still apart from Walker Plan trips (Off or Weapons Control). */
    private boolean idleMode() {
        return mode == MODE_OFF || mode == MODE_WEAPONS;
    }

    /** Called from the network handler after the server checked the player and distance. */
    public void applyConfig(int newMode, int newBehavior) {
        applyConfig(newMode, dev.letitwalkautopilot.data.WalkerBehaviors.BUILT_IN.get(
                Mth.clamp(newBehavior, BEHAVIOR_PASSIVE, BEHAVIOR_GUARDIAN)));
    }

    /** Sets the mode and a behavior by name (wild mechs may use datapack behaviors). */
    public void applyConfig(int newMode, String newBehavior) {
        this.mode = Mth.clamp(newMode, MODE_OFF, MODE_GUARD);
        this.behavior = newBehavior == null || newBehavior.isBlank() ? "passive"
                : newBehavior.toLowerCase(java.util.Locale.ROOT);
        this.wanderPoint = null;
        this.followed = null;      // a new setting picks the nearest player again
        if (idleMode() && level instanceof ServerLevel serverLevel) {
            endTrip(serverLevel);
        }
        setChanged();
        if (level != null) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    /** Redstone strength this block gives on the given side (0-15). */
    public int signalFor(Direction direction) {
        return switch (direction) {
            case NORTH -> signals[0];
            case EAST -> signals[1];
            case SOUTH -> signals[2];
            case WEST -> signals[3];
            default -> 0;
        };
    }

    // ---------------------------------------------------------------- tick

    public static void serverTick(net.minecraft.world.level.Level level, BlockPos pos, BlockState state,
                                  AutopilotBlockEntity be) {
        if (level instanceof ServerLevel serverLevel) {
            be.tickServer(serverLevel);
        }
    }

    private void tickServer(ServerLevel level) {
        if (++gunTimer >= 4) {
            gunTimer = 0;
            tickGuns(level);
        }
        boolean onTrip = tripStage != TRIP_NONE;
        if (idleMode() && !onTrip) {
            setSignals(0, 0, 0, 0);
            if (forceLoaded || !forceChecked) {
                releaseForceLoad(level);   // also clears a ticket left over from before a restart
            }
            return;
        }
        // Player mechs stay loaded while active. Wild mechs load like the area around them, except an aggressive
        // one chasing a player, which stays loaded until it gives up.
        // Without a working walker for a while (a wreck, an autopilot on a ship) there is nothing to keep loaded.
        boolean wantLoad = (!wild || chasing || onTrip || fleeTicks > 0) && coreMissingTicks <= CORE_GONE;
        if (wantLoad && !forceLoaded) {
            SubLevel own = Sable.HELPER.getContaining(level, worldPosition);
            if (own != null) {
                ForceLoad.start(level, own);
                forceLoaded = true;
                forceChecked = true;
            }
        } else if (!wantLoad && (forceLoaded || !forceChecked)) {
            releaseForceLoad(level);
        }
        if (--linkTimer <= 0 || linkedCore != null && !isCore(level, linkedCore)) {
            linkedCore = findCore(level);
            linkTimer = 40;
        }
        WalkerCoreBlockEntity core = linkedCore == null ? null
                : (WalkerCoreBlockEntity) level.getBlockEntity(linkedCore);
        if (core == null || !core.isAssembled()) {
            setSignals(0, 0, 0, 0);
            // No working walker for 10 seconds: a trip ends (so nothing stays loaded forever), and a wild mech whose
            // core was wrecked or disassembled counts as defeated.
            if (coreMissingTicks <= CORE_GONE && ++coreMissingTicks > CORE_GONE) {
                if (wild && hadCore) {
                    defeat(level);
                    mode = MODE_OFF;   // a wreck: nothing left to walk
                }
                if (onTrip) {
                    endTrip(level);
                }
            }
            return;
        }
        coreMissingTicks = 0;
        hadCore = true;
        if (dev.letitwalkautopilot.weapon.WalkerPilots.pilot(level, core) != null) {
            // A player is on the controls: the autopilot stands aside and leaves everything to them.
            setSignals(0, 0, 0, 0);
            if (!wild) {
                homePoint = null;   // home is wherever they leave it
            }
            return;
        }
        SubLevel sub = Sable.HELPER.getContaining(level, worldPosition);
        if (sub == null) {
            return;
        }

        Steering.Pose pose = Steering.Pose.of(sub);
        // Measure from the middle of the walker's volume, not the core, which sits high on big mechs.
        var bb = sub.boundingBox();
        // Sable's bounding box is already in world space (do not transform it again).
        Vec3 mech = new Vec3((bb.minX() + bb.maxX()) / 2, (bb.minY() + bb.maxY()) / 2, (bb.minZ() + bb.maxZ()) / 2);
        Vec3 forward = pose.forward(core.getBlockState().getValue(WalkerCoreBlock.FACING));
        if (homePoint == null) {
            homePoint = mech;
            setChanged();
        }
        if (!calibrated) {
            calibrate(core, level, forward);
            return;
        }

        if (wild) {
            if (--seenTimer <= 0) {
                seenTimer = 200;
                MechWorldData.get(level.getServer()).seen(wildId, level.dimension().location().toString(), mech.x,
                        mech.z, wildSize, level.getGameTime());
            }
            if (!onTrip) {
                checkIncomingFire(level, sub, mech);
            }
            if ((traits().hunts() || chasing) && !onTrip) {
                updateChase(level, mech);
            }
        } else if (!onTrip) {
            checkIncomingFire(level, sub, mech);   // an owned walker shot by another fights back (if Aggressive)
        }
        Vec3 target;
        if (onTrip) {
            target = tripTarget(level, mech, sub);
        } else if (fleeTicks > 0) {
            // Shot at: run straight away from where the shots came from.
            fleeTicks--;
            Vec3 away = Steering.horizontal(new Vec3(mech.x - fleeFrom.x, 0, mech.z - fleeFrom.z));
            target = mech.add(away.scale(traits().fleeDistance()));
        } else if (!wild && traits().fightsBack()
                && (mode == MODE_FOLLOW || mode == MODE_WANDER) && WalkerGuns.inFight(level, sub)) {
            // In a fight: walk after the foe while it is out of reach, otherwise stand and shoot.
            target = WalkerGuns.pursuit(level, sub);
            wanderPoint = null;
        } else {
            target = resolveTarget(level, mech, forward, sub);
        }
        if (!onTrip && fleeTicks <= 0 && activeMode() == MODE_GUARD) {
            guard(level, core, sub, mech, forward);
            return;
        }
        if (onTrip && target != null && Math.hypot(target.x - mech.x, target.z - mech.z) > MAX_TRIP_DISTANCE) {
            // A target this far away is bad data (e.g. a plan saved by an older version), not a real trip.
            LetItWalkAutopilot.LOGGER.warn("Autopilot trip target is {} blocks away; ending the trip",
                    (long) Math.hypot(target.x - mech.x, target.z - mech.z));
            endTrip(level);
            target = null;
        }
        if (target == null) {
            drive(core, level, 0, 0);
            setSignals(0, 0, 0, 0);
            return;
        }

        // Footprint from the walker's own bounding box (the schematic's size): half-width and height in blocks.
        var box = sub.boundingBox();
        double half = Math.max(box.maxX() - box.minX(), box.maxZ() - box.minZ()) / 2.0;
        int bodyHeight = Math.max(2, (int) Math.ceil(box.maxY() - box.minY()));

        double size = Math.max(2.0, Steering.size(sub));
        double targetDist = Math.hypot(target.x - mech.x, target.z - mech.z);
        Vec3 routePoint = targetDist > Math.max(ROUTE_MIN_DISTANCE, half * 3) ? followRoute(level, core, mech, target, size, half) : null;
        if (routePoint != null) {
            // Far target: follow the A* route around hills and water.
            waypoint = routePoint;
        } else if (--waypointTimer <= 0 || waypoint == null
                || Math.hypot(waypoint.x - mech.x, waypoint.z - mech.z) < WAYPOINT_REACH) {
            // Near target, or no route found: little goal points a few blocks ahead.
            waypointTimer = WAYPOINT_INTERVAL;
            waypoint = nextWaypoint(level, mech, target, half, bodyHeight);
        }
        // Stuck check: walking but barely moving over 40 ticks means the way is blocked, so pick a new goal.
        if (--progressTimer <= 0) {
            progressTimer = 40;
            if (walking && lastMech != null && mech.distanceTo(lastMech) < 0.5) {
                waypoint = null;
                wanderPoint = null;
                route = null;
                aimTimer = 100;          // the straight line did not work: use the A* route for 5 seconds
                directLine = false;
                pauseTicks = onTrip ? 0 : 40;
            }
            lastMech = mech;
        }

        // Follow stops at a third of the walker's size. Wander arrives at its point.
        double stopDistance = onTrip ? TRIP_ARRIVE * 0.5
                : activeMode() == MODE_WANDER
                ? wanderArrive(size)
                : size / 3.0 * traits().keepDistance();
        Vec3 aim = waypoint != null ? waypoint : target;
        Vec3 toTarget = Steering.horizontal(new Vec3(aim.x - mech.x, 0, aim.z - mech.z));
        double dist = new Vec3(target.x - mech.x, 0, target.z - mech.z).length();
        double rel = Steering.signedAngle(forward, toTarget);
        // Full gear on the way in; slow gear close to the stop distance so it doesn't overshoot.
        updateGear(dist, rel, onTrip, size);

        // Hysteresis: start walking only once roughly facing the target, keep walking until well off course.
        if (dist > stopDistance) {
            if (!walking && Math.abs(rel) < START_ANGLE) {
                walking = true;
            } else if (walking && Math.abs(rel) > STOP_ANGLE) {
                walking = false;
            }
        } else {
            walking = false;
        }
        // Turn every tick, in proportion to the error, with a deadband so it settles.
        // Soft deadband (no sudden start at its edge), then ease the turn in and out: the turn rate may only change
        // a little each tick, so the mech leans into turns and straightens out gradually instead of snapping.
        double error = Math.signum(rel) * Math.max(0, Math.abs(rel) - TURN_DEADBAND);
        double cap = turnCap(forward);
        double wanted = Mth.clamp(error * TURN_GAIN, -cap, cap);
        turnSmoothed += Mth.clamp(wanted - turnSmoothed, -TURN_EASE, TURN_EASE);
        lastTurnCommand = turnSmoothed;
        double turn = turnSmoothed * turnDirection * turnSign();
        if (waypoint == null) {
            // No clear way ahead: stop walking but keep turning toward the target. After a while pick a new wander point.
            walking = false;
            if (++blockedTicks > 80) {
                blockedTicks = 0;
                wanderPoint = null;
                pauseTicks = 40;
            }
            drive(core, level, 0, turn);
        } else {
            blockedTicks = 0;
            drive(core, level, walking ? 1 : 0, turn);
        }

        if (level.getGameTime() % 200 == 0) {
            LetItWalkAutopilot.LOGGER.info(
                    "Autopilot: mode={} walking={} waypointFound={} dist={} rel={} powered={} speed={}",
                    mode, walking, waypoint != null, String.format("%.1f", dist), String.format("%.2f", rel),
                    core.isPowered(), core.getSpeed());
        }
        updateSignals(sub, forward, toTarget);
    }

    /**
     * Guard: no walking, only turning on the spot to face what the guns are shooting at (eased like any other turn).
     * With nothing to shoot, the turn eases out and the mech stands still.
     */
    private void guard(ServerLevel level, WalkerCoreBlockEntity core, SubLevel sub, Vec3 mech, Vec3 forward) {
        walking = false;
        Vec3 threat = dev.letitwalkautopilot.weapon.WalkerGuns.targetOf(level, sub);
        double wanted = 0;
        Vec3 toTarget = null;
        if (threat != null) {
            toTarget = Steering.horizontal(new Vec3(threat.x - mech.x, 0, threat.z - mech.z));
            double rel = Steering.signedAngle(forward, toTarget);
            double error = Math.signum(rel) * Math.max(0, Math.abs(rel) - TURN_DEADBAND);
            double cap = turnCap(forward);
            wanted = Mth.clamp(error * TURN_GAIN, -cap, cap);
        }
        turnSmoothed += Mth.clamp(wanted - turnSmoothed, -TURN_EASE, TURN_EASE);
        lastTurnCommand = turnSmoothed;
        drive(core, level, 0, turnSmoothed * turnDirection * turnSign());
        if (toTarget != null) {
            updateSignals(sub, forward, toTarget);
        } else {
            setSignals(0, 0, 0, 0);
        }
    }

    /**
     * Picks a gear from how far the mech still has to go: slow when close, faster the further it is, up to gear 5
     * (or whatever the shaft's speed allows, which drive() checks). It slows for sharp turns and changes gear at most
     * once a second, one step at a time, so it speeds up and slows down smoothly. Wander keeps a strolling pace.
     * Distances are measured in mech sizes (its longest side), from the middle of the mech: gear 1 up to 1.5x size,
     * gear 2 from 1.5x, gear 3 from 2x, gear 4 from 2.25x and gear 5 from 2.5x.
     */
    private void updateGear(double distance, double rel, boolean onTrip, double size) {
        double d = distance / size;
        double brake = 1.5;
        // Gear 1 is too slow to feel alive, so the slowest walking gear is 2 (index 1).
        int want = d < 2.0 ? MIN_GEAR : d < 2.25 ? 2 : d < 2.5 ? 3 : TOP_GEAR;
        if (activeMode() == MODE_WANDER && !onTrip) {
            want = Math.min(want, GEAR_CAP);
        }
        if (Math.abs(rel) > 0.6) {
            want = Math.min(want, MIN_GEAR);   // turning hard: slow down first
        }
        if (want < gearWanted && d < brake) {
            gearWanted = want;          // about to arrive: brake at once so it does not overshoot
        } else if (want != gearWanted && --gearTimer <= 0) {
            gearWanted += want > gearWanted ? 1 : -1;
            gearTimer = GEAR_CHANGE_TICKS;
        }
    }

    // ---------------------------------------------------------------- Walker Plan trip

    /** Gives this mech a plan. An empty plan cancels the current trip. */
    public void applyPlan(WalkerPlanData newPlan) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        endTrip(serverLevel);
        if (newPlan.patrolNodes().isEmpty() && !newPlan.isAttack()) {
            return;
        }
        plan = newPlan.copy();
        tripStage = TRIP_WAIT;
        tripTimer = plan.timeoutSeconds() * 20;
        tripIndex = 0;
        tripStart = null;
        setChanged();
    }

    /** Ends the trip, lets the sub-level unload again, and goes back to the HUD mode. */
    public void endTrip(ServerLevel level) {
        if (idleMode()) {
            releaseForceLoad(level);   // still active in a HUD mode: stay loaded
        }
        plan = null;
        tripStage = TRIP_NONE;
        tripStart = null;
        route = null;
        setChanged();
    }

    /** Lets the mech's sub-level unload again. */
    private void releaseForceLoad(ServerLevel level) {
        SubLevel sub = Sable.HELPER.getContaining(level, worldPosition);
        if (sub != null) {
            ForceLoad.stop(level, sub);
            forceChecked = true;
        }
        forceLoaded = false;
    }

    /** The point the trip is heading for this tick, or null to stand still. */
    private Vec3 tripTarget(ServerLevel level, Vec3 mech, SubLevel sub) {
        if (plan == null) {
            tripStage = TRIP_NONE;
            return null;
        }
        if (tripStage == TRIP_WAIT) {
            if (tripTimer-- > 0) {
                return null;
            }
            tripStart = mech;
            tripIndex = 0;
            tripTimer = -1;
            tripStage = !plan.patrolNodes().isEmpty() ? TRIP_ROUTE : TRIP_ATTACK;
            setChanged();
        }
        switch (tripStage) {
            case TRIP_ROUTE: {
                List<int[]> nodes = plan.patrolNodes();
                int[] node = nodes.get(Math.min(tripIndex, nodes.size() - 1));
                Vec3 p = new Vec3(node[0] + 0.5, mech.y, node[1] + 0.5);
                if (Math.hypot(p.x - mech.x, p.z - mech.z) < TRIP_ARRIVE) {
                    tripIndex++;
                    route = null;
                    if (tripIndex >= nodes.size()) {
                        if (plan.isAttack()) {
                            tripStage = TRIP_ATTACK;
                            tripTimer = -1;
                        } else if (plan.isPatrol()) {
                            tripIndex = 0;   // patrol: loop back to the first node
                        } else {
                            tripStage = TRIP_RETURN;
                        }
                    }
                    setChanged();
                }
                return p;
            }
            case TRIP_ATTACK: {
                Vec3 centre = new Vec3(plan.attackX() + 0.5, mech.y, plan.attackZ() + 0.5);
                double radius = plan.attackRadius();
                double d = Math.hypot(mech.x - centre.x, mech.z - centre.z);
                if (tripTimer < 0) {
                    // Still on the way: head for the target until inside the circle's edge.
                    if (d > radius + 3) {
                        return centre;
                    }
                    tripTimer = plan.attackSeconds() * 20;
                    route = null;
                    setChanged();
                }
                if (tripTimer-- <= 0) {
                    tripStage = TRIP_RETURN;
                    route = null;
                    setChanged();
                    return tripStart;
                }
                // Circle: aim a little ahead of the mech's own angle around the target.
                double lead = Math.max(CIRCLE_LEAD, 4.0 / radius);   // keep the aim point past the stop distance
                double angle = Math.atan2(mech.z - centre.z, mech.x - centre.x) + lead;
                return centre.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
            }
            case TRIP_RETURN: {
                if (tripStart == null || Math.hypot(tripStart.x - mech.x, tripStart.z - mech.z) < TRIP_ARRIVE) {
                    endTrip(level);
                    return null;
                }
                return tripStart;
            }
            default:
                return null;
        }
    }

    // ---------------------------------------------------------------- long routes (A*)

    /**
     * Returns the next point of an A* route to a far target, planning or re-planning it when needed. Routes prefer
     * flat ground, go around hills the legs cannot step up, and cross water only if the walker has jet feet.
     */
    private Vec3 followRoute(ServerLevel level, WalkerCoreBlockEntity core, Vec3 mech, Vec3 target, double size,
                             double half) {
        routeJetFeet = WalkerFlight.canFly(core.legs);
        routeMaxStep = Mth.clamp((int) (size / 6), 1, 4);
        routeHalfWidth = half;
        // Open ground straight to the target: walk the straight line, no grid path at all.
        if (--aimTimer <= 0) {
            aimTimer = AIM_INTERVAL;
            directLine = clearLine(level, mech, target);
        }
        if (directLine) {
            return new Vec3(target.x, mech.y, target.z);
        }
        double toTarget = Math.hypot(target.x - mech.x, target.z - mech.z);
        // A target that moves is planned for again once it has gone far enough to matter, and never more often than
        // every ROUTE_GAP ticks: planning is by far the heaviest thing an autopilot does.
        boolean moved = routeGoal == null || Math.hypot(routeGoal.x - target.x, routeGoal.z - target.z)
                > Math.max(6, toTarget * 0.15);
        routeTimer--;
        long now = level.getGameTime();
        if ((route == null || routeTimer <= 0 || moved) && (now - routePlanned >= ROUTE_GAP || now < routePlanned)) {
            routePlanned = now;
            route = planRoute(level, core, mech, target, half * 2);
            routeIndex = 0;
            routeGoal = target;
            // Re-plan more often near the goal, where the grid gets finer.
            routeTimer = toTarget < half * 8 ? ROUTE_INTERVAL / 2
                    : ROUTE_INTERVAL;
        }
        if (route == null) {
            return null;
        }
        double reach = Math.max(3.0, half * 0.6);
        while (routeIndex < route.size()
                && Math.hypot(route.get(routeIndex).x - mech.x, route.get(routeIndex).z - mech.z) < reach) {
            routeIndex++;
        }
        if (routeIndex >= route.size()) {
            return null;
        }
        // String-pulling: aim at the furthest route point the mech can reach in a straight line, so it cuts across
        // the grid path's corners instead of zig-zagging along it.
        if (routeAim < routeIndex || routeAim >= route.size() || routeAimFrom != route || --routeAimTimer <= 0) {
            routeAimTimer = AIM_INTERVAL;
            routeAimFrom = route;
            routeAim = routeIndex;
            for (int j = route.size() - 1; j > routeIndex; j--) {
                Vec3 q = route.get(j);
                if (Math.hypot(q.x - mech.x, q.z - mech.z) <= LINE_LOOKAHEAD && clearLine(level, mech, q)) {
                    routeAim = j;
                    break;
                }
            }
        }
        Vec3 p = route.get(routeAim);
        return new Vec3(p.x, mech.y, p.z);
    }

    /**
     * True if the mech can walk the straight line from a to b: every block along it is loaded ground, no step is
     * higher than the legs can take, there is no lava, and no water unless the walker has jet feet.
     */
    private boolean clearLine(ServerLevel level, Vec3 a, Vec3 b) {
        // Check the centre line and both edges of the mech's path, so it does not clip a corner with its side.
        double len = Math.hypot(b.x - a.x, b.z - a.z);
        if (len < 1e-3) {
            return true;
        }
        double side = routeHalfWidth * 0.8;
        double px = -(b.z - a.z) / len * side;
        double pz = (b.x - a.x) / len * side;
        return clearStrip(level, a, b) && (side < 1 || (clearStrip(level, a.add(px, 0, pz), b.add(px, 0, pz))
                && clearStrip(level, a.subtract(px, 0, pz), b.subtract(px, 0, pz))));
    }

    private boolean clearStrip(ServerLevel level, Vec3 a, Vec3 b) {
        double len = Math.hypot(b.x - a.x, b.z - a.z);
        int samples = Math.max(1, (int) Math.ceil(len));
        int prev = Integer.MIN_VALUE;
        for (int i = 0; i <= samples; i++) {
            int x = Mth.floor(a.x + (b.x - a.x) * i / samples);
            int z = Mth.floor(a.z + (b.z - a.z) * i / samples);
            if (!level.hasChunk(x >> 4, z >> 4)) {
                return false;
            }
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (prev != Integer.MIN_VALUE && Math.abs(y - prev) > routeMaxStep) {
                return false;
            }
            var fluid = level.getFluidState(new BlockPos(x, y - 1, z));
            if (fluid.is(FluidTags.LAVA) || (fluid.is(FluidTags.WATER) && !routeJetFeet)) {
                return false;
            }
            prev = y;
        }
        return true;
    }

    private List<Vec3> planRoute(ServerLevel level, WalkerCoreBlockEntity core, Vec3 mech, Vec3 target,
                                 double footprint) {
        boolean jetFeet = WalkerFlight.canFly(core.legs);
        // Cells as wide as the mech: big mechs plan coarsely, small ones block by block.
        // Grid spacing: a mech-width far away, finer as the goal gets close (down to 1 block), so the last stretch
        // dodges terrain precisely. Every cell still checks a mech-wide square, so the route always fits the mech.
        double toGoal = Math.hypot(target.x - mech.x, target.z - mech.z);
        int area = Mth.clamp((int) Math.round(footprint), 1, 24);
        int cell = Mth.clamp((int) Math.round(Math.min(footprint, toGoal / 8)), 1, area);
        CoarseTerrain terrain = new CoarseTerrain(level, mech.x, mech.z, cell, area, routeMaxStep);
        // Walls are already blocked inside the cells, so cell-to-cell height only adds cost (prefer flat ground).
        // Jet feet hover over water cheaply. Without them, swimming is a last resort: so expensive that any
        // reasonable way around wins, but still possible when water is the only way (oceans).
        double waterCost = jetFeet ? WATER_COST_HOVER
                : AutopilotConfig.ALLOW_SWIMMING.get() ? WATER_COST_SWIM : Double.POSITIVE_INFINITY;
        int radius = Math.max(16, ROUTE_RADIUS / cell);
        // A goal past the search radius: head for the edge in its direction.
        double pull = Math.min(1, (radius - 2.0) * cell / Math.max(1, toGoal));
        int[] wanted = {terrain.cellOf(mech.x + (target.x - mech.x) * pull, true),
                terrain.cellOf(mech.z + (target.z - mech.z) * pull, false)};
        int[] goal = terrain.freeNear(wanted[0], wanted[1], area / cell + 3);
        AStarPlanner planner = new AStarPlanner(radius, waterCost, Integer.MAX_VALUE / 4,
                goal == null ? ROUTE_NODE_LIMIT_BLOCKED : ROUTE_NODE_LIMIT);
        if (goal == null) {
            goal = wanted;
        }
        AStarPlanner.Result result = planner.plan(terrain, 0, 0, goal[0], goal[1]);
        List<Vec3> points = new ArrayList<>();
        for (int i = 1; i < result.path().size(); i++) {
            int[] c = result.path().get(i);
            points.add(new Vec3(terrain.centreOf(c[0], true), mech.y, terrain.centreOf(c[1], false)));
        }
        if (!result.reached() && points.isEmpty()) {
            LetItWalkAutopilot.LOGGER.debug("Autopilot: no route found ({}-block cells)", cell);
        }
        return points;
    }

    /**
     * The largest turn command allowed this tick, so the body turns no faster than the configured limit (15 degrees
     * a second by default) and big mechs' legs can keep up. How far a command turns the body depends on the walker,
     * so this measures it: each tick it compares the heading change with the command that caused it. If the body is
     * still turning too fast (it lags behind the command), the cap drops further at once.
     */
    private double turnCap(Vec3 forward) {
        double limit = Math.toRadians(AutopilotConfig.MAX_TURN_DEGREES.get()) / 20.0;   // radians per tick
        long now = level.getGameTime();
        if (now - lastTurnTime != 1) {
            // Someone else moved it, or it stood still, since the last look: that turn was not this command's.
            lastForward = null;
            lastTurnCommand = 0;
            turnSmoothed = 0;
        }
        lastTurnTime = now;
        double rate = lastForward == null ? 0 : Math.abs(Steering.signedAngle(lastForward, forward));
        lastForward = forward;
        if (Math.abs(lastTurnCommand) > Math.min(0.003, limit / MAX_RESPONSE / 2) && rate > 1e-4) {
            double sample = Math.min(MAX_RESPONSE, rate / Math.abs(lastTurnCommand));
            turnResponse = turnResponse < 0 ? sample : turnResponse * 0.9 + sample * 0.1;
        }
        // Until the walker has been measured, start with a small command.
        double cap = turnResponse > 0 ? Math.min(MAX_TURN, limit / turnResponse) : 0.015;
        if (rate > limit * 1.2) {
            cap = Math.min(cap, Math.abs(lastTurnCommand) * 0.7);   // over the limit right now: back off
        }
        return cap;
    }

    /**
     * Learns which way a positive turn command actually turns the walker. It sends a small turn for a moment and
     * measures the heading change. Positive means the walker turned right, so the sign is kept as it is.
     */
    private void calibrate(WalkerCoreBlockEntity core, ServerLevel level, Vec3 forward) {
        if (calibrateStart == null) {
            calibrateStart = forward;
            calibrateTimer = CALIBRATE_TICKS;
        }
        drive(core, level, 0, CALIBRATE_TURN);
        if (--calibrateTimer > 0) {
            return;
        }
        double turned = Steering.signedAngle(calibrateStart, forward);
        calibrateStart = null;
        if (Math.abs(turned) < 0.005) {
            // The walker did not turn (no power, or still parked). Try again a few times, then use the default.
            if (++calibrateAttempts >= CALIBRATE_MAX_ATTEMPTS) {
                calibrated = true;
                LetItWalkAutopilot.LOGGER.warn(
                        "Autopilot could not measure the turn direction (walker powered: {}); using the default",
                        core.isPowered());
            }
            return;
        }
        turnDirection = turned > 0 ? 1 : -1;
        calibrated = true;
        LetItWalkAutopilot.LOGGER.info("Autopilot turn direction measured: {}", turnDirection);
    }

    /** Picks a clear spot WAYPOINT_STEP blocks ahead, trying headings nearest the target first. Null if none is clear. */
    private Vec3 nextWaypoint(ServerLevel level, Vec3 mech, Vec3 target, double half, int bodyHeight) {
        double base = Math.atan2(target.z - mech.z, target.x - mech.x);
        double[] offsets = {0, 0.52, -0.52, 1.05, -1.05, 1.57, -1.57};
        for (double offset : offsets) {
            double a = base + offset;
            Vec3 p = new Vec3(mech.x + Math.cos(a) * WAYPOINT_STEP, mech.y, mech.z + Math.sin(a) * WAYPOINT_STEP);
            if (isWalkable(level, mech, p, half, bodyHeight)) {
                return p;
            }
        }
        return null;
    }

    /**
     * True if the whole footprint of the walker fits at p: every ground cell is within one block of the mech's
     * ground, and the air above them is clear for the walker's full height.
     */
    private boolean isWalkable(ServerLevel level, Vec3 mech, Vec3 p, double half, int bodyHeight) {
        // The walker's own ground: searched deep, because the core can sit many blocks above the legs' feet.
        int here = floorTop(level, Mth.floor(mech.x), Mth.floor(mech.z), Mth.floor(mech.y), 64);
        int there = floorTop(level, Mth.floor(p.x), Mth.floor(p.z), here, 4);
        if (here == Integer.MIN_VALUE || there == Integer.MIN_VALUE || Math.abs(there - here) > 1) {
            return false;
        }
        int r = Mth.ceil(half);
        int px = Mth.floor(p.x);
        int pz = Mth.floor(p.z);
        // Feet: the ground under the middle and the four corners must be within a block of the target ground.
        for (int dx : new int[]{-r, 0, r}) {
            for (int dz : new int[]{-r, 0, r}) {
                int floor = floorTop(level, px + dx, pz + dz, here, 4);
                if (floor == Integer.MIN_VALUE || Math.abs(floor - there) > 1) {
                    return false;
                }
            }
        }
        // Body: a few blocks of headroom in the middle. A full check of the whole box rejects almost all terrain.
        for (int h = 0; h < Math.min(bodyHeight, 3); h++) {
            BlockPos body = new BlockPos(px, there + h, pz);
            if (!level.getBlockState(body).getCollisionShape(level, body).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** Y of the top of the first solid block under (x, z), searching from a little above fromY down. */
    private static int floorTop(ServerLevel level, int x, int z, int fromY, int depth) {
        if (!level.hasChunk(x >> 4, z >> 4)) {
            return Integer.MIN_VALUE;   // never load or generate a chunk just to look at the ground
        }
        for (int y = fromY + 2; y >= fromY - depth; y--) {
            BlockPos pos = new BlockPos(x, y, z);
            if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()) {
                return y + 1;
            }
        }
        return Integer.MIN_VALUE;
    }

    /** The mode actually used: a wild aggressive mech that is chasing someone follows them. */
    private int activeMode() {
        return wild && (chasing || fleeTicks > 0) ? MODE_FOLLOW : mode;
    }

    // ---------------------------------------------------------------- wild mechs

    /** Called by the spawner: this mech is wild, so it counts for spacing, defeats and fleeing. */
    public void markWild(long id, int sizeClass) {
        wild = true;
        wildId = id;
        wildSize = sizeClass;
        homePoint = null;   // its home is here, not where the build was saved
        setChanged();
    }

    public boolean isWild() {
        return wild;
    }

    /** A player took this mech over (autopilot screen or Walker Plan). A wild one counts as defeated. */
    public void claim(ServerLevel level, net.minecraft.world.entity.player.Player player) {
        if (wild) {
            defeat(level);
            homePoint = null;
        }
        if (linkedCore != null) {
            dev.letitwalkautopilot.compat.WalkerOwners.claim(level, linkedCore, player.getUUID(), false);
        }
    }

    /** This wild mech is beaten: its area becomes safe from ambushes for good, and world progress goes up. */
    private void defeat(ServerLevel level) {
        if (!wild) {
            return;
        }
        wild = false;
        chasing = false;
        chasedWalker = null;
        followed = null;
        announceDefeat(level, wildId, Steering.worldCenter(level, worldPosition));
        setChanged();
    }

    /** Records a wild mech's defeat in the world's progress and tells players close by. */
    private static void announceDefeat(ServerLevel level, long id, Vec3 at) {
        MechWorldData.get(level.getServer()).defeat(id, level.dimension().location().toString(), at.x, at.z);
        for (ServerPlayer p : level.players()) {
            if (Math.hypot(p.getX() - at.x, p.getZ() - at.z) <= SAFE_MESSAGE_RANGE) {
                p.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "Mech defeated: this area is safe from mech ambushes"), true);
            }
        }
    }

    /** Wild autopilots loaded on the server, so a removed one can be told apart from one Sable just moved. */
    private static final java.util.Set<AutopilotBlockEntity> LOADED_WILD =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    private record PendingDefeat(ServerLevel level, long id, Vec3 at, long due) {
    }

    private static final java.util.List<PendingDefeat> PENDING_DEFEATS = new java.util.ArrayList<>();

    /**
     * An autopilot block of a wild mech went away. Sable moves blocks to a new sub-level when a structure splits in
     * pieces (the autopilot comes back there with the same wild id), so only count a defeat if it has not come back
     * a moment later.
     */
    private static void defeatLater(ServerLevel level, long id, Vec3 at) {
        PENDING_DEFEATS.add(new PendingDefeat(level, id, at, level.getGameTime() + 20));
    }

    /** The server stopped: nothing of its worlds is kept. */
    public static void forgetAll() {
        PENDING_DEFEATS.clear();
        LOADED_WILD.clear();
    }

    /** Called every server tick. */
    public static void tickPendingDefeats() {
        if (PENDING_DEFEATS.isEmpty()) {
            return;
        }
        for (java.util.Iterator<PendingDefeat> it = PENDING_DEFEATS.iterator(); it.hasNext(); ) {
            PendingDefeat d = it.next();
            if (d.level().getGameTime() < d.due()) {
                continue;
            }
            it.remove();
            boolean moved = false;
            for (AutopilotBlockEntity be : LOADED_WILD) {
                if (be.level == d.level() && !be.isRemoved() && be.wild && be.wildId == d.id()) {
                    moved = true;
                    break;
                }
            }
            if (!moved) {
                announceDefeat(d.level(), d.id(), d.at());
            }
        }
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && !level.isClientSide) {
            LOADED_WILD.add(this);
            gunTimer = worldPosition.hashCode() & 3;   // not every walker's guns in the same tick
        }
    }

    /**
     * Wild aggressive mechs: spot a player within AGGRO_RANGE and chase them. If the player gets AGGRO_LEASH away,
     * the mech gives up; that counts as the player fleeing, which lowers world progress (smaller mechs spawn).
     */
    private void updateChase(ServerLevel level, Vec3 mech) {
        if (chasing && chasedWalker != null) {
            Vec3 them = WalkerGuns.walkerCentre(level, chasedWalker);
            if (them == null) {
                chasing = false;   // destroyed or unloaded: not a flight
                chasedWalker = null;
            } else if (Math.hypot(them.x - mech.x, them.z - mech.z) > chaseLeash) {
                chasing = false;
                chasedWalker = null;
                chaseLeash = traits().leash();
                MechWorldData.get(level.getServer()).fled();
            }
            return;
        }
        ServerPlayer target = followed == null ? null
                : level.getPlayerByUUID(followed) instanceof ServerPlayer sp ? sp : null;
        if (chasing) {
            if (target == null || !target.isAlive() || target.isSpectator() || target.isCreative()) {
                chasing = false;   // logged out, died or not a valid target: not a flight
                followed = null;
            } else if (Math.hypot(target.getX() - mech.x, target.getZ() - mech.z) > chaseLeash) {
                chasing = false;
                followed = null;
                chaseLeash = traits().leash();
                MechWorldData.get(level.getServer()).fled();
            }
            return;
        }
        if (!traits().hunts()) {
            return;   // only chases who shot it
        }
        ServerPlayer best = null;
        double bestDist = traits().aggroRange();
        for (ServerPlayer p : level.players()) {
            if (p.isSpectator() || p.isCreative() || !p.isAlive()) {
                continue;
            }
            double d = Math.hypot(p.getX() - mech.x, p.getZ() - mech.z);
            if (d <= bestDist) {
                bestDist = d;
                best = p;
            }
        }
        if (best != null) {
            chasing = true;
            chasedWalker = null;
            followed = best.getUUID();
            route = null;
        }
    }

    /**
     * Projectiles in the walker_projectiles tag inside the mech, or about to pass through it this tick, mean
     * it is being shot at. A wild aggressive mech goes after the shooter; any other wild mech runs away.
     * Detected by looking for the shells, so it needs no code from the gun mods.
     */
    private void checkIncomingFire(ServerLevel level, SubLevel sub, Vec3 mech) {
        if (shotCooldown > 0) {
            shotCooldown--;
            return;
        }
        var bb = sub.boundingBox();
        AABB body = new AABB(bb.minX(), bb.minY(), bb.minZ(), bb.maxX(), bb.maxY(), bb.maxZ()).inflate(1);
        for (Projectile shell : level.getEntitiesOfClass(Projectile.class, body.inflate(SHELL_SEARCH),
                AutopilotBlockEntity::isCannonShell)) {
            Vec3 from = shell.position();
            Vec3 to = from.add(shell.getDeltaMovement());
            if (shell.tickCount <= 3 && body.contains(from)) {
                continue;   // just fired from inside this walker: one of its own
            }
            if (body.contains(from) || body.clip(from, to).isPresent()) {
                onShot(level, mech, shell, sub);
                shotCooldown = 20;
                return;
            }
        }
    }

    /**
     * Entity types a walker notices being shot with: the entity type tag letitwalk_autopilot:walker_projectiles
     * (Create Big Cannons shells and WariumCE bullets, shells, rockets and missiles by default; datapacks add more).
     */
    public static final net.minecraft.tags.TagKey<net.minecraft.world.entity.EntityType<?>> WALKER_PROJECTILES =
            net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ENTITY_TYPE,
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("letitwalk_autopilot", "walker_projectiles"));

    private static boolean isCannonShell(Entity e) {
        return e.getType().is(WALKER_PROJECTILES);
    }

    private void onShot(ServerLevel level, Vec3 mech, Projectile shell, SubLevel sub) {
        java.util.UUID attacker = WalkerGuns.shooter(level, shell, sub);
        if (!wild) {
            if (attacker != null && traits().fightsBack()) {
                WalkerGuns.provoke(level, sub, attacker);
            }
            return;
        }
        if (attacker != null) {
            Vec3 them = WalkerGuns.walkerCentre(level, attacker);
            if (traits().fightsBack()) {
                // Shot by a walker: go after that walker and fight it.
                WalkerGuns.provoke(level, sub, attacker);
                chasing = true;
                chasedWalker = attacker;
                followed = null;
                chaseLeash = Math.max(traits().leash(),
                        them == null ? 0 : Math.hypot(them.x - mech.x, them.z - mech.z) + 32);
                route = null;
                return;
            }
            if (them != null) {
                fleeFrom = them;
                fleeTicks = traits().fleeTicks();
                wanderPoint = null;
                pauseTicks = 0;
                route = null;
                return;
            }
        }
        ServerPlayer shooter = shell.getOwner() instanceof ServerPlayer sp ? sp : null;
        if (shooter == null) {
            // Cannons fired by contraptions often have no owner: blame the nearest player.
            shooter = nearestPlayer(level, mech, SHOOTER_SEARCH);
        }
        Vec3 source = shooter != null ? shooter.position()
                : shell.position().subtract(shell.getDeltaMovement().normalize().scale(32));
        if (traits().fightsBack()) {
            if (shooter != null && !shooter.isCreative() && !shooter.isSpectator()) {
                chasing = true;
                chasedWalker = null;
                followed = shooter.getUUID();
                // Shot from far away: chase from there, and only count a flight once they get well beyond it.
                chaseLeash = Math.max(traits().leash(),
                        Math.hypot(shooter.getX() - mech.x, shooter.getZ() - mech.z) + 32);
                route = null;
            }
        } else {
            fleeFrom = source;
            fleeTicks = traits().fleeTicks();
            wanderPoint = null;
            pauseTicks = 0;
            route = null;
        }
    }

    /** How close counts as "arrived" at a wander point: 2.5 blocks, or a third of a big mech's size. */
    private static double wanderArrive(double size) {
        return Math.max(WANDER_ARRIVE, size / 3);
    }

    /** The player bound by the Player ID in this autopilot, or null. */
    private java.util.UUID cardPlayer() {
        return playerId.isEmpty() ? null : dev.letitwalkautopilot.item.PlayerIdItem.boundPlayer(playerId);
    }

    /** The Player ID inside, or an empty stack. */
    public net.minecraft.world.item.ItemStack playerId() {
        return playerId;
    }

    /** Puts a Player ID in (or takes it out with an empty stack) and returns the one that was there. */
    public net.minecraft.world.item.ItemStack swapPlayerId(net.minecraft.world.item.ItemStack stack) {
        net.minecraft.world.item.ItemStack old = playerId;
        playerId = stack;
        followed = null;
        setChanged();
        if (level != null) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);   // the client knows it is in
        }
        return old;
    }

    /**
     * True if the player is on or inside the mech: within its bounding box, or standing up to 3 blocks above it.
     * Following them then would only make the mech turn in circles under them.
     */
    private static boolean isOnMech(ServerPlayer player, SubLevel sub) {
        var box = sub.boundingBox();
        Vec3 p = player.position();
        return p.x >= box.minX() - 0.5 && p.x <= box.maxX() + 0.5
                && p.z >= box.minZ() - 0.5 && p.z <= box.maxZ() + 0.5
                && p.y >= box.minY() - 1 && p.y <= box.maxY() + 3;
    }

    private Vec3 resolveTarget(ServerLevel level, Vec3 mech, Vec3 forward, SubLevel sub) {
        switch (activeMode()) {
            case MODE_FOLLOW: {
                if (wild && chasedWalker != null) {
                    // Chasing the walker that shot it: close in until its guns reach, then stand and shoot.
                    return WalkerGuns.pursuit(level, sub);
                }
                ServerPlayer player = followed == null ? null
                        : level.getPlayerByUUID(followed) instanceof ServerPlayer sp ? sp : null;
                if (wild) {
                    // Chasing: updateChase picked the player and decides when to give up.
                    if (player == null) {
                        return null;
                    }
                } else if (cardPlayer() != null) {
                    // A Player ID is in: follow only that player, and wait while they are away.
                    player = level.getPlayerByUUID(cardPlayer()) instanceof ServerPlayer sp && !sp.isSpectator()
                            ? sp : null;
                    followed = player == null ? null : player.getUUID();
                } else if (player == null || player.isSpectator()) {
                    // A friendly mech is force-loaded, so it keeps its player at any distance. It only picks someone
                    // new if that player left, changed dimension or became a spectator.
                    player = nearestPlayer(level, mech, FOLLOW_PICK);
                    followed = player == null ? null : player.getUUID();
                }
                if (player == null || isOnMech(player, sub)) {
                    return null;   // nobody to follow, or they are riding it: stand still instead of spinning
                }
                Vec3 p = player.position();
                double size = Math.max(2.0, Steering.size(sub));
                double avoid = traits().avoidPlayers();
                if (avoid > 0 && p.distanceTo(mech) < Math.max(avoid, size)) {
                    // Flee: aim the other way.
                    Vec3 away = mech.subtract(p);
                    return mech.add(away.normalize().scale(Math.max(12, size * 2)));
                }
                return p;
            }
            case MODE_WANDER: {
                double keepAway = wild ? traits().avoidPlayers() : 0;
                if (keepAway > 0) {
                    // Wild and shy: walks away from any player who comes close.
                    ServerPlayer close = nearestPlayer(level, mech, Math.max(keepAway, Steering.size(sub)));
                    if (close != null && !close.isSpectator() && !isOnMech(close, sub)) {
                        wanderPoint = null;
                        Vec3 away = Steering.horizontal(mech.subtract(close.position()));
                        return mech.add(away.scale(Math.max(12, Steering.size(sub) * 2)));
                    }
                }
                // Walk to a point, then stand still for a few seconds before picking the next one.
                if (pauseTicks > 0) {
                    pauseTicks--;
                    return null;
                }
                // Everything scales with the mech's size, so a big mech takes long strides between fewer stops
                // instead of shuffling a few blocks and turning on the spot.
                double size = Math.max(2.0, Steering.size(sub));
                double home = traits().homeRange();
                if (home > 0 && homePoint != null
                        && Math.hypot(mech.x - homePoint.x, mech.z - homePoint.z) > Math.max(home, size * 4)) {
                    return homePoint;
                }
                if (wanderPoint != null && (wanderTimer-- <= 0
                        || new Vec3(wanderPoint.x - mech.x, 0, wanderPoint.z - mech.z).length() < wanderArrive(size))) {
                    wanderPoint = null;
                    pauseTicks = 60 + level.random.nextInt(100);
                    return null;
                }
                if (wanderPoint == null) {
                    Vec3 centre = home > 0 && homePoint != null ? homePoint : mech;
                    double angle = level.random.nextDouble() * Math.PI * 2;
                    double radius = home > 0
                            ? Math.max(4, size) * (1 + level.random.nextDouble())          // 1-2 sizes from home
                            : Math.max(8, size * 2) * (1 + level.random.nextDouble() * 0.75); // 2-3.5 sizes away
                    wanderPoint = centre.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
                    wanderTimer = 600 + (int) (radius * 20);   // more time for longer walks
                }
                return wanderPoint;
            }
            default:
                return null;
        }
    }

    /** The configured direction: only its sign counts. */
    private static double turnSign() {
        return AutopilotConfig.TURN_SIGN.get() < 0 ? -1 : 1;
    }

    /** Sends this tick's input. Walking speed is capped at gear 1 and never above what the shaft's RPM allows. */
    private void drive(WalkerCoreBlockEntity core, ServerLevel level, int forward, double turn) {
        long now = level.getGameTime();
        if (core.lastInputTime == now) {
            // A pilot already sent input this tick, so a player has control. Yield for a moment after they stop.
            yieldUntil = now + PILOT_YIELD_TICKS;
        }
        if (now < yieldUntil) {
            lastTurnTime = 0;   // the pilot's turn, not ours: start measuring over afterwards
            return;
        }
        int gear = Math.min(gearWanted, WalkerBrain.maxGear(core.getSpeed()));
        int bits = (forward > 0 ? WalkerBrain.KEY_FORWARD : 0) | (gear << WalkerBrain.GEAR_SHIFT);
        core.receiveInput(bits, level.getGameTime());
        if (turn != 0) {
            core.receiveTurn(turn);
        }
    }

    /** Output on the four sides: 15 on the side facing the target, falling to 0 at 90 degrees away. */
    private void updateSignals(SubLevel sub, Vec3 forward, Vec3 toTarget) {
        if (--signalTimer > 0) {
            return;
        }
        signalTimer = 4;
        double relTarget = Steering.signedAngle(forward, toTarget);
        Direction[] sides = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            Vec3 n = sub.logicalPose().transformNormal(Vec3.atLowerCornerOf(sides[i].getNormal()));
            double relSide = Steering.signedAngle(forward, n);
            double diff = Math.abs(Steering.wrap(relTarget - relSide));
            out[i] = (int) Math.round(15 * Math.max(0, 1 - diff / (Math.PI / 2)));
        }
        setSignals(out[0], out[1], out[2], out[3]);
    }

    private void setSignals(int n, int e, int s, int w) {
        if (signals[0] == n && signals[1] == e && signals[2] == s && signals[3] == w) {
            return;
        }
        signals[0] = n;
        signals[1] = e;
        signals[2] = s;
        signals[3] = w;
        if (level != null) {
            level.updateNeighborsAt(worldPosition, getBlockState().getBlock());
        }
    }

    /**
     * The guns' own targeting. Guard: always, even with a pilot on board. Weapons Control: never (the pilot's lock is
     * handled by PilotWeapons). Otherwise only when Aggressive, and only while nobody pilots the walker.
     */
    private void tickGuns(ServerLevel level) {
        boolean guard = mode == MODE_GUARD && !wild;
        if (mode == MODE_WEAPONS || !traits().firesGuns() && !guard) {
            return;
        }
        if (linkedCore == null || !isCore(level, linkedCore)) {
            if (--gunLinkTimer > 0) {
                return;
            }
            gunLinkTimer = 10;
            linkedCore = findCore(level);
        }
        if (linkedCore == null || !(level.getBlockEntity(linkedCore) instanceof WalkerCoreBlockEntity core)
                || !core.isAssembled()) {
            return;
        }
        boolean piloted = dev.letitwalkautopilot.weapon.WalkerPilots.pilot(level, core) != null;
        dev.letitwalkautopilot.weapon.WalkerGuns.tick(level, core, wild, true, !piloted || guard);
    }

    private static ServerPlayer nearestPlayer(ServerLevel level, Vec3 from, double radius) {
        ServerPlayer best = null;
        double bestDist = radius * radius;
        for (ServerPlayer p : level.players()) {
            double d = p.position().distanceToSqr(from);
            if (d <= bestDist) {
                bestDist = d;
                best = p;
            }
        }
        return best;
    }

    private boolean isCore(ServerLevel level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof WalkerCoreBlockEntity;
    }

    private BlockPos findCore(ServerLevel level) {
        // On a walker: the core anywhere on the same body. Otherwise (not assembled yet): a core close by.
        SubLevel own = Sable.HELPER.getContaining(level, worldPosition);
        if (own != null) {
            WalkerCoreBlockEntity found = dev.letitwalkautopilot.util.PlotScan.find(own, WalkerCoreBlockEntity.class,
                    WalkerCoreBlockEntity::isAssembled);
            if (found != null) {
                return found.getBlockPos().immutable();
            }
            return null;
        }
        for (BlockPos p : BlockPos.betweenClosed(worldPosition.offset(-LINK_RADIUS, -LINK_RADIUS, -LINK_RADIUS),
                worldPosition.offset(LINK_RADIUS, LINK_RADIUS, LINK_RADIUS))) {
            if (level.getBlockEntity(p) instanceof WalkerCoreBlockEntity core && core.isAssembled()) {
                return p.immutable();
            }
        }
        return null;
    }

    @Override
    public void onChunkUnloaded() {
        chunkUnloading = true;
        super.onChunkUnloaded();
    }

    @Override
    public void setRemoved() {
        // Broken or replaced (not just unloaded): release the force-load so the mech is not kept loaded forever.
        if (!chunkUnloading && level instanceof ServerLevel serverLevel) {
            // Only a real break counts as a defeat (the block is gone), not the chunk unloading.
            if (wild && serverLevel.isLoaded(worldPosition)
                    && !serverLevel.getBlockState(worldPosition).is(getBlockState().getBlock())) {
                wild = false;
                defeatLater(serverLevel, wildId, Steering.worldCenter(serverLevel, worldPosition));
            }
            plan = null;
            tripStage = TRIP_NONE;
            releaseForceLoad(serverLevel);
        }
        LOADED_WILD.remove(this);
        super.setRemoved();
    }

    // ---------------------------------------------------------------- save / sync

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("Mode", mode);
        tag.putInt("Behavior", behavior());
        tag.putString("BehaviorName", behavior);
        if (!playerId.isEmpty()) {
            tag.put("PlayerId", playerId.save(registries));
        }
        if (wild) {
            tag.putBoolean("Wild", true);
            tag.putLong("WildId", wildId);
            tag.putInt("WildSize", wildSize);
        }
        if (homePoint != null) {
            CompoundTag home = new CompoundTag();
            home.putDouble("X", homePoint.x);
            home.putDouble("Y", homePoint.y);
            home.putDouble("Z", homePoint.z);
            home.putLong("Block", worldPosition.asLong());   // a copy of this build has its own home
            tag.put("Home", home);
        }
        if (plan != null && tripStage != TRIP_NONE) {
            tag.put("Plan", plan.toTag());
            tag.putInt("TripStage", tripStage);
            tag.putInt("TripTimer", tripTimer);
            tag.putInt("TripIndex", tripIndex);
            if (tripStart != null) {
                tag.putDouble("TripStartX", tripStart.x);
                tag.putDouble("TripStartY", tripStart.y);
                tag.putDouble("TripStartZ", tripStart.z);
            }
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        mode = tag.getInt("Mode");
        behavior = tag.contains("BehaviorName") ? tag.getString("BehaviorName")
                : dev.letitwalkautopilot.data.WalkerBehaviors.BUILT_IN.get(
                        Mth.clamp(tag.getInt("Behavior"), BEHAVIOR_PASSIVE, BEHAVIOR_GUARDIAN));
        if (tag.getBoolean("GunOverride") && mode == MODE_OFF) {
            mode = MODE_WEAPONS;   // saved before Weapons Control replaced the Gun Override switch
        }
        mode = Mth.clamp(mode, MODE_OFF, MODE_GUARD);
        playerId = tag.contains("PlayerId")
                ? net.minecraft.world.item.ItemStack.parse(registries, tag.getCompound("PlayerId"))
                        .orElse(net.minecraft.world.item.ItemStack.EMPTY)
                : net.minecraft.world.item.ItemStack.EMPTY;
        wild = tag.getBoolean("Wild");
        wildId = tag.getLong("WildId");
        wildSize = tag.getInt("WildSize");
        CompoundTag home = tag.getCompound("Home");
        homePoint = tag.contains("Home") && home.getLong("Block") == worldPosition.asLong()
                ? new Vec3(home.getDouble("X"), home.getDouble("Y"), home.getDouble("Z")) : null;
        if (tag.contains("Plan")) {
            plan = WalkerPlanData.fromTag(tag.getCompound("Plan"));
            tripStage = Mth.clamp(tag.getInt("TripStage"), TRIP_NONE, TRIP_RETURN);
            if (tripStage == TRIP_ROUTE && plan.patrolNodes().isEmpty()) {
                tripStage = plan.isAttack() ? TRIP_ATTACK : TRIP_RETURN;
            }
            tripTimer = tag.getInt("TripTimer");
            tripIndex = tag.getInt("TripIndex");
            tripStart = tag.contains("TripStartX")
                    ? new Vec3(tag.getDouble("TripStartX"), tag.getDouble("TripStartY"), tag.getDouble("TripStartZ"))
                    : null;
        } else {
            plan = null;
            tripStage = TRIP_NONE;
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
