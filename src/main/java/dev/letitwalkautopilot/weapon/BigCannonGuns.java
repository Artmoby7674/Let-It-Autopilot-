package dev.letitwalkautopilot.weapon;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.compat.cbc.AioShell;
import dev.letitwalkautopilot.compat.cbc.BigCannons;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.letitwalkautopilot.network.AutopilotNetwork.WeaponGroup;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Create Big Cannons cannons as ordinary weapons: an empty cannon on a vehicle loads itself with an AIO Shell from the
 * vehicle's ammo containers after a reload time, and pilots and controller users fire it from their weapon list. A
 * cannon longer than Create Big Cannons allows is not loaded, and the list says so.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID)
public final class BigCannonGuns {
    /** The cannons' kind in the weapon list (the same as their rays' kind in the sights). */
    public static final String ID = "cbc";

    private static final int CHECK_INTERVAL = 5;
    private static final int SCAN_INTERVAL = 40;
    private static final double LOCK_RANGE = 400;

    private record Scan(long time, List<BigCannons.Spot> spots) {
    }

    private static final Map<UUID, Scan> SCANS = new HashMap<>();
    /** When an empty cannon started reloading, and when it was last seen to be at it. */
    private record Reload(long start, long seen) {
    }

    private static final Map<ServerLevel, Map<BlockPos, Reload>> RELOADING = new WeakHashMap<>();
    /** When a cannon last fired, loaded or started reloading: weapon lists are sent again straight away. */
    private static final Map<ServerLevel, Long> CHANGED = new WeakHashMap<>();
    @Nullable
    private static Boolean present;

    private BigCannonGuns() {
    }

    static void forgetAll() {
        SCANS.clear();
        RELOADING.clear();
        CHANGED.clear();
    }

    /** Whether empty cannons load themselves with AIO Shells here (CBC installed, not turned off). */
    static boolean on() {
        if (present == null) {
            present = ModList.get().isLoaded("createbigcannons");
        }
        return present && AutopilotConfig.CANNON_AUTO_LOAD.get();
    }

    private static boolean installed() {
        on();
        return present;
    }

    /** The first whole cannon standing as blocks on this part, or null. Whether cannons load themselves or not. */
    @Nullable
    static BigCannons.Cannon standing(ServerLevel level, SubLevel part) {
        if (!installed()) {
            return null;
        }
        for (BigCannons.Spot spot : spots(level, part)) {
            BigCannons.Cannon cannon = spot.mounted() ? null : BigCannons.look(level, spot);
            if (cannon != null && !cannon.tooLong()) {
                return cannon;
            }
        }
        return null;
    }

    private static int reloadTicks() {
        return (int) Math.round(AutopilotConfig.CANNON_RELOAD_SECONDS.get() * 20);
    }

    /** Whether something about the cannons changed this tick or the one before. */
    static boolean changed(ServerLevel level) {
        Long at = CHANGED.get(level);
        return at != null && level.getGameTime() - at <= 1;
    }

    private static List<BigCannons.Spot> spots(ServerLevel level, SubLevel part) {
        long now = level.getGameTime();
        Scan scan = SCANS.get(part.getUniqueId());
        if (scan == null || now < scan.time() || now - scan.time() >= SCAN_INTERVAL) {
            if (SCANS.size() > 2048) {
                SCANS.clear();
            }
            scan = new Scan(now, BigCannons.find(level, part));
            SCANS.put(part.getUniqueId(), scan);
        }
        return scan.spots();
    }

    static boolean carries(ServerLevel level, SubLevel part) {
        return on() && !spots(level, part).isEmpty();
    }

    /** A cannon held by a mount on this part (those standing as blocks are found by the sights themselves), or null. */
    @Nullable
    static BigCannons.Cannon mounted(ServerLevel level, SubLevel part) {
        if (!installed()) {
            return null;
        }
        for (BigCannons.Spot spot : spots(level, part)) {
            if (spot.mounted()) {
                BigCannons.Cannon cannon = BigCannons.look(level, spot);
                if (cannon != null) {
                    return cannon;
                }
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- reloading

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % CHECK_INTERVAL != 0 || !on()) {
            return;
        }
        // A reload nobody has carried on with (its containers or its cannon are gone) is off.
        RELOADING.forEach((level, since) -> {
            long now = level.getGameTime();
            if (since.values().removeIf(r -> now - r.seen() > CHECK_INTERVAL * 2 || now < r.seen())) {
                CHANGED.put(level, now);
            }
        });
        Set<SubLevel> roots = new java.util.HashSet<>();
        for (AmmoContainerBlockEntity be : List.copyOf(AmmoContainerBlockEntity.LOADED)) {
            if (!be.isRemoved() && be.getLevel() instanceof ServerLevel level) {
                SubLevel sub = Sable.HELPER.getContaining(level, be.getBlockPos());
                SubLevel root = sub == null ? null : WariumCompat.root(level, sub);
                if (root != null && roots.add(root)) {
                    reload(level, root);
                }
            }
        }
    }

    private static void reload(ServerLevel level, SubLevel root) {
        List<AmmoContainerBlockEntity> containers = null;
        Map<BlockPos, Reload> since = RELOADING.computeIfAbsent(level, k -> new HashMap<>());
        long now = level.getGameTime();
        for (SubLevel part : WariumCompat.parts(level, root)) {
            for (BigCannons.Spot spot : spots(level, part)) {
                BigCannons.Cannon cannon = BigCannons.look(level, spot);
                if (containers == null) {
                    containers = containers(level, root);
                }
                if (cannon == null || cannon.load() != BigCannons.Load.EMPTY || cannon.tooLong() || shells(containers) == 0) {
                    if (since.remove(spot.pos()) != null) {
                        CHANGED.put(level, now);
                    }
                    continue;
                }
                Reload before = since.get(spot.pos());
                long start = before == null ? now : before.start();
                since.put(spot.pos(), new Reload(start, now));
                if (before == null) {
                    CHANGED.put(level, now);
                }
                if (now - start < reloadTicks()) {
                    continue;
                }
                ItemStack shell = take(containers);
                if (!shell.isEmpty() && !BigCannons.load(level, spot, shell)) {
                    giveBack(containers, shell);
                    continue;
                }
                since.remove(spot.pos());
                CHANGED.put(level, now);
                Vec3 at = part.logicalPose().transformPosition(cannon.breech());
                level.playSound(null, at.x, at.y, at.z, SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, 1f, 0.7f);
            }
        }
    }

    private static List<AmmoContainerBlockEntity> containers(ServerLevel level, SubLevel root) {
        List<AmmoContainerBlockEntity> out = new ArrayList<>();
        for (AmmoContainerBlockEntity be : AmmoContainerBlockEntity.LOADED) {
            if (!be.isRemoved() && be.getLevel() == level) {
                SubLevel sub = Sable.HELPER.getContaining(level, be.getBlockPos());
                if (sub != null && WariumCompat.root(level, sub) == root) {
                    out.add(be);
                }
            }
        }
        return out;
    }

    private static int shells(List<AmmoContainerBlockEntity> containers) {
        int n = 0;
        for (AmmoContainerBlockEntity be : containers) {
            ItemStackHandler items = be.items();
            for (int slot = 0; slot < items.getSlots(); slot++) {
                if (items.getStackInSlot(slot).is(AioShell.ITEM.get())) {
                    n += items.getStackInSlot(slot).getCount();
                }
            }
        }
        return n;
    }

    private static ItemStack take(List<AmmoContainerBlockEntity> containers) {
        for (AmmoContainerBlockEntity be : containers) {
            ItemStackHandler items = be.items();
            for (int slot = 0; slot < items.getSlots(); slot++) {
                if (items.getStackInSlot(slot).is(AioShell.ITEM.get())) {
                    return items.extractItem(slot, 1, false);
                }
            }
        }
        return ItemStack.EMPTY;
    }

    private static void giveBack(List<AmmoContainerBlockEntity> containers, ItemStack shell) {
        for (AmmoContainerBlockEntity be : containers) {
            shell = net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(be.items(), shell, false);
        }
    }

    // ---------------------------------------------------------------- weapon list

    /** The cannons on these structures as one row of the weapon list, or null if there are none. */
    @Nullable
    static WeaponGroup group(ServerLevel level, List<SubLevel> parts) {
        if (!on()) {
            return null;
        }
        int count = 0;
        int ready = 0;
        int left = 0;
        int tooLong = 0;
        int noAmmo = 0;
        Map<BlockPos, Reload> since = RELOADING.getOrDefault(level, Map.of());
        long now = level.getGameTime();
        int total = Math.max(1, reloadTicks());
        for (SubLevel part : parts) {
            for (BigCannons.Spot spot : spots(level, part)) {
                BigCannons.Cannon cannon = BigCannons.look(level, spot);
                if (cannon == null) {
                    continue;
                }
                count++;
                Reload reload = since.get(spot.pos());
                if (cannon.tooLong()) {
                    tooLong++;
                } else if (cannon.load() == BigCannons.Load.AIO) {
                    ready++;
                } else if (cannon.load() == BigCannons.Load.EMPTY && reload != null) {
                    int l = (int) Math.max(1, total - (now - reload.start()));
                    left = left == 0 ? l : Math.min(left, l);   // the next one to be ready
                } else if (cannon.load() == BigCannons.Load.EMPTY) {
                    noAmmo++;
                }
            }
        }
        if (count == 0) {
            return null;
        }
        int state = tooLong > 0 ? WeaponGroup.TOO_LONG : ready > 0 || left > 0 ? WeaponGroup.FINE
                : noAmmo > 0 ? WeaponGroup.NO_AMMO : WeaponGroup.HAND_LOADED;
        return new WeaponGroup(ID, count, left, total, state);
    }

    // ---------------------------------------------------------------- firing

    /** One click: every loaded cannon on these structures fires. With none loaded, the player is told why. */
    static void fire(ServerLevel level, ServerPlayer player, List<SubLevel> parts) {
        Component why = null;
        boolean fired = false;
        for (SubLevel part : parts) {
            for (BigCannons.Spot spot : spots(level, part)) {
                BigCannons.Cannon cannon = BigCannons.look(level, spot);
                if (cannon == null) {
                    continue;
                }
                if (cannon.tooLong()) {
                    why = say("too_long");
                } else if (cannon.load() == BigCannons.Load.AIO) {
                    if (shoot(level, spot)) {
                        fired = true;
                    } else if (why == null) {
                        why = say("breech_open");
                    }
                } else if (why == null) {
                    boolean reloading = RELOADING.getOrDefault(level, Map.of()).containsKey(spot.pos());
                    why = cannon.load() == BigCannons.Load.OTHER ? say("hand_loaded") : reloading ? null : say("no_ammo");
                }
            }
        }
        if (!fired && why != null) {
            player.displayClientMessage(why, true);
        }
    }

    /** Weapons Control: fires the loaded cannons whose shell would reach the lock from where they point now. */
    static void fireAt(ServerLevel level, List<SubLevel> parts, WalkerGuns.Target lock, Set<UUID> own) {
        for (SubLevel part : parts) {
            Pose3dc pose = part.logicalPose();
            for (BigCannons.Spot spot : spots(level, part)) {
                BigCannons.Cannon cannon = BigCannons.look(level, spot);
                if (cannon == null || cannon.tooLong() || cannon.load() != BigCannons.Load.AIO) {
                    continue;
                }
                Vec3 from = pose.transformPosition(cannon.muzzle().add(cannon.dir()));
                Vec3 dir = pose.transformNormal(cannon.dir()).normalize();
                if (from.distanceTo(lock.point()) <= LOCK_RANGE
                        && WalkerGuns.hits(level, from, dir, AioShell.SPEED, LOCK_RANGE + 32, own, lock)) {
                    shoot(level, spot);
                }
            }
        }
    }

    private static boolean shoot(ServerLevel level, BigCannons.Spot spot) {
        if (!BigCannons.fire(level, spot)) {
            return false;
        }
        CHANGED.put(level, level.getGameTime());
        return true;
    }

    private static Component say(String key, Object... args) {
        return Component.translatable("message.letitwalk_autopilot.cannon." + key, args);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel && on()) {
            BigCannons.onShellAppears(event.getEntity());
        }
    }
}
