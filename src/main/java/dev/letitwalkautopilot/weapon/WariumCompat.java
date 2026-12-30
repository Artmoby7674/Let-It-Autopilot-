package dev.letitwalkautopilot.weapon;

import com.mojang.authlib.GameProfile;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.items.ItemStackHandler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * WariumCE support: Warium guns on a walker or ship (its body or any turret on it) are reloaded from the ammo
 * containers on that structure, once they have been empty for their reload time.
 *
 * Warium guns are loaded by right-clicking them with ammo, so reloading does just that, with a fake player holding an
 * item from the containers; whatever the player ends up holding (an empty ammo box, an unused shell) goes back.
 * Which blocks count, and how long they take, is set by the block tags letitwalk_autopilot:warium/light, /heavy and
 * /missile. Nothing here touches Warium's classes, so it is inert without the mod.
 */
@EventBusSubscriber(modid = "letitwalk_autopilot")
public final class WariumCompat {
    private static final String MOD = "wariumce";
    static final TagKey<Block> LIGHT = tag("warium/light");
    static final TagKey<Block> HEAVY = tag("warium/heavy");
    static final TagKey<Block> MISSILE = tag("warium/missile");
    /** Missile hardpoints, empty or loaded (each loaded one is its own block): they set which way a turret faces. */
    static final TagKey<Block> HARDPOINT = tag("warium/hardpoint");
    /** Guns that take a whole ammo box and must have the spent one taken out first. */
    static final TagKey<Block> BOX_FED = tag("warium/box_fed");
    /** Warium's loaders (battle cannon autoloader, artillery autoloader, charge loader), and what each one takes. */
    static final TagKey<Block> CANNON_LOADER = tag("warium/cannon_loader");
    static final TagKey<Block> SHELL_LOADER = tag("warium/shell_loader");
    static final TagKey<Block> CHARGE_LOADER = tag("warium/charge_loader");
    static final TagKey<Item> CANNON_SHELLS = itemTag("warium/cannon_shells");
    static final TagKey<Item> ARTILLERY_SHELLS = itemTag("warium/artillery_shells");
    static final TagKey<Item> CHARGES = itemTag("warium/charges");

    private static final int CHECK_INTERVAL = 20;
    private static final int SCAN_INTERVAL = 200;
    /** Most items one reload may put into a gun (a drum takes shells one at a time). */
    private static final int MAX_LOADS = 64;
    private static final GameProfile LOADER =
            new GameProfile(UUID.fromString("5f0b3c2e-8d1a-4c6e-9b7f-2a4d6e8c0b13"), "[Walker Loader]");

    /** Per structure (by sub-level id): its Warium guns, rescanned now and then. */
    private static final Map<UUID, List<BlockPos>> WEAPONS = new HashMap<>();
    private static final Map<UUID, Long> SCANNED = new HashMap<>();
    /** Per gun: the game time it was first seen empty. */
    private static final Map<ServerLevel, Map<BlockPos, Long>> EMPTY_SINCE = new WeakHashMap<>();
    private static Boolean present;

    private WariumCompat() {
    }

    static void forgetAll() {
        WEAPONS.clear();
        SCANNED.clear();
        EMPTY_SINCE.clear();
        PARTS.clear();
        LEGS.clear();
        basesLevel = null;
        bases = java.util.Map.of();
        swivelsOn = java.util.Map.of();
        legsLevel = null;
    }

    /** Whether WariumCE is installed. */
    static boolean present() {
        if (present == null) {
            present = ModList.get().isLoaded(MOD);
        }
        return present;
    }

    private static TagKey<Item> itemTag(String path) {
        return TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("letitwalk_autopilot", path));
    }

    private static TagKey<Block> tag(String path) {
        return TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("letitwalk_autopilot", path));
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (present == null) {
            present = ModList.get().isLoaded(MOD);
        }
        if (!present || event.getServer().getTickCount() % CHECK_INTERVAL != 0) {
            return;
        }
        // One pass per structure that has a container: the body a container sits on, with all its turrets.
        Map<SubLevel, List<AmmoContainerBlockEntity>> containers = new HashMap<>();
        for (AmmoContainerBlockEntity be : List.copyOf(AmmoContainerBlockEntity.LOADED)) {
            if (be.isRemoved() || !(be.getLevel() instanceof ServerLevel level)) {
                continue;
            }
            SubLevel sub = Sable.HELPER.getContaining(level, be.getBlockPos());
            if (sub != null) {
                containers.computeIfAbsent(root(level, sub), k -> new ArrayList<>()).add(be);
            }
        }
        for (Map.Entry<SubLevel, List<AmmoContainerBlockEntity>> e : containers.entrySet()) {
            ServerLevel level = (ServerLevel) e.getValue().get(0).getLevel();
            for (SubLevel part : parts(level, e.getKey())) {
                for (BlockPos gun : weapons(level, part)) {
                    service(level, gun, e.getValue());
                }
            }
        }
    }

    private static long basesTime = Long.MIN_VALUE;
    @org.jetbrains.annotations.Nullable
    private static ServerLevel basesLevel;
    private static java.util.Map<UUID, BlockPos> bases = java.util.Map.of();
    /** Gathered with {@link #bases}: the linked swivels standing on each structure. */
    private static java.util.Map<UUID, List<GunSwivelBlockEntity>> swivelsOn = java.util.Map.of();

    /** Each turret part's base swivel position, gathered once a tick (instead of a pass over every swivel per call). */
    private static java.util.Map<UUID, BlockPos> turretBases(ServerLevel level) {
        long now = level.getGameTime();
        if (now != basesTime || level != basesLevel) {
            java.util.Map<UUID, BlockPos> map = new java.util.HashMap<>();
            java.util.Map<UUID, List<GunSwivelBlockEntity>> on = new java.util.HashMap<>();
            for (GunSwivelBlockEntity swivel : GunSwivelBlockEntity.LOADED) {
                if (swivel.getLevel() == level && swivel.turret() != null && !swivel.isRemoved()) {
                    map.putIfAbsent(swivel.turret(), swivel.getBlockPos());
                    SubLevel under = Sable.HELPER.getContaining(level, swivel.getBlockPos());
                    if (under != null) {
                        on.computeIfAbsent(under.getUniqueId(), k -> new ArrayList<>()).add(swivel);
                    }
                }
            }
            bases = map;
            swivelsOn = on;
            basesTime = now;
            basesLevel = level;
        }
        return bases;
    }

    private static final java.util.Map<UUID, UUID> LEGS = new java.util.HashMap<>();
    private static long legsTime = Long.MIN_VALUE;
    @org.jetbrains.annotations.Nullable
    private static ServerLevel legsLevel;

    /**
     * The root structure of the vehicle {@code any} belongs to, like {@link #root}, and for a walker's leg (or a
     * turret on one) the root of its body.
     */
    static SubLevel vehicle(ServerLevel level, SubLevel any) {
        SubLevel root = root(level, any);
        if (dev.letitwalk.walker.WalkerTracker.coreOf(root) != null) {
            return root;
        }
        long now = level.getGameTime();
        if (now != legsTime || level != legsLevel) {
            LEGS.clear();
            for (dev.letitwalk.content.WalkerCoreBlockEntity core : dev.letitwalkautopilot.util.WalkerTweaks.walkers()) {
                SubLevel body = core.getLevel() != level || core.isRemoved() ? null
                        : Sable.HELPER.getContaining(level, core.getBlockPos());
                if (body == null) {
                    continue;
                }
                for (dev.letitwalk.walker.LegRuntime leg : core.legs) {
                    if (leg != null && leg.built != null) {
                        for (UUID id : leg.built.segments) {
                            LEGS.put(id, body.getUniqueId());
                        }
                    }
                }
            }
            legsTime = now;
            legsLevel = level;
        }
        UUID body = LEGS.get(root.getUniqueId());
        SubLevelContainer container = body == null ? null : SubLevelContainer.getContainer(level);
        SubLevel found = container == null ? null : container.getSubLevel(body);
        return found == null || found.isRemoved() ? root : root(level, found);
    }

    /** The sub-level a turret is mounted on, followed down to the one that isn't a turret. */
    static SubLevel root(ServerLevel level, SubLevel sub) {
        java.util.Map<UUID, BlockPos> bases = turretBases(level);
        for (int depth = 0; depth < 16; depth++) {
            BlockPos base = bases.get(sub.getUniqueId());
            SubLevel parent = base == null ? null : Sable.HELPER.getContaining(level, base);
            if (parent == null || parent == sub) {
                return sub;
            }
            sub = parent;
        }
        return sub;
    }

    /**
     * Every structure of the walker whose Walker Core is {@code core}: its body, every leg segment, and every turret on
     * those (and on those turrets). Sights and locks see through all of these.
     */
    public static Set<UUID> wholeWalker(ServerLevel level, dev.letitwalk.content.WalkerCoreBlockEntity core) {
        Set<UUID> out = new HashSet<>();
        SubLevel body = Sable.HELPER.getContaining(level, core.getBlockPos());
        if (body == null) {
            return out;
        }
        List<SubLevel> bodies = new ArrayList<>();
        bodies.add(root(level, body));
        bodies.add(body);
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container != null) {
            for (dev.letitwalk.walker.LegRuntime leg : core.legs) {
                if (leg == null || leg.built == null) {
                    continue;
                }
                for (UUID id : leg.built.segments) {
                    SubLevel seg = container.getSubLevel(id);
                    if (seg != null) {
                        bodies.add(seg);
                    }
                }
            }
        }
        for (SubLevel b : bodies) {
            if (out.add(b.getUniqueId()) || b == bodies.get(0)) {
                for (SubLevel p : parts(level, b)) {
                    out.add(p.getUniqueId());
                }
            }
        }
        return out;
    }

    /** A structure and every turret on it, and on those turrets. */
    static List<SubLevel> parts(ServerLevel level, SubLevel root) {
        // Asked for many times a tick (every swivel, gun and sight): worked out again every few ticks.
        long now = level.getGameTime();
        PartsScan cached = PARTS.get(root.getUniqueId());
        if (cached != null && now >= cached.time() && now - cached.time() < PARTS_TTL) {
            List<SubLevel> live = new ArrayList<>(cached.parts().size());
            for (SubLevel p : cached.parts()) {
                if (!p.isRemoved()) {
                    live.add(p);
                }
            }
            return live;
        }
        List<SubLevel> found = findParts(level, root);
        if (PARTS.size() > 512) {
            PARTS.clear();
        }
        PARTS.put(root.getUniqueId(), new PartsScan(now, List.copyOf(found)));
        return found;
    }

    private record PartsScan(long time, List<SubLevel> parts) {
    }

    private static final java.util.Map<UUID, PartsScan> PARTS = new java.util.HashMap<>();
    /** How long (ticks) a structure's list of turret parts is kept: a new turret shows up within this. */
    private static final long PARTS_TTL = 10;

    private static List<SubLevel> findParts(ServerLevel level, SubLevel root) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        List<SubLevel> parts = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        parts.add(root);
        seen.add(root.getUniqueId());
        for (int i = 0; i < parts.size(); i++) {
            SubLevel part = parts.get(i);
            for (GunSwivelBlockEntity swivel : swivelsOn(level, part)) {
                if (swivel.turret() == null || seen.contains(swivel.turret())) {
                    continue;
                }
                SubLevel turret = container == null ? null : container.getSubLevel(swivel.turret());
                if (turret != null && !turret.isRemoved() && seen.add(turret.getUniqueId())) {
                    parts.add(turret);
                }
            }
        }
        return parts;
    }

    /** Gun swivels on a sub-level (plot scan, with LOADED as fallback). */
    private static List<GunSwivelBlockEntity> swivelsOn(ServerLevel level, SubLevel part) {
        List<GunSwivelBlockEntity> out = dev.letitwalkautopilot.util.PlotScan.all(part, GunSwivelBlockEntity.class);
        turretBases(level);
        for (GunSwivelBlockEntity swivel : swivelsOn.getOrDefault(part.getUniqueId(), List.of())) {
            if (!swivel.isRemoved() && !out.contains(swivel)) {
                out.add(swivel);
            }
        }
        return out;
    }

    /** The Warium guns in a sub-level's plot; the plot is only searched every few seconds. */
    private static List<BlockPos> weapons(ServerLevel level, SubLevel sub) {
        UUID id = sub.getUniqueId();
        long now = level.getGameTime();
        Long last = SCANNED.get(id);
        if (last != null && now - last < SCAN_INTERVAL && WEAPONS.containsKey(id)) {
            return WEAPONS.get(id);
        }
        List<BlockPos> found = new ArrayList<>();
        dev.letitwalkautopilot.util.PlotScan.matching(sub,
                state -> reloadTicks(state) >= 0 || loads(state) != null || state.is(HARDPOINT),
                (p, state) -> found.add(p.immutable()));
        if (WEAPONS.size() > 2048) {
            WEAPONS.clear();
            SCANNED.clear();
        }
        WEAPONS.put(id, found);
        SCANNED.put(id, now);
        return found;
    }

    /** Whether a vehicle (its turrets included) has a loaded missile hardpoint or a Spear rocket pod. */
    static boolean carriesMissiles(ServerLevel level, SubLevel root) {
        for (SubLevel part : parts(level, root)) {
            for (BlockPos p : weapons(level, part)) {
                BlockState state = level.getBlockState(p);
                if (state.is(MISSILE) || state.is(HARDPOINT) && !net.minecraft.core.registries.BuiltInRegistries.BLOCK
                        .getKey(state.getBlock()).getPath().startsWith("empty_")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** How long a gun waits once empty, or -1 if the block isn't a Warium gun this knows. */
    private static long reloadTicks(BlockState state) {
        if (state.is(MISSILE)) {
            return Math.round(AutopilotConfig.MISSILE_RELOAD_SECONDS.get() * 20);
        }
        if (state.is(HEAVY)) {
            return Math.round(AutopilotConfig.HEAVY_RELOAD_SECONDS.get() * 20);
        }
        if (state.is(LIGHT)) {
            return Math.round(AutopilotConfig.LIGHT_RELOAD_SECONDS.get() * 20);
        }
        return -1;
    }

    private static void service(ServerLevel level, BlockPos pos, List<AmmoContainerBlockEntity> containers) {
        BlockState state = level.getBlockState(pos);
        TagKey<Item> takes = loads(state);
        if (takes != null) {
            feed(level, pos, takes, containers);
            return;
        }
        long wait = reloadTicks(state);
        BlockEntity gun = level.getBlockEntity(pos);
        Map<BlockPos, Long> since = EMPTY_SINCE.computeIfAbsent(level, k -> new HashMap<>());
        if (wait < 0 || gun == null || !empty(state, gun.getPersistentData())) {
            since.remove(pos);
            return;
        }
        long now = level.getGameTime();
        Long start = since.putIfAbsent(pos, now);
        if (start == null || now - start < wait) {
            return;
        }
        since.remove(pos);
        reload(level, pos, gun, containers);
    }

    /** What a Warium loader takes, or null if the block is not one. */
    private static TagKey<Item> loads(BlockState state) {
        if (state.is(CANNON_LOADER)) {
            return CANNON_SHELLS;
        }
        if (state.is(SHELL_LOADER)) {
            return ARTILLERY_SHELLS;
        }
        if (state.is(CHARGE_LOADER)) {
            return CHARGES;
        }
        return null;
    }

    /**
     * Keeps a loader stocked: its input slot (slot 0, one item) gets the next fitting item from the containers, sent
     * there straight away, with no wait (the loader's own cycle is the reload time).
     */
    private static void feed(ServerLevel level, BlockPos pos, TagKey<Item> takes, List<AmmoContainerBlockEntity> containers) {
        if (!(level.getBlockEntity(pos) instanceof Container loader) || loader.getContainerSize() == 0
                || !loader.getItem(0).isEmpty()) {
            return;
        }
        for (AmmoContainerBlockEntity container : containers) {
            ItemStackHandler items = container.items();
            for (int slot = 0; slot < items.getSlots(); slot++) {
                if (items.getStackInSlot(slot).is(takes)) {
                    loader.setItem(0, items.extractItem(slot, 1, false));
                    loader.setChanged();
                    return;
                }
            }
        }
    }

    /**
     * Whether a gun is out of ammo, from the data Warium keeps on it: box-fed guns hold "Loaded" and "Ammo", cannons
     * "Loaded" (and artillery "Charge"), pods and drums "Ammo".
     */
    private static boolean empty(BlockState state, CompoundTag data) {
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (state.is(BOX_FED)) {
            return !data.getBoolean("Loaded") || data.getDouble("Ammo") <= 0;
        }
        if (id.equals("artillerybreech")) {
            return !data.getBoolean("Loaded") || !data.getBoolean("Charge");
        }
        if (id.equals("battle_cannon_breech")) {
            return !data.getBoolean("Loaded");
        }
        return data.getDouble("Ammo") <= 0;
    }

    private static void reload(ServerLevel level, BlockPos pos, BlockEntity gun, List<AmmoContainerBlockEntity> containers) {
        FakePlayer loader = FakePlayerFactory.get(level, LOADER);
        loader.moveTo(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, 0, 0);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        clear(loader);
        try {
            BlockState state = level.getBlockState(pos);
            if (state.is(BOX_FED) && gun.getPersistentData().getBoolean("Loaded")) {
                // Take the spent box out (an empty-handed click), and keep it with the ammo.
                use(level, pos, loader, hit, ItemStack.EMPTY);
                giveBack(level, pos, loader, containers);
            }
            int loads = 0;
            for (AmmoContainerBlockEntity container : containers) {
                ItemStackHandler items = container.items();
                for (int slot = 0; slot < items.getSlots() && loads < MAX_LOADS; slot++) {
                    if (spent(items.getStackInSlot(slot))) {
                        continue;   // an empty box: the gun would take it and be no better off
                    }
                    // Keep feeding this slot while the gun keeps taking it.
                    while (loads < MAX_LOADS && !items.getStackInSlot(slot).isEmpty()
                            && MOD.equals(BuiltInRegistries.ITEM.getKey(items.getStackInSlot(slot).getItem()).getNamespace())) {
                        ItemStack one = items.extractItem(slot, 1, false);
                        CompoundTag before = gun.getPersistentData().copy();
                        use(level, pos, loader, hit, one);
                        boolean took = !before.equals(gun.getPersistentData());
                        giveBack(level, pos, loader, containers);
                        if (!took) {
                            break;
                        }
                        loads++;
                        if (!empty(level.getBlockState(pos), gun.getPersistentData()) && !fillsUp(level.getBlockState(pos))) {
                            return;
                        }
                    }
                }
            }
        } finally {
            clear(loader);
        }
    }

    /** A machine gun box with no rounds in it (Warium keeps the count in the item's data). */
    private static boolean spent(ItemStack stack) {
        if (stack.isEmpty() || !BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().endsWith("machine_gun_box")) {
            return false;
        }
        var data = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        return data == null || data.copyTag().getDouble("Ammo") <= 0;
    }

    /** Drums and pods take one item per click up to their capacity; the rest are full after one load. */
    private static boolean fillsUp(BlockState state) {
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return id.equals("autocannon_drum") || id.equals("rocket_pod") || id.equals("large_rocket_pod")
                || id.equals("smoke_launcher") || id.equals("artillerybreech");
    }

    private static void use(ServerLevel level, BlockPos pos, FakePlayer loader, BlockHitResult hit, ItemStack stack) {
        loader.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockState state = level.getBlockState(pos);
        ItemInteractionResult result = state.useItemOn(stack, level, loader, InteractionHand.MAIN_HAND, hit);
        if (result == ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION) {
            state.useWithoutItem(level, loader, hit);
        }
    }

    /** Everything the loader is holding goes back into the containers, or is dropped by the gun if they are full. */
    private static void giveBack(ServerLevel level, BlockPos pos, FakePlayer loader, List<AmmoContainerBlockEntity> containers) {
        Inventory inv = loader.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.removeItemNoUpdate(i);
            for (AmmoContainerBlockEntity container : containers) {
                if (stack.isEmpty()) {
                    break;
                }
                stack = ItemHandlerHelper.insertItemStacked(container.items(), stack, false);
            }
            if (!stack.isEmpty()) {
                Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, stack);
            }
        }
    }

    private static void clear(FakePlayer loader) {
        loader.getInventory().clearContent();
    }
}
