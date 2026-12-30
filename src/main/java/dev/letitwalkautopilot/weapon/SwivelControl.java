package dev.letitwalkautopilot.weapon;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.letitwalkautopilot.util.SightMath;
import dev.letitwalkautopilot.util.SightRay;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Gun swivels bound to a controller: a Create lectern with a Linked Controller, an Aeronautics Linked Typewriter, or a
 * Drive by Sable typewriter cable hub or typewriter lectern (the block tag {@code letitwalk_autopilot:swivel_controllers}).
 * Right-clicking one of those with gun swivels binds the swivels in hand instead of placing them; swivels placed from
 * that stack turn their turret toward wherever the player using the controller looks, while that player has a weapon
 * the turret carries selected (a turret without any weapon always follows).
 * <p>
 * Who uses a controller is read from its block entity: the user field those mods keep ({@code user} or
 * {@code currentUser}), or for a cable hub, a player typing on a handheld typewriter linked to it.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID)
public final class SwivelControl {
    public static final TagKey<Block> CONTROLLERS = TagKey.create(Registries.BLOCK,
            ResourceLocation.fromNamespaceAndPath(LetItWalkAutopilot.MODID, "swivel_controllers"));

    /** How far the user's look is followed, in blocks. */
    private static final double RANGE = 256;
    /** The look ray starts this far out, past the controller and the user's own ship close around them. */
    private static final double SKIP = 4;

    private static final Map<Class<?>, List<Field>> USER_FIELDS = new HashMap<>();

    private record Look(long time, Vec3 spot) {
    }

    /** Per player, the spot they look at, worked out once a tick for all their swivels. */
    private static final Map<UUID, Look> LOOKS = new HashMap<>();
    /** Per controller user, the structures their sight sees through (their turrets and what those stand on). */
    private static final Map<UUID, Set<UUID>> OWN = new HashMap<>();
    /** The sight's body for turrets standing on the world: none (its pose is the world's). */
    public static final UUID WORLD_BODY = new UUID(0L, 0L);
    /** Who aims gun swivels from a controller now, and the turrets on them (looked up again with each sight). */
    private static final Map<UUID, Controlled> CONTROLLED = new HashMap<>();

    /** A controller user's turrets: the structures standing on the swivels bound to their controller. */
    record Controlled(ServerLevel level, Set<UUID> turrets) {
    }

    /** How often the sight is sent, in ticks (as for walker pilots). */
    private static final int SIGHT_INTERVAL = 5;

    private SwivelControl() {
    }

    static void forgetAll() {
        LOOKS.clear();
        OWN.clear();
        CONTROLLED.clear();
    }

    /** Whether this player aims gun swivels from a controller right now. */
    static boolean controls(ServerPlayer player) {
        Controlled c = CONTROLLED.get(player.getUUID());
        return c != null && c.level() == player.level();
    }

    /** Every player aiming gun swivels from a controller, with the structures of the turrets they aim. */
    static void forEachControlling(net.minecraft.server.MinecraftServer server,
                                   java.util.function.BiConsumer<ServerPlayer, List<SubLevel>> action) {
        for (Map.Entry<UUID, Controlled> e : List.copyOf(CONTROLLED.entrySet())) {
            ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
            ServerLevel level = e.getValue().level();
            SubLevelContainer container = SubLevelContainer.getContainer(level);
            if (player == null || !player.isAlive() || player.level() != level || container == null) {
                continue;
            }
            Map<UUID, SubLevel> parts = new LinkedHashMap<>();
            for (UUID id : e.getValue().turrets()) {
                SubLevel turret = container.getSubLevel(id);
                if (turret != null && !turret.isRemoved()) {
                    for (SubLevel p : WariumCompat.parts(level, turret)) {
                        parts.putIfAbsent(p.getUniqueId(), p);
                    }
                }
            }
            action.accept(player, List.copyOf(parts.values()));
        }
    }

    /** Low priority: claim protection gets the click first, and a click it cancels binds nothing. */
    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.LOW)
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        ItemStack stack = event.getItemStack();
        if (!stack.is(Weapons.GUN_SWIVEL_ITEM.get())) {
            return;
        }
        Level level = event.getLevel();
        BlockPos pos = event.getPos();
        if (!level.getBlockState(pos).is(CONTROLLERS)) {
            return;
        }
        // Bind instead of placing, and keep the controller from being used.
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.sidedSuccess(level.isClientSide));
        if (level.isClientSide) {
            return;
        }
        Player player = event.getEntity();
        if (!dev.letitwalkautopilot.compat.WalkerOwners.mayUse((ServerLevel) level, pos, player)) {
            player.displayClientMessage(Component.translatable("message.letitwalk_autopilot.swivel.claimed"), true);
            return;
        }
        GunSwivelItem.bind(stack, level, pos);
        player.displayClientMessage(Component.translatable("message.letitwalk_autopilot.swivel.bound",
                level.getBlockState(pos).getBlock().getName()), true);
        level.playSound(null, pos, SoundEvents.ITEM_FRAME_ADD_ITEM, SoundSource.BLOCKS, 0.6f, 1.4f);
    }

    /**
     * The aim angle for a swivel bound to a controller, toward where the controller's user looks; NaN when it is not
     * bound, the controller is gone or unloaded, or nobody is using it.
     */
    static double aim(ServerLevel level, GunSwivelBlockEntity swivel, Direction facing, Pose3dc parentPose,
                      SubLevel part, double commanded) {
        BlockPos controller = swivel.controller();
        if (controller == null || !level.dimension().location().toString().equals(swivel.controllerDim())) {
            return Double.NaN;
        }
        ServerPlayer user = user(level, controller);
        if (user == null || !follows(level, swivel, user)) {
            return Double.NaN;
        }
        // As on walkers: only turrets carrying the selected kind move; the others hold where they are.
        if (PilotWeapons.armedTurret(level, part) && !PilotWeapons.carries(level, part, PilotWeapons.selected(user))) {
            return commanded;
        }
        // The user's lock (right click), else the spot under their sight; Artillery guns take their look instead.
        UUID key = user.getUUID();
        Vec3 lock = PilotLock.point(key);
        Vec3[] look = TurretAim.look(level, user);
        return TurretAim.aimAt(level, swivel.getBlockPos(), facing, parentPose, part, commanded,
                new TurretAim.Aim(lock, lock == null ? Vec3.ZERO : PilotLock.velocity(key),
                        lock == null ? lookSpot(level, user) : null, look[0], look[1]),
                swivel.forwardOrDefault());
    }

    /**
     * The user of a controller right-clicked while aiming: lock onto what they look at (or let go), for the swivels
     * bound to their controller. Ignored when they steer none.
     */
    public static void lockClick(ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel level)) {
            return;
        }
        Set<UUID> own = new HashSet<>();
        boolean steers = false;
        for (GunSwivelBlockEntity s : List.copyOf(GunSwivelBlockEntity.LOADED)) {
            if (s.controller() == null || s.isRemoved() || s.getLevel() != level
                    || !level.dimension().location().toString().equals(s.controllerDim())
                    || user(level, s.controller()) != player || !follows(level, s, player)) {
                continue;
            }
            steers = true;
            // Everything of the vehicle the swivel stands on is theirs: never locked, seen through.
            SubLevel on = Sable.HELPER.getContaining(level, s.getBlockPos());
            if (on != null) {
                for (SubLevel p : WariumCompat.parts(level, WariumCompat.root(level, on))) {
                    own.add(p.getUniqueId());
                }
            }
        }
        own.addAll(OWN.getOrDefault(player.getUUID(), Set.of()));
        if (steers) {
            PilotLock.clickFor(level, player, player.getUUID(), own);
        }
    }

    /**
     * Sends each controller user a sight, as walker pilots get: their camera views and the "> ° <" marker turn on,
     * with a landing dot for every gun on the turrets bound to their controller.
     */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % SIGHT_INTERVAL != 0) {
            return;
        }
        OWN.clear();
        Map<ServerPlayer, List<GunSwivelBlockEntity>> byUser = new LinkedHashMap<>();
        Map<String, ServerPlayer> users = new HashMap<>();
        for (GunSwivelBlockEntity s : List.copyOf(GunSwivelBlockEntity.LOADED)) {
            if (s.controller() == null || s.turret() == null || s.isRemoved()
                    || !(s.getLevel() instanceof ServerLevel level)
                    || !level.dimension().location().toString().equals(s.controllerDim())) {
                continue;
            }
            String key = s.controllerDim() + "@" + s.controller().asLong();
            ServerPlayer user = users.containsKey(key) ? users.get(key) : user(level, s.controller());
            users.put(key, user);
            if (user != null && follows(level, s, user)) {
                byUser.computeIfAbsent(user, u -> new ArrayList<>()).add(s);
                PilotLock.seenFor(level, user.getUUID(), user);   // their lock stays while they are at it
            }
        }
        Map<UUID, Controlled> now = new HashMap<>();
        byUser.forEach((user, swivels) -> {
            Set<UUID> turrets = new java.util.LinkedHashSet<>();
            for (GunSwivelBlockEntity s : swivels) {
                turrets.add(s.turret());
            }
            now.put(user.getUUID(), new Controlled((ServerLevel) swivels.get(0).getLevel(), turrets));
        });
        for (UUID id : CONTROLLED.keySet()) {
            // Left their controller: an empty sight ends the view on their screen at once (see GunSight).
            if (!now.containsKey(id) && event.getServer().getPlayerList().getPlayer(id) instanceof ServerPlayer gone) {
                PacketDistributor.sendToPlayer(gone, new AutopilotNetwork.GunSightPayload(WORLD_BODY, SightMath.FREE,
                        Vec3.ZERO, Vec3.ZERO, List.of(), List.of(), false, List.of(), true));
            }
        }
        CONTROLLED.clear();
        CONTROLLED.putAll(now);
        byUser.forEach((user, swivels) -> {
            try {
                AutopilotNetwork.GunSightPayload sight = sight(user, swivels);
                if (sight != null) {
                    PacketDistributor.sendToPlayer(user, sight);
                }
            } catch (RuntimeException e) {
                LetItWalkAutopilot.LOGGER.warn("Could not send a controller sight", e);
            }
        });
    }

    @Nullable
    private static AutopilotNetwork.GunSightPayload sight(ServerPlayer user, List<GunSwivelBlockEntity> swivels) {
        ServerLevel level = (ServerLevel) swivels.get(0).getLevel();
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) {
            return null;
        }
        Set<UUID> own = new HashSet<>();
        Set<UUID> partIds = new HashSet<>();
        List<SubLevel> parts = new ArrayList<>();
        UUID body = null;
        for (GunSwivelBlockEntity s : swivels) {
            SubLevel turret = container.getSubLevel(s.turret());
            if (turret == null || turret.isRemoved()) {
                continue;
            }
            SubLevel on = Sable.HELPER.getContaining(level, s.getBlockPos());
            if (on != null) {
                own.add(on.getUniqueId());
                if (body == null) {
                    body = on.getUniqueId();
                }
            }
            for (SubLevel p : WariumCompat.parts(level, turret)) {
                if (partIds.add(p.getUniqueId())) {
                    parts.add(p);
                }
            }
        }
        if (parts.isEmpty()) {
            return null;
        }
        own.addAll(partIds);
        OWN.put(user.getUUID(), own);
        // The swivels' limits, in the space of what they stand on (the world for turrets on the ground: a nil body).
        SubLevel bodySub = body == null ? null : container.getSubLevel(body);
        Pose3dc bodyPose = bodySub == null ? TurretAim.WORLD_POSE : bodySub.logicalPose();
        List<SightMath.Arc> arcs = TurretAim.arcs(level, swivels, bodyPose);
        return new AutopilotNetwork.GunSightPayload(body == null ? WORLD_BODY : body, SightMath.FREE, Vec3.ZERO,
                Vec3.ZERO, TurretAim.rays(level, parts), arcs, false, own.stream().limit(256).toList(), true);
    }

    /**
     * Whether a swivel takes its aim from this controller user: anyone's without Open Parties and Claims; with it,
     * only its owner's (who placed it), their party's or an allied party's, so nobody steers someone else's guns.
     */
    private static boolean follows(ServerLevel level, GunSwivelBlockEntity swivel, ServerPlayer user) {
        UUID owner = swivel.owner();
        return owner == null || !dev.letitwalkautopilot.compat.WalkerOwners.partiesActive()
                || dev.letitwalkautopilot.compat.WalkerOwners.friends(level.getServer(), owner, user.getUUID());
    }

    /**
     * Whoever aims a gun swivel standing on the vehicle whose root structure is {@code root} (or on its turrets) from
     * a controller and holds a lock; null if nobody does.
     */
    @Nullable
    static UUID lockedUserOn(ServerLevel level, SubLevel root) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        for (GunSwivelBlockEntity s : List.copyOf(GunSwivelBlockEntity.LOADED)) {
            if (s.controller() == null || s.isRemoved() || s.getLevel() != level
                    || !level.dimension().location().toString().equals(s.controllerDim())) {
                continue;
            }
            SubLevel on = Sable.HELPER.getContaining(level, s.getBlockPos());
            if (on == null && container != null && s.turret() != null) {
                on = container.getSubLevel(s.turret());   // a turret standing on the world is its own vehicle
            }
            if (on == null || !WariumCompat.root(level, on).getUniqueId().equals(root.getUniqueId())) {
                continue;
            }
            ServerPlayer user = user(level, s.controller());
            if (user != null && follows(level, s, user) && PilotLock.point(user.getUUID()) != null) {
                return user.getUUID();
            }
        }
        return null;
    }

    /** The root structures of the vehicles whose gun swivels {@code player} aims from a controller. */
    static Set<UUID> rootsAimedBy(ServerLevel level, ServerPlayer player) {
        Set<UUID> out = new HashSet<>();
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        for (GunSwivelBlockEntity s : List.copyOf(GunSwivelBlockEntity.LOADED)) {
            if (s.controller() == null || s.isRemoved() || s.getLevel() != level
                    || !level.dimension().location().toString().equals(s.controllerDim())
                    || user(level, s.controller()) != player) {
                continue;
            }
            SubLevel on = Sable.HELPER.getContaining(level, s.getBlockPos());
            if (on == null && container != null && s.turret() != null) {
                on = container.getSubLevel(s.turret());
            }
            if (on != null) {
                out.add(WariumCompat.root(level, on).getUniqueId());
            }
        }
        return out;
    }

    /** The player using the controller at {@code pos}, or null. */
    @Nullable
    static ServerPlayer user(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos) || !level.getBlockState(pos).is(CONTROLLERS)) {
            return null;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) {
            return null;
        }
        for (Field f : userFields(be.getClass())) {
            try {
                Object v = f.get(be);
                UUID id = null;
                if (v instanceof UUID u) {
                    id = u;
                } else if (v instanceof Map<?, ?> m) {
                    for (Object k : m.keySet()) {
                        if (k instanceof UUID u) {
                            id = u;
                            break;
                        }
                    }
                }
                if (id != null && level.getPlayerByUUID(id) instanceof ServerPlayer p && p.isAlive()) {
                    return p;
                }
            } catch (IllegalAccessException | RuntimeException ignored) {
            }
        }
        return null;
    }

    /** The fields a controller's block entity keeps its user in, from the most direct to handheld users. */
    private static List<Field> userFields(Class<?> type) {
        synchronized (USER_FIELDS) {
            return USER_FIELDS.computeIfAbsent(type, t -> {
                List<Field> out = new ArrayList<>();
                for (String name : new String[]{"user", "currentUser", "handheldUsers"}) {
                    for (Class<?> c = t; c != null && c != BlockEntity.class; c = c.getSuperclass()) {
                        try {
                            Field f = c.getDeclaredField(name);
                            f.setAccessible(true);
                            out.add(f);
                            break;
                        } catch (NoSuchFieldException | RuntimeException ignored) {
                        }
                    }
                }
                return out;
            });
        }
    }

    /**
     * What the player looks at: the first block along their look, seeing through their own turrets and what those
     * stand on (as the "> ° <" marker on their screen does), or a far point.
     */
    static Vec3 lookSpot(ServerLevel level, ServerPlayer player) {
        Vec3 aimed = AimPoints.of(player);   // the centre of their screen, when their client sends it
        if (aimed != null) {
            return aimed;
        }
        long now = level.getGameTime();
        Look cached = LOOKS.get(player.getUUID());
        if (cached != null && cached.time() == now) {
            return cached.spot();
        }
        Vec3 eye = player.getEyePosition();
        // Seated on a structure, the player sits in its plot: bring the eyes out to where they are in the world.
        SubLevel seat = Sable.HELPER.getContaining(level, eye);
        if (seat != null) {
            eye = seat.logicalPose().transformPosition(eye);
        }
        Vec3 far = eye.add(player.getViewVector(1.0f).scale(RANGE));
        Vec3 hit = SightRay.clip(level, eye, far, player, OWN.getOrDefault(player.getUUID(), Set.of()),
                SubLevel::logicalPose);
        Vec3 spot = hit == null ? far : hit;
        if (LOOKS.size() > 64) {
            LOOKS.clear();
        }
        LOOKS.put(player.getUUID(), new Look(now, spot));
        return spot;
    }
}
