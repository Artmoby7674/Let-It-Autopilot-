package dev.letitwalkautopilot.weapon;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A pilot's own weapon selection. Whoever aims gun swivels from a controller gets the same, for the guns on the turrets
 * bound to it. The pilot is sent the weapons of the walker they pilot, grouped by kind; they pick
 * one kind on their screen (or None), and while they hold left click every gun of that kind on the walker and its
 * turrets fires (a held signal for rapid-fire guns, one pulse per click for cannons and rocket pods). The selected guns
 * aim at the pilot's main sight as far as their cone allows. While a kind is selected, left click never breaks or
 * hits anything.
 */
@EventBusSubscriber(modid = "letitwalk_autopilot")
public final class PilotWeapons {
    private static final int LIST_INTERVAL = 20;

    private record Choice(String id, boolean held) {
    }

    /** Clicks waiting to lock a target (Weapons Control), by pilot. */
    private static final java.util.Set<UUID> CLICKED = new java.util.HashSet<>();

    private static final Map<UUID, Choice> CHOICES = new HashMap<>();
    /** Pilots whose current click already fired the pulse guns. */
    private static final Map<UUID, Boolean> PULSED = new HashMap<>();

    private PilotWeapons() {
    }

    static void forget(UUID player) {
        CLICKED.remove(player);
        CHOICES.remove(player);
        PULSED.remove(player);
    }

    static void forgetAll() {
        CLICKED.clear();
        CHOICES.clear();
        PULSED.clear();
    }

    /** From the pilot's client: the kind they selected ("" for None) and whether left click is down. */
    public static void choose(ServerPlayer player, String id, boolean held) {
        Choice before = CHOICES.get(player.getUUID());
        if (held && !id.isEmpty() && (before == null || !before.held())) {
            CLICKED.add(player.getUUID());
        }
        CHOICES.put(player.getUUID(), new Choice(id, held && !id.isEmpty()));
        if (!held) {
            PULSED.remove(player.getUUID());
        }
    }

    /** The weapon kind this pilot has selected (a block id), or "" for None. */
    static String selected(ServerPlayer player) {
        Choice c = CHOICES.get(player.getUUID());
        return c == null ? "" : c.id();
    }

    /** Whether a turret (with the turrets on it) carries a gun of this kind. */
    static boolean carries(ServerLevel level, SubLevel turret, String id) {
        for (SubLevel p : WariumCompat.parts(level, turret)) {
            if (id.equals(BigCannonGuns.ID) && BigCannonGuns.carries(level, p)) {
                return true;
            }
            for (WalkerGuns.Gun gun : WalkerGuns.guns(level, p)) {
                if (id.equals(BuiltInRegistries.BLOCK.getKey(level.getBlockState(gun.pos()).getBlock()).toString())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether a turret (with the turrets on it) carries anything the weapon list shows. */
    static boolean armedTurret(ServerLevel level, SubLevel turret) {
        for (SubLevel p : WariumCompat.parts(level, turret)) {
            if (BigCannonGuns.carries(level, p) || !WalkerGuns.guns(level, p).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** Whether this pilot has a weapon selected, so their left click belongs to it. */
    static boolean armed(ServerPlayer player) {
        Choice c = CHOICES.get(player.getUUID());
        return c != null && !c.id().isEmpty() 
                && (WalkerPilots.coreOf(player) != null || SwivelControl.controls(player));
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        boolean list = event.getServer().getTickCount() % LIST_INTERVAL == 0;
        WalkerPilots.forEachPiloted((core, pilot) -> {
            ServerLevel level = (ServerLevel) core.getLevel();
            if (list || BigCannonGuns.changed(level)) {
                // Every time, changed or not: their client forgets the list whenever they let go of the controls.
                SubLevel body = Sable.HELPER.getContaining(level, core.getBlockPos());
                PacketDistributor.sendToPlayer(pilot, new AutopilotNetwork.WeaponListPayload(body == null ? List.of()
                        : groups(level, WariumCompat.parts(level, WariumCompat.root(level, body)))));
            }
            PilotLock.seen(level, core, pilot);
            Choice choice = CHOICES.get(pilot.getUUID());
            if (choice != null && !choice.id().isEmpty()) {
                use(level, core, pilot, choice);
            }
        });
        SwivelControl.forEachControlling(event.getServer(), (user, parts) -> {
            if (WalkerPilots.coreOf(user) != null) {
                return;   // piloting too: the walker's own list is theirs
            }
            ServerLevel level = user.serverLevel();
            if (list || BigCannonGuns.changed(level)) {
                PacketDistributor.sendToPlayer(user, new AutopilotNetwork.WeaponListPayload(groups(level, parts)));
            }
            Choice choice = CHOICES.get(user.getUUID());
            if (choice != null && !choice.id().isEmpty()) {
                CLICKED.remove(user.getUUID());   // they lock with right click
                Vec3 lock = PilotLock.point(user.getUUID());
                shoot(level, user, choice, parts, lock != null ? lock : SwivelControl.lookSpot(level, user),
                        lock != null);
            }
        });
    }

    /** The weapons on these structures by kind (block), small guns first. */
    private static List<AutopilotNetwork.WeaponGroup> groups(ServerLevel level, List<SubLevel> parts) {
        Map<String, int[]> counts = new LinkedHashMap<>();   // id -> {tier, count}
        for (SubLevel part : parts) {
            for (WalkerGuns.Gun gun : WalkerGuns.guns(level, part)) {
                String id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(gun.pos()).getBlock()).toString();
                counts.computeIfAbsent(id, k -> new int[]{gun.tier(), 0})[1]++;
            }
        }
        List<Map.Entry<String, int[]>> entries = new ArrayList<>(counts.entrySet());
        entries.sort(Comparator.<Map.Entry<String, int[]>>comparingInt(e -> e.getValue()[0])
                .thenComparing(Map.Entry::getKey));
        List<AutopilotNetwork.WeaponGroup> out = new ArrayList<>();
        for (Map.Entry<String, int[]> e : entries) {
            if (out.size() >= AutopilotNetwork.MAX_WEAPON_GROUPS) {
                break;
            }
            out.add(new AutopilotNetwork.WeaponGroup(e.getKey(), e.getValue()[1]));
        }
        AutopilotNetwork.WeaponGroup cannons = BigCannonGuns.group(level, parts);
        if (cannons != null && out.size() < AutopilotNetwork.MAX_WEAPON_GROUPS) {
            out.add(cannons);
        }
        return out;
    }

    /** Aims the selected kind at the pilot's sight, and fires it while they hold left click. */
    private static void use(ServerLevel level, WalkerCoreBlockEntity core, ServerPlayer pilot, Choice choice) {
        SubLevel body = Sable.HELPER.getContaining(level, core.getBlockPos());
        if (body == null) {
            return;
        }
        long now = level.getGameTime();
        if (PilotLock.weaponsControl(level, core)) {
            // Weapons Control: a click locks a target, and the selected kind fires at the lock on its own.
            if (CLICKED.remove(pilot.getUUID())) {
                PilotLock.click(level, pilot, core);
            }
            SubLevel root = WariumCompat.root(level, body);
            WalkerGuns.Target lock = PilotLock.target(root.getUniqueId());
            if (lock != null) {
                WalkerGuns.lockTarget(root.getUniqueId(), lock.point(), now);
                List<SubLevel> parts = WariumCompat.parts(level, root);
                java.util.Set<java.util.UUID> own = WalkerGuns.own(parts);
                if (choice.id().equals(BigCannonGuns.ID)) {
                    BigCannonGuns.fireAt(level, parts, lock, own);
                    return;
                }
                for (SubLevel part : parts) {
                    Pose3dc pose = part.logicalPose();
                    for (WalkerGuns.Gun gun : WalkerGuns.guns(level, part)) {
                        // Fires only when the shell would actually reach the lock (see WalkerGuns.clearShot).
                        if (choice.id().equals(BuiltInRegistries.BLOCK.getKey(level.getBlockState(gun.pos()).getBlock()).toString())
                                && WalkerGuns.inRange(pose, gun, lock.point())
                                && WalkerGuns.aimAt(level, pose, gun.pos(), lock.point())
                                && WalkerGuns.due(gun, now)
                                && WalkerGuns.clearShot(level, body, part, pose, gun, lock, own)) {
                            WalkerGuns.fire(level, gun, now);
                        }
                    }
                }
            }
            return;
        }
        CLICKED.remove(pilot.getUUID());
        PilotLock.drop(level, core, pilot);   // not in Weapons Control: no lock
        shoot(level, pilot, choice, WariumCompat.parts(level, WariumCompat.root(level, body)),
                TurretAim.lookSpot(level, pilot, core), false);
    }

    /**
     * Aims the guns of the selected kind on these structures at {@code target}, and fires them while left click is
     * held. {@code locked}: the target is the player's lock, which Anti-Air guns lead (as their turrets do).
     * Artillery guns shoot straight along their barrel: only their swivels (and the vehicle) aim them, so a cannon that
     * cannot turn sideways does not shoot sideways either.
     */
    private static void shoot(ServerLevel level, ServerPlayer pilot, Choice choice, List<SubLevel> parts, Vec3 target,
                              boolean locked) {
        long now = level.getGameTime();
        boolean pulse = choice.held() && PULSED.putIfAbsent(pilot.getUUID(), true) == null;
        if (choice.id().equals(BigCannonGuns.ID)) {
            if (pulse) {
                BigCannonGuns.fire(level, pilot, parts);
            }
            return;
        }
        for (SubLevel part : parts) {
            Pose3dc pose = part.logicalPose();
            GunType type = GunSwivelBlockEntity.typeOf(part.getUniqueId());
            for (WalkerGuns.Gun gun : WalkerGuns.guns(level, part)) {
                boolean straight = WalkerGuns.straightOnly(level, gun.pos());
                if (straight) {
                    WalkerGuns.straighten(level, gun.pos());
                }
                if (!choice.id().equals(BuiltInRegistries.BLOCK.getKey(level.getBlockState(gun.pos()).getBlock()).toString())) {
                    continue;
                }
                if (!straight) {
                    Vec3 from = pose.transformPosition(Vec3.atCenterOf(gun.pos()));
                    float speed = TurretAim.wariumSpeed(level, gun.pos());
                    Vec3 at = locked && type == GunType.ANTI_AIR
                            ? TurretAim.lead(target, PilotLock.velocity(pilot.getUUID()), from, speed,
                                    dev.letitwalkautopilot.util.Ballistics.WARIUM_DRAG)
                            : target;
                    WalkerGuns.aim(level, pose, gun.pos(),
                            dev.letitwalkautopilot.util.Ballistics.aimPoint(from, at, speed));
                }
                if (!choice.held()) {
                    continue;
                }
                if (gun.pulse()) {
                    if (pulse) {
                        WalkerGuns.fire(level, gun, now);
                    }
                } else {
                    GunTrigger.hold(level, gun.pos(), now + 1);
                }
            }
        }
    }

    @SubscribeEvent
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer player && armed(player)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onAttack(AttackEntityEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && armed(player)) {
            event.setCanceled(true);
        }
    }
}
