package dev.letitwalkautopilot.ant;

import com.simibubi.create.content.logistics.box.PackageEntity;
import com.simibubi.create.content.logistics.box.PackageItem;
import com.simibubi.create.content.logistics.packagePort.frogport.FrogportBlockEntity;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import org.joml.Vector3f;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The Courier Ant: a small mob that climbs any surface, picks up Create packages lying around and carries them on its
 * back to its home frogport (the frogport whose address it was given). With nothing to do, an ant without a name
 * follows its player; a named one waits where it is.
 * <p>
 * It does not use vanilla movement. While it stands on a surface it moves along waypoints from {@link SurfacePath}.
 * It walks either in the world or on a Sable sub-level (see {@link AntFrame}): on a sub-level its position, "up" and
 * facing are kept in the sub-level's own coordinates, so it rides along as the structure moves, and it steps across
 * between the world and a structure when what it is going to is on the other one.
 * <p>
 * The server only moves the body. The legs ({@link AntLegs}) and idle looking ({@link AntLook}) run on the client.
 */
public class CourierAnt extends PathfinderMob {
    /** Surface normal and facing, in the frame's coordinates. */
    private static final EntityDataAccessor<Vector3f> DATA_UP =
            SynchedEntityData.defineId(CourierAnt.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Vector3f> DATA_FORWARD =
            SynchedEntityData.defineId(CourierAnt.class, EntityDataSerializers.VECTOR3);
    /** The sub-level it stands on, if any. */
    private static final EntityDataAccessor<Optional<UUID>> DATA_FRAME =
            SynchedEntityData.defineId(CourierAnt.class, EntityDataSerializers.OPTIONAL_UUID);
    /** On a sub-level: position relative to the plot's centre block (small, so a float is precise enough). */
    private static final EntityDataAccessor<Vector3f> DATA_LOCAL =
            SynchedEntityData.defineId(CourierAnt.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<ItemStack> DATA_CARRIED =
            SynchedEntityData.defineId(CourierAnt.class, EntityDataSerializers.ITEM_STACK);
    /** The dye colour of the ant's back (DyeColor id), or -1 for its own colour. */
    private static final EntityDataAccessor<Byte> DATA_COLOR =
            SynchedEntityData.defineId(CourierAnt.class, EntityDataSerializers.BYTE);

    private static final double PICKUP_REACH = 0.9;
    private static final double DELIVER_REACH = 1.6;
    private static final double TRANSFER_REACH = 1.3;
    private static final int MAX_PATH_NODES = 6000;
    private static final double FOLLOW_START = 4.0;
    private static final double FOLLOW_STOP = 2.5;
    /** Ticks walking straight can be stuck before the planned path takes over. */
    private static final int STUCK_LIMIT = 10;
    /** Walking straight is also stuck when it gets less than PROGRESS_MIN blocks in PROGRESS_TICKS (going back and
     * forth around an edge, say). */
    private static final int PROGRESS_TICKS = 30;
    private static final double PROGRESS_MIN = 0.6;
    /** A package it cannot reach in this many ticks is left alone for IGNORE_TICKS. */
    private static final int CHASE_LIMIT = 600;
    private static final int IGNORE_TICKS = 1200;

    // Server state
    private String address = "";
    /** The player it follows when it has nothing to carry: whoever placed it or last set its address. */
    private UUID owner;
    private BlockPos home;
    private UUID targetPackage;
    private List<SurfacePath.Waypoint> path;
    private int pathIndex;
    private Vec3 pathGoal;
    private int searchCooldown;
    private int repathCooldown;
    private int homeCheckCooldown;
    /** The surface it stood on last tick. */
    private SurfacePath.Node standing;
    /** After loading: whether the structure it stands on has been there yet, and how long it has been waited for. */
    private boolean frameSeen;
    private int frameWait;
    private static final int FRAME_WAIT = 100;
    /** Path searches that found nothing in a row, and where to: each waits longer, until the goal moves. */
    private int failedSearches;
    private Vec3 failedGoal;
    private static final int MAX_SEARCH_WAIT = 400;
    private boolean falling;
    private boolean following;
    private int stuckTicks;
    private Vec3 progressFrom;
    private UUID progressFrame;
    private int progressTicks;
    private int chaseTicks;
    private final java.util.Map<UUID, Long> ignored = new java.util.HashMap<>();
    /** Position in the frame's coordinates (the world's, or the sub-level's plot). */
    private Vec3 local;

    // Client state (smoothed orientation, legs and looking), all in the frame's coordinates
    private Vec3 upSmooth = new Vec3(0, 1, 0);
    private Vec3 upPrev = upSmooth;
    private Vec3 forwardSmooth = new Vec3(0, 0, 1);
    private Vec3 forwardPrev = forwardSmooth;
    private Vec3 localNow;
    private Vec3 localPrev;
    private UUID clientFrame;
    private AntLegs legs;
    private AntLook look;

    public CourierAnt(EntityType<? extends CourierAnt> type, Level level) {
        super(type, level);
        setNoGravity(true);
        noPhysics = true;
        setPersistenceRequired();
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 8.0)
                .add(Attributes.MOVEMENT_SPEED, 0.25);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_UP, new Vector3f(0, 1, 0));
        builder.define(DATA_FORWARD, new Vector3f(0, 0, 1));
        builder.define(DATA_FRAME, Optional.empty());
        builder.define(DATA_LOCAL, new Vector3f());
        builder.define(DATA_CARRIED, ItemStack.EMPTY);
        builder.define(DATA_COLOR, (byte) -1);
    }

    // ---------------------------------------------------------------- accessors

    public String getAddress() {
        return address;
    }

    /** Naming the ant (in its screen or with a name tag) sets its address, like naming a frogport. */
    @Override
    public void setCustomName(net.minecraft.network.chat.Component name) {
        super.setCustomName(name);
        if (!level().isClientSide) {
            setAddress(name == null ? "" : name.getString());
        }
    }

    public void setAddress(String address) {
        this.address = address == null ? "" : address.trim();
        this.home = null;
        this.path = null;
        this.homeCheckCooldown = 0;
    }

    public void setOwner(UUID owner) {
        this.owner = owner;
    }

    public int getColor() {
        return entityData.get(DATA_COLOR);
    }

    public void setColor(int color) {
        entityData.set(DATA_COLOR, (byte) (color >= 0 && color < 16 ? color : -1));
    }

    public ItemStack getCarried() {
        return entityData.get(DATA_CARRIED);
    }

    public void setCarried(ItemStack stack) {
        entityData.set(DATA_CARRIED, stack);
    }

    /** Surface normal in the frame's coordinates. */
    public Vec3 getUp() {
        return new Vec3(entityData.get(DATA_UP));
    }

    /** Facing in the frame's coordinates. */
    public Vec3 getForward() {
        return new Vec3(entityData.get(DATA_FORWARD));
    }

    /** The sub-level it walks on, or null for the world. */
    public UUID getFrame() {
        return entityData.get(DATA_FRAME).orElse(null);
    }

    public void setOrientation(Vec3 up, Vec3 forward) {
        entityData.set(DATA_UP, up.normalize().toVector3f());
        entityData.set(DATA_FORWARD, forward.normalize().toVector3f());
        upSmooth = upPrev = up.normalize();
        forwardSmooth = forwardPrev = forward.normalize();
    }

    /** Places the ant in a frame: on a sub-level (local = plot coordinates) or in the world (sub = null). */
    public void attach(SubLevel sub, Vec3 localPos, Vec3 up, Vec3 forward) {
        entityData.set(DATA_FRAME, Optional.ofNullable(AntFrame.id(sub)));
        local = localPos;
        setOrientation(up, forward);
        syncPosition(sub);
    }

    // ---------------------------------------------------------------- tick

    @Override
    public void tick() {
        if (!level().isClientSide) {
            serverStep();
        }
        super.tick();
        if (level().isClientSide) {
            clientStep();
        }
    }

    @Override
    public void travel(Vec3 input) {
        if (falling) {
            super.travel(input);
        }
    }

    private void serverStep() {
        if (falling) {
            noPhysics = false;
            setNoGravity(false);
            if (!onGround()) {
                return;
            }
            falling = false;
            AntFrame.Spot spot = AntFrame.surfaceAt(level(), position(), new Vec3(0, 1, 0), 1.5);
            if (spot == null) {
                attach(null, position(), new Vec3(0, 1, 0), horizontal(getForward()));
            } else {
                Pose3dc pose = AntFrame.pose(spot.sub());
                attach(spot.sub(), spot.node().point(), Vec3.atLowerCornerOf(spot.node().face().getNormal()),
                        onPlane(AntFrame.normalToLocal(pose, horizontal(getForward())), spot.node().face()));
            }
        }
        noPhysics = true;
        setNoGravity(true);
        setDeltaMovement(Vec3.ZERO);
        fallDistance = 0;

        UUID frameId = getFrame();
        SubLevel sub = AntFrame.find(level(), frameId);
        if (frameId != null && sub == null && !frameSeen && ++frameWait < FRAME_WAIT) {
            return;   // just loaded, and the structure it stands on is still loading
        }
        frameSeen = true;
        if (frameId != null && sub == null) {
            // The structure is gone.
            entityData.set(DATA_FRAME, Optional.empty());
            startFalling();
            return;
        }
        if (sub == null || local == null) {
            local = sub == null ? position() : AntFrame.toLocal(AntFrame.pose(sub), position());
        }

        SurfacePath.Node here = standing;
        if (here == null || here.face() != AntFrame.nearest(getUp()) || here.point().distanceToSqr(local) > 0.5
                || !SurfacePath.standable(level(), here.pos(), here.face())) {
            here = standing = SurfacePath.nearest(level(), local, AntFrame.nearest(getUp()));
        }
        if (here == null || here.point().distanceToSqr(local) > 1.5 * 1.5) {
            startFalling();
            return;
        }

        if (address.isEmpty()) {
            follow(here, sub);   // nowhere to take a package
        } else if (!getCarried().isEmpty()) {
            deliver(here, sub);
        } else {
            collect(here, sub);
        }
        sub = AntFrame.find(level(), getFrame());   // a step across may have changed it
        followPath();
        syncPosition(sub);
    }

    /** Puts the entity where its local position is in the world, and syncs the local position on sub-levels. */
    private void syncPosition(SubLevel sub) {
        if (local == null) {
            return;
        }
        if (sub == null) {
            setPos(local);
        } else {
            setPos(AntFrame.toWorld(AntFrame.pose(sub), local));
            BlockPos centre = sub.getPlot().getCenterBlock();
            entityData.set(DATA_LOCAL, local.subtract(Vec3.atLowerCornerOf(centre)).toVector3f());
        }
    }

    private void startFalling() {
        SubLevel sub = AntFrame.find(level(), getFrame());
        if (sub != null) {
            Pose3dc pose = AntFrame.pose(sub);
            entityData.set(DATA_UP, AntFrame.normalToWorld(pose, getUp()).toVector3f());
            entityData.set(DATA_FORWARD, AntFrame.normalToWorld(pose, getForward()).toVector3f());
        }
        entityData.set(DATA_FRAME, Optional.empty());
        local = null;
        falling = true;
        path = null;
        noPhysics = false;
        setNoGravity(false);
    }

    private void collect(SurfacePath.Node here, SubLevel sub) {
        PackageEntity target = targetPackage == null ? null
                : ((ServerLevel) level()).getEntity(targetPackage) instanceof PackageEntity p && p.isAlive() ? p : null;
        if (target == null && --searchCooldown <= 0) {
            searchCooldown = 20;
            target = findPackage();
            targetPackage = target == null ? null : target.getUUID();
            path = null;
        }
        if (target == null) {
            targetPackage = null;
            chaseTicks = 0;
            follow(here, sub);
            return;
        }
        if (target.position().distanceTo(position()) < PICKUP_REACH) {
            setCarried(target.getBox().copy());
            target.discard();
            targetPackage = null;
            chaseTicks = 0;
            path = null;
            return;
        }
        if (++chaseTicks > CHASE_LIMIT) {
            // Could not get to it: leave it for a while and look for another.
            ignored.put(target.getUUID(), level().getGameTime() + IGNORE_TICKS);
            targetPackage = null;
            chaseTicks = 0;
            path = null;
            return;
        }
        following = false;
        approach(here, sub, target.position(), AntFrame.frameAt(level(), target.position()), PICKUP_REACH - 0.2);
    }

    /**
     * Walks after its owner while idle, stopping a couple of blocks away. Only an ant without a name follows: a
     * named one has a home frogport and waits for packages instead.
     */
    private void follow(SurfacePath.Node here, SubLevel sub) {
        if (hasCustomName() && !getCustomName().getString().isBlank()) {
            if (following) {
                following = false;
                path = null;
                stuckTicks = 0;
            }
            return;
        }
        Player player = owner == null ? null : level().getPlayerByUUID(owner);
        if (player == null || player.isSpectator()) {
            return;
        }
        double dist = player.position().distanceTo(position());
        if (dist > AutopilotConfig.ANT_DELIVERY_RANGE.get()) {
            return;
        }
        if (dist < FOLLOW_STOP) {
            path = null;
            following = false;
            stuckTicks = 0;
            return;
        }
        if (dist <= FOLLOW_START && path == null && !following) {
            return;
        }
        following = true;
        approach(here, sub, player.position(), AntFrame.frameAt(level(), player.position()), FOLLOW_STOP - 0.5);
    }

    /**
     * Heads for a world point. It walks straight at it over whatever surfaces are in the way, and plans a path
     * instead when the point is on another structure (or off it) or walking straight stops getting anywhere.
     */
    private void approach(SurfacePath.Node here, SubLevel sub, Vec3 targetWorld, UUID targetFrame, double reach) {
        if (path != null || !Objects.equals(targetFrame, AntFrame.id(sub)) || stuckTicks > STUCK_LIMIT) {
            if (path == null && stuckTicks > STUCK_LIMIT && failedSearches == 0) {
                repathCooldown = 0;
            }
            goTo(here, sub, targetWorld, targetFrame, reach);
            if (path != null || stuckTicks > STUCK_LIMIT) {
                // On a planned path, or no path either: then try walking straight again for a while.
                stuckTicks = 0;
                resetProgress(sub);
            }
            return;
        }
        Vec3 target = AntFrame.toLocal(AntFrame.pose(sub), targetWorld);
        SurfaceWalker.Step step = SurfaceWalker.step(level(), local, AntFrame.nearest(getUp()), getForward(), target,
                AutopilotConfig.ANT_SPEED.get());
        local = step.pos();
        entityData.set(DATA_UP, Vec3.atLowerCornerOf(step.up().getNormal()).toVector3f());
        entityData.set(DATA_FORWARD, step.forward().toVector3f());
        stuckTicks = step.blocked() ? stuckTicks + 1 : Math.max(0, stuckTicks - 1);

        // Moving but getting nowhere (around and around an edge) is stuck too.
        if (progressFrom == null || !Objects.equals(progressFrame, AntFrame.id(sub))) {
            resetProgress(sub);
        } else if (++progressTicks >= PROGRESS_TICKS) {
            if (local.distanceTo(progressFrom) < PROGRESS_MIN && target.distanceTo(local) > reach + 0.5) {
                stuckTicks = STUCK_LIMIT + 1;
            }
            resetProgress(sub);
        }
    }

    private void resetProgress(SubLevel sub) {
        progressFrom = local;
        progressFrame = AntFrame.id(sub);
        progressTicks = 0;
    }

    private PackageEntity findPackage() {
        double radius = AutopilotConfig.ANT_SEARCH_RADIUS.get();
        List<PackageEntity> found = level().getEntitiesOfClass(PackageEntity.class, getBoundingBox().inflate(radius),
                p -> p.isAlive() && (p.onGround() || p.getDeltaMovement().lengthSqr() < 0.01)
                        && PackageItem.isPackage(p.getBox()));
        List<CourierAnt> others = level().getEntitiesOfClass(CourierAnt.class, getBoundingBox().inflate(radius * 2),
                a -> a != this && a.targetPackage != null);
        long now = level().getGameTime();
        ignored.values().removeIf(until -> until <= now);
        // A package for its own frogport is already where it is going: the port would not send it anywhere.
        String port = home != null && level().getBlockEntity(home) instanceof FrogportBlockEntity be
                && be.addressFilter != null && !be.addressFilter.isBlank() ? be.addressFilter : address;
        PackageEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (PackageEntity p : found) {
            if (ignored.containsKey(p.getUUID())
                    || PackageItem.matchAddress(p.getBox(), port)
                    || others.stream().anyMatch(a -> p.getUUID().equals(a.targetPackage))) {
                continue;
            }
            double d = p.distanceToSqr(this);
            if (d < bestDist) {
                bestDist = d;
                best = p;
            }
        }
        return best;
    }

    private void deliver(SurfacePath.Node here, SubLevel sub) {
        if (address.isEmpty()) {
            return;
        }
        if (--homeCheckCooldown <= 0) {
            homeCheckCooldown = 100;
            BlockPos found = findHome();
            if (found == null || !found.equals(home)) {
                path = null;
            }
            home = found;
        }
        if (home == null) {
            return;
        }
        Vec3 centre = AntFrame.worldCenter(level(), home);
        if (centre.distanceTo(position()) < DELIVER_REACH) {
            IItemHandler handler = level().getCapability(Capabilities.ItemHandler.BLOCK, home, null);
            if (handler != null) {
                ItemStack rest = getCarried().copy();
                for (int i = 0; i < handler.getSlots() && !rest.isEmpty(); i++) {
                    rest = handler.insertItem(i, rest, false);
                }
                if (!rest.isEmpty() && level().getBlockEntity(home) instanceof FrogportBlockEntity port
                        && port.addressFilter != null && PackageItem.matchAddress(rest, port.addressFilter)) {
                    // Addressed to this very port, which takes such packages only as arrived ones.
                    for (int i = 0; i < port.inventory.getSlots() && !rest.isEmpty(); i++) {
                        rest = port.inventory.insertItem(i, rest, false);
                    }
                }
                setCarried(rest);
                if (rest.isEmpty()) {
                    path = null;
                }
            }
            return;
        }
        approach(here, sub, centre, AntFrame.id(AntFrame.containing(level(), home)), DELIVER_REACH - 0.2);
    }

    /** The frogport with this ant's address within delivery range, in the world or on a sub-level. */
    private BlockPos findHome() {
        int range = AutopilotConfig.ANT_DELIVERY_RANGE.get();
        double[] bestDist = {(double) range * range};
        BlockPos[] best = {null};
        Consumer<LevelChunk> scan = chunk -> {
            for (BlockEntity be : chunk.getBlockEntities().values()) {
                if (be instanceof FrogportBlockEntity port && matches(port.addressFilter)) {
                    double d = AntFrame.worldCenter(level(), be.getBlockPos()).distanceToSqr(position());
                    if (d < bestDist[0]) {
                        bestDist[0] = d;
                        best[0] = be.getBlockPos();
                    }
                }
            }
        };
        ChunkPos centre = chunkPosition();
        int chunks = (range >> 4) + 1;
        for (int cx = -chunks; cx <= chunks; cx++) {
            for (int cz = -chunks; cz <= chunks; cz++) {
                if (level().hasChunk(centre.x + cx, centre.z + cz)) {
                    scan.accept(level().getChunk(centre.x + cx, centre.z + cz));
                }
            }
        }
        for (SubLevel sub : Sable.HELPER.getAllIntersecting(level(),
                new BoundingBox3d(new AABB(position(), position()).inflate(range)))) {
            for (PlotChunkHolder holder : sub.getPlot().getLoadedChunks()) {
                LevelChunk chunk = holder.getChunk();
                if (chunk != null) {
                    scan.accept(chunk);
                }
            }
        }
        return best[0];
    }

    private boolean matches(String filter) {
        return filter != null && !filter.isBlank()
                && (filter.trim().equalsIgnoreCase(address) || PackageItem.matchAddress(address, filter));
    }

    // ---------------------------------------------------------------- movement

    /**
     * Heads for a world point. If the point is in another frame (on a structure while the ant is on the ground, or
     * the other way round) it walks as close as it can and steps across as soon as that frame's surface is in reach.
     */
    private void goTo(SurfacePath.Node here, SubLevel sub, Vec3 targetWorld, UUID targetFrame, double reach) {
        Pose3dc pose = AntFrame.pose(sub);
        boolean otherFrame = !Objects.equals(targetFrame, AntFrame.id(sub));
        if (otherFrame && tryTransfer(sub, targetFrame)) {
            return;
        }
        Vec3 target = AntFrame.toLocal(pose, targetWorld);
        if (path != null && pathGoal != null && pathGoal.distanceToSqr(target) < 0.25) {
            return;
        }
        if (failedGoal != null && failedGoal.distanceToSqr(target) > 9) {
            failedGoal = null;
            failedSearches = 0;
            repathCooldown = Math.min(repathCooldown, 20);
        }
        if (--repathCooldown > 0) {
            return;
        }
        repathCooldown = 20;
        double reachSq = reach * reach;
        double range = Math.max(AutopilotConfig.ANT_DELIVERY_RANGE.get(), AutopilotConfig.ANT_SEARCH_RADIUS.get()) + 8;
        path = SurfacePath.find(level(), here, target, n -> n.point().distanceToSqr(target) <= reachSq,
                MAX_PATH_NODES, range, otherFrame);
        pathIndex = 0;
        pathGoal = path == null ? null : target;
        if (path == null) {
            failedGoal = target;
            failedSearches++;
            repathCooldown = Math.min(MAX_SEARCH_WAIT, 20 << Math.min(5, failedSearches - 1));
        } else {
            failedGoal = null;
            failedSearches = 0;
        }
    }

    /** Steps onto the target frame's surface if one is close enough. */
    private boolean tryTransfer(SubLevel from, UUID targetFrame) {
        SubLevel to = AntFrame.find(level(), targetFrame);
        if (targetFrame != null && to == null) {
            return false;
        }
        Pose3dc fromPose = AntFrame.pose(from);
        Pose3dc toPose = AntFrame.pose(to);
        Vec3 worldUp = AntFrame.normalToWorld(fromPose, getUp());
        Vec3 worldForward = AntFrame.normalToWorld(fromPose, getForward());
        Vec3 localInTarget = AntFrame.toLocal(toPose, position());
        SurfacePath.Node node = SurfacePath.nearest(level(), localInTarget,
                AntFrame.nearest(AntFrame.normalToLocal(toPose, worldUp)));
        if (node == null || node.point().distanceTo(localInTarget) > TRANSFER_REACH) {
            return false;
        }
        attach(to, node.point(), Vec3.atLowerCornerOf(node.face().getNormal()),
                onPlane(AntFrame.normalToLocal(toPose, worldForward), node.face()));
        path = null;
        repathCooldown = 0;
        return true;
    }

    private static Vec3 onPlane(Vec3 v, Direction face) {
        Vec3 up = Vec3.atLowerCornerOf(face.getNormal());
        Vec3 f = v.subtract(up.scale(v.dot(up)));
        if (f.lengthSqr() < 1e-4) {
            f = Vec3.atLowerCornerOf((face.getAxis() == Direction.Axis.Y ? Direction.NORTH : Direction.UP).getNormal());
        }
        return f.normalize();
    }

    private void followPath() {
        if (path == null || pathIndex >= path.size()) {
            path = null;
            return;
        }
        double speed = AutopilotConfig.ANT_SPEED.get();
        Vec3 pos = local;
        Vec3 up = getUp();
        Vec3 forward = getForward();
        while (speed > 0 && pathIndex < path.size()) {
            SurfacePath.Waypoint w = path.get(pathIndex);
            Vec3 to = w.pos().subtract(pos);
            double len = to.length();
            if (len > 1e-4) {
                Vec3 flat = to.subtract(up.scale(to.dot(up)));
                if (flat.lengthSqr() > 1e-4) {
                    forward = flat.normalize();
                }
            }
            if (len <= speed) {
                pos = w.pos();
                up = w.up();
                speed -= len;
                pathIndex++;
            } else {
                pos = pos.add(to.scale(speed / len));
                speed = 0;
            }
        }
        // Keep forward on the plane of the new up.
        Vec3 f = forward.subtract(up.scale(forward.dot(up)));
        if (f.lengthSqr() < 1e-4) {
            f = getForward();
        }
        local = pos;
        entityData.set(DATA_UP, up.normalize().toVector3f());
        entityData.set(DATA_FORWARD, f.normalize().toVector3f());
        if (pathIndex >= path.size()) {
            path = null;
        }
    }

    private static Vec3 horizontal(Vec3 v) {
        Vec3 h = new Vec3(v.x, 0, v.z);
        return h.lengthSqr() < 1e-4 ? new Vec3(0, 0, 1) : h.normalize();
    }

    // ---------------------------------------------------------------- client

    private void clientStep() {
        UUID frameId = getFrame();
        SubLevel sub = AntFrame.find(level(), frameId);
        Vec3 now = sub == null ? position()
                : Vec3.atLowerCornerOf(sub.getPlot().getCenterBlock()).add(new Vec3(entityData.get(DATA_LOCAL)));
        if (!Objects.equals(frameId, clientFrame) || localNow == null) {
            // New frame: start fresh so nothing slides across the change.
            clientFrame = frameId;
            localPrev = localNow = now;
            upSmooth = upPrev = getUp();
            forwardSmooth = forwardPrev = getForward();
            legs = null;
        }
        localPrev = localNow;
        localNow = now;
        upPrev = upSmooth;
        forwardPrev = forwardSmooth;
        upSmooth = upSmooth.lerp(getUp(), 0.25).normalize();
        Vec3 f = forwardSmooth.lerp(getForward(), 0.3);
        f = f.subtract(upSmooth.scale(f.dot(upSmooth)));
        forwardSmooth = f.lengthSqr() < 1e-4 ? forwardSmooth : f.normalize();

        if (legs == null) {
            legs = new AntLegs();
        }
        Vec3 velocity = localNow.subtract(localPrev);
        legs.tick(this, localNow, upSmooth, forwardSmooth, velocity, look == null ? 0 : look.yaw(1));
        if (look == null) {
            look = new AntLook();
        }
        Pose3dc pose = AntFrame.pose(sub);
        look.tick(this, velocity.lengthSqr() > 1e-5, AntFrame.normalToWorld(pose, upSmooth),
                AntFrame.normalToWorld(pose, forwardSmooth));
    }

    /** Frame-space position this frame (client). */
    public Vec3 renderLocal(float partial) {
        if (localNow == null) {
            return position();
        }
        return localPrev.lerp(localNow, partial);
    }

    /** Frame-space up this frame (client). */
    public Vec3 renderUp(float partial) {
        return upPrev.lerp(upSmooth, partial).normalize();
    }

    /** Frame-space forward this frame (client). */
    public Vec3 renderForward(float partial) {
        return forwardPrev.lerp(forwardSmooth, partial).normalize();
    }

    public AntLook look() {
        return look;
    }

    public AntLegs legs() {
        return legs;
    }

    // ---------------------------------------------------------------- interaction

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (player.isShiftKeyDown()) {
            if (!level().isClientSide) {
                owner = player.getUUID();
                CourierAnt ant = this;
                player.openMenu(new net.minecraft.world.SimpleMenuProvider(
                                (id, inventory, p) -> new CourierAntMenu(id, inventory, ant),
                                net.minecraft.network.chat.Component.translatable("entity.letitwalk_autopilot.courier_ant")),
                        buf -> buf.writeVarInt(getId()));
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (hand == InteractionHand.MAIN_HAND && player.getItemInHand(hand).isEmpty()) {
            if (!level().isClientSide) {
                dropCarried();
                ItemStack self = CourierAntItem.of(address, getColor());
                if (hasCustomName()) {
                    self.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, getCustomName());
                }
                player.setItemInHand(hand, self);
                discard();
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        return super.mobInteract(player, hand);
    }

    private void dropCarried() {
        ItemStack carried = getCarried();
        if (!carried.isEmpty()) {
            Vec3 worldUp = AntFrame.normalToWorld(AntFrame.pose(AntFrame.find(level(), getFrame())), getUp());
            level().addFreshEntity(PackageEntity.fromItemStack(level(), position().add(worldUp.scale(0.4)), carried));
            setCarried(ItemStack.EMPTY);
        }
    }

    @Override
    protected void dropEquipment() {
        // Not loot: what it carries and the ant itself come back even with doMobLoot off.
        super.dropEquipment();
        dropCarried();
        // Drops itself, keeping its address, colour and name.
        ItemStack self = CourierAntItem.of(address, getColor());
        if (hasCustomName()) {
            self.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, getCustomName());
        }
        spawnAtLocation(self);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (source.is(DamageTypes.IN_WALL) || source.is(DamageTypeTags.IS_FALL)) {
            return false;
        }
        return super.hurt(source, amount);
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public void push(Entity entity) {
    }

    @Override
    protected void doPush(Entity entity) {
    }

    @Override
    public boolean removeWhenFarAway(double distance) {
        return false;
    }

    @Override
    public boolean onClimbable() {
        return false;
    }

    // ---------------------------------------------------------------- save

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putString("Address", address);
        tag.putByte("Color", (byte) getColor());
        if (owner != null) {
            tag.putUUID("Owner", owner);
        }
        if (!getCarried().isEmpty()) {
            tag.put("Carried", getCarried().save(registryAccess()));
        }
        Vec3 up = getUp();
        Vec3 f = getForward();
        tag.putDouble("UpX", up.x);
        tag.putDouble("UpY", up.y);
        tag.putDouble("UpZ", up.z);
        tag.putDouble("FwdX", f.x);
        tag.putDouble("FwdY", f.y);
        tag.putDouble("FwdZ", f.z);
        if (getFrame() != null && local != null) {
            tag.putUUID("Frame", getFrame());
            tag.putDouble("LocalX", local.x);
            tag.putDouble("LocalY", local.y);
            tag.putDouble("LocalZ", local.z);
        }
        if (home != null) {
            tag.put("Home", NbtUtils.writeBlockPos(home));
        }
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        setAddress(tag.getString("Address"));
        setColor(tag.contains("Color") ? tag.getByte("Color") : -1);
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        setCarried(tag.contains("Carried")
                ? ItemStack.parse(registryAccess(), tag.getCompound("Carried")).orElse(ItemStack.EMPTY)
                : ItemStack.EMPTY);
        if (tag.contains("UpX")) {
            Vec3 up = new Vec3(tag.getDouble("UpX"), tag.getDouble("UpY"), tag.getDouble("UpZ"));
            Vec3 f = new Vec3(tag.getDouble("FwdX"), tag.getDouble("FwdY"), tag.getDouble("FwdZ"));
            if (up.lengthSqr() > 0.5 && f.lengthSqr() > 0.5) {
                setOrientation(up, f);
            }
        }
        if (tag.hasUUID("Frame")) {
            // The sub-level may load after the ant; serverStep falls back to the world if it never shows up.
            entityData.set(DATA_FRAME, Optional.of(tag.getUUID("Frame")));
            local = new Vec3(tag.getDouble("LocalX"), tag.getDouble("LocalY"), tag.getDouble("LocalZ"));
        }
        NbtUtils.readBlockPos(tag, "Home").ifPresent(p -> home = p);
    }
}
