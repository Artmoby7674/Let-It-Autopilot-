package dev.letitwalkautopilot.weapon;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.compat.CreateRadarCompat;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.SubLevelHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Warium missiles for Create: Radars. A vehicle that locks onto another, and whoever launched a guided missile flying
 * at one, are shown on that vehicle's Radar Warning Receiver and set off its alarm. Picking the attacker there aims
 * the Directional Jammer at it, and its radar-guided missiles then see their target as badly as a jammed radar does:
 * off its real place, or not at all (they fly straight on). Off with {@code compat.createRadarMissiles}.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID)
public final class MissileWarnings {
    /** Missiles steered by a radar target kept in the block they were launched from: the ones a jammer throws off. */
    private static final Set<ResourceLocation> RADAR = Set.of(id("radar_spear_missile_projectile"),
            id("large_radar_missile_projectile"));
    /** Every missile that steers itself. */
    private static final Set<ResourceLocation> GUIDED = Set.of(id("radar_spear_missile_projectile"),
            id("large_radar_missile_projectile"), id("ir_missile"), id("seeker_spear_missile_projectile"),
            id("strike_spear_projectile"));
    /** How often (ticks) attackers are looked for. */
    private static final int INTERVAL = 2;
    /** A missile steering to within this many blocks of a structure's bounds is coming for it. */
    private static final double AIM_REACH = 4;
    /** How far ahead (blocks) a missile with no known target is taken to fly, and how near it must pass. */
    private static final double AHEAD = 256;
    private static final double AHEAD_REACH = 6;
    private static final String[] TARGET_KEYS = {"TargetX", "TargetY", "TargetZ", "MX", "MY", "MZ"};

    /** One attacker and the vehicle it is after. {@code sub}: the structure of that vehicle it aims at. */
    private record Threat(String id, Vec3 from, UUID sub, UUID vehicle, Vec3 at, boolean engaged) {
    }

    private static final List<Entity> LIVE = new ArrayList<>();
    /** Where missiles from no vehicle were launched, by missile. */
    private static final Map<UUID, Vec3> LAUNCHED_AT = new HashMap<>();
    /** What each missile in flight is after, by missile. */
    private static final Map<UUID, Threat> AFTER = new HashMap<>();
    private static boolean broken;

    /** The launcher whose target is bent for the missile steering right now, and the real values. */
    @Nullable
    private static CompoundTag bent;
    private static final double[] REAL = new double[TARGET_KEYS.length];

    private MissileWarnings() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("wariumce", path);
    }

    private static boolean enabled() {
        return !broken && ModList.get().isLoaded("create_radar") && ModList.get().isLoaded("wariumce")
                && (!AutopilotConfig.SPEC.isLoaded() || AutopilotConfig.CREATE_RADAR_MISSILES.get());
    }

    /** Create: Radars changed under us: go without it instead of crashing. */
    private static void fail(LinkageError e) {
        broken = true;
        LetItWalkAutopilot.LOGGER.warn("This version of Create: Radars is not supported: no missile warnings or jamming", e);
    }

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel && LIVE.size() < 1024
                && GUIDED.contains(BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()))) {
            LIVE.add(event.getEntity());
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        LIVE.clear();
        LAUNCHED_AT.clear();
        AFTER.clear();
        bent = null;
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % INTERVAL != 0) {
            return;
        }
        LIVE.removeIf(Entity::isRemoved);
        AFTER.clear();
        if (LIVE.isEmpty()) {
            LAUNCHED_AT.clear();
        }
        if (!enabled()) {
            return;
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            SubLevelContainer container = SubLevelContainer.getContainer(level);
            if (container == null || container.getAllSubLevels().isEmpty()) {
                continue;
            }
            Map<String, Threat> threats = new HashMap<>();
            Map<UUID, Set<UUID>> vehicles = new HashMap<>();
            locks(level, container, vehicles, threats);
            missiles(level, container, vehicles, threats);
            try {
                for (Threat t : threats.values()) {
                    CreateRadarCompat.warn(level, t.id(), t.from(), t.sub(), t.at(), t.engaged());
                }
            } catch (LinkageError e) {
                fail(e);
                return;
            }
        }
    }

    /** Vehicles locked onto another: by a pilot or a controller's user, or by an autopilot with missiles to fire. */
    private static void locks(ServerLevel level, SubLevelContainer container, Map<UUID, Set<UUID>> vehicles,
                              Map<String, Threat> threats) {
        for (PilotLock.Held lock : PilotLock.held(level)) {
            SubLevel target = lock.sub() != null ? container.getSubLevel(lock.sub()) : aboard(lock.entity());
            if (target == null || target.isRemoved()) {
                continue;
            }
            Set<UUID> attackers = Set.of(lock.key());
            if (container.getSubLevel(lock.key()) == null) {
                // A controller user's lock: it is the vehicles whose swivels they aim that are locked on.
                ServerPlayer user = level.getServer().getPlayerList().getPlayer(lock.pilot());
                attackers = user == null ? Set.of() : SwivelControl.rootsAimedBy(level, user);
            }
            for (UUID attacker : attackers) {
                locked(container.getSubLevel(attacker), target, vehicles, threats);
            }
        }
        for (UUID attacker : WalkerGuns.aiming()) {
            SubLevel from = container.getSubLevel(attacker);
            Vec3 at = from == null || from.isRemoved() ? null : WalkerGuns.target(level, from);
            if (at != null && WariumCompat.carriesMissiles(level, from)) {
                locked(from, at(container, at, vehicle(from, vehicles)), vehicles, threats);
            }
        }
    }

    private static void locked(@Nullable SubLevel from, @Nullable SubLevel target, Map<UUID, Set<UUID>> vehicles,
                               Map<String, Threat> threats) {
        if (from == null || from.isRemoved() || target == null || vehicle(from, vehicles).contains(target.getUniqueId())) {
            return;
        }
        Threat t = threat(name(vehicle(from, vehicles)).toString(), centre(from), target, vehicles, false);
        threats.putIfAbsent(t.id(), t);
    }

    private static void missiles(ServerLevel level, SubLevelContainer container, Map<UUID, Set<UUID>> vehicles,
                                 Map<String, Threat> threats) {
        for (Entity m : LIVE) {
            if (m.level() != level) {
                continue;
            }
            UUID root = MissileGuidance.launchedFrom(m);
            SubLevel from = root == null ? null : container.getSubLevel(root);
            if (from != null && from.isRemoved()) {
                from = null;
            }
            Set<UUID> own = from == null ? Set.of() : vehicle(from, vehicles);
            Vec3 launched = LAUNCHED_AT.computeIfAbsent(m.getUUID(), k -> m.position());
            Vec3 aim = aim(level, m, from);
            SubLevel target = aim != null ? at(container, aim, own) : ahead(container, m, own);
            if (target == null) {
                continue;
            }
            Threat t = threat(from != null ? name(own).toString() : "at_" + BlockPos.containing(launched).asLong(),
                    from != null ? centre(from) : launched, target, vehicles, true);
            threats.put(t.id(), t);
            AFTER.put(m.getUUID(), t);
        }
    }

    private static Threat threat(String attacker, Vec3 from, SubLevel target, Map<UUID, Set<UUID>> vehicles,
                                 boolean engaged) {
        UUID vehicle = name(vehicle(target, vehicles));
        return new Threat(LetItWalkAutopilot.MODID + ":warium/" + attacker + "/" + vehicle, from, target.getUniqueId(),
                vehicle, centre(target), engaged);
    }

    /** Where a missile steers to, or null when that is not known. {@code from}: the vehicle it came out of. */
    @Nullable
    private static Vec3 aim(ServerLevel level, Entity missile, @Nullable SubLevel from) {
        if (radar(missile)) {
            CompoundTag launcher = launcher(level, missile);
            Vec3 at = launcher == null ? Vec3.ZERO : new Vec3(launcher.getDouble("TargetX"),
                    launcher.getDouble("TargetY"), launcher.getDouble("TargetZ"));
            if (!at.equals(Vec3.ZERO)) {
                return at;
            }
        }
        Vec3[] guide = from == null ? null : PilotLock.guidanceFor(level, from);
        return guide == null ? null : guide[0];
    }

    private static boolean radar(Entity missile) {
        return RADAR.contains(BuiltInRegistries.ENTITY_TYPE.getKey(missile.getType()));
    }

    /** The data of the block a radar-guided missile was launched from (where its target is kept), if still there. */
    @Nullable
    private static CompoundTag launcher(ServerLevel level, Entity missile) {
        CompoundTag data = missile.getPersistentData();
        if (!data.contains("LX")) {
            return null;
        }
        BlockPos pos = BlockPos.containing(data.getDouble("LX"), data.getDouble("LY"), data.getDouble("LZ"));
        BlockEntity be = level.isLoaded(pos) ? level.getBlockEntity(pos) : null;
        return be == null ? null : be.getPersistentData();
    }

    /** The structure at (or nearest around) a point, or null; never one of {@code own}. */
    @Nullable
    private static SubLevel at(SubLevelContainer container, Vec3 point, Set<UUID> own) {
        SubLevel best = null;
        double bestSq = Double.MAX_VALUE;
        for (SubLevel sub : List.copyOf(container.getAllSubLevels())) {
            if (sub.isRemoved() || own.contains(sub.getUniqueId()) || !box(sub).inflate(AIM_REACH).contains(point)) {
                continue;
            }
            double d = box(sub).getCenter().distanceToSqr(point);
            if (d < bestSq) {
                bestSq = d;
                best = sub;
            }
        }
        return best;
    }

    /** The first structure in a missile's way, or null; never one of {@code own}. */
    @Nullable
    private static SubLevel ahead(SubLevelContainer container, Entity missile, Set<UUID> own) {
        Vec3 pos = missile.position();
        Vec3 velocity = missile.getDeltaMovement();
        if (velocity.lengthSqr() < 1.0e-4) {
            return null;
        }
        Vec3 end = pos.add(velocity.normalize().scale(AHEAD));
        SubLevel best = null;
        double bestSq = Double.MAX_VALUE;
        for (SubLevel sub : List.copyOf(container.getAllSubLevels())) {
            if (sub.isRemoved() || own.contains(sub.getUniqueId())) {
                continue;
            }
            AABB box = box(sub).inflate(AHEAD_REACH);
            Vec3 hit = box.contains(pos) ? pos : box.clip(pos, end).orElse(null);
            if (hit != null && hit.distanceToSqr(pos) < bestSq) {
                bestSq = hit.distanceToSqr(pos);
                best = sub;
            }
        }
        return best;
    }

    /** The structure an entity rides or stands in, or null. */
    @Nullable
    private static SubLevel aboard(@Nullable Entity entity) {
        if (entity == null) {
            return null;
        }
        SubLevel sub = Sable.HELPER.getVehicleSubLevel(entity);
        return sub != null ? sub : Sable.HELPER.getContaining(entity.getRootVehicle());
    }

    /** Every structure joined to {@code sub} (legs, turrets, ...), itself included. */
    private static Set<UUID> vehicle(SubLevel sub, Map<UUID, Set<UUID>> known) {
        Set<UUID> ids = known.get(sub.getUniqueId());
        if (ids == null) {
            ids = new HashSet<>();
            ids.add(sub.getUniqueId());
            for (SubLevel part : SubLevelHelper.getConnectedChain(sub)) {
                if (part != null) {
                    ids.add(part.getUniqueId());
                }
            }
            for (UUID id : ids) {
                known.put(id, ids);
            }
        }
        return ids;
    }

    /** One id for a whole vehicle, the same whichever of its structures it is asked for. */
    private static UUID name(Set<UUID> vehicle) {
        return java.util.Collections.min(vehicle);
    }

    private static AABB box(SubLevel sub) {
        var bb = sub.boundingBox();   // world space
        return new AABB(bb.minX(), bb.minY(), bb.minZ(), bb.maxX(), bb.maxY(), bb.maxZ());
    }

    private static Vec3 centre(SubLevel sub) {
        return box(sub).getCenter();
    }

    /**
     * Called before a missile steers: when its launcher is jammed, the target it reads there is moved to where the
     * jammed radar sees it, or taken away when it does not. {@link #jamEnd} puts the real one back, as other missiles
     * and the launcher itself use it too.
     */
    public static void jamBegin(ServerLevel level, Entity missile) {
        jamEnd();
        Threat t = AFTER.get(missile.getUUID());
        if (t == null || !radar(missile) || !enabled()) {
            return;
        }
        CompoundTag launcher = launcher(level, missile);
        if (launcher == null) {
            return;
        }
        Vec3 at = new Vec3(launcher.getDouble("TargetX"), launcher.getDouble("TargetY"), launcher.getDouble("TargetZ"));
        if (at.equals(Vec3.ZERO)) {
            return;
        }
        CreateRadarCompat.Seen seen;
        try {
            seen = CreateRadarCompat.jammed(level, t.id(), t.from(), t.vehicle(), at,
                    new Vec3(launcher.getDouble("MX"), launcher.getDouble("MY"), launcher.getDouble("MZ")));
        } catch (LinkageError e) {
            fail(e);
            return;
        }
        if (seen == null) {
            return;
        }
        for (int i = 0; i < TARGET_KEYS.length; i++) {
            REAL[i] = launcher.getDouble(TARGET_KEYS[i]);
        }
        bent = launcher;
        Vec3 p = seen.lost() ? Vec3.ZERO : seen.position();   // Warium's missiles fly straight on with no target
        Vec3 v = seen.lost() ? Vec3.ZERO : seen.velocity();
        double[] now = {p.x, p.y, p.z, v.x, v.y, v.z};
        for (int i = 0; i < TARGET_KEYS.length; i++) {
            launcher.putDouble(TARGET_KEYS[i], now[i]);
        }
    }

    /** Called after a missile steered: puts its launcher's real target back. */
    public static void jamEnd() {
        if (bent == null) {
            return;
        }
        for (int i = 0; i < TARGET_KEYS.length; i++) {
            bent.putDouble(TARGET_KEYS[i], REAL[i]);
        }
        bent = null;
    }
}
