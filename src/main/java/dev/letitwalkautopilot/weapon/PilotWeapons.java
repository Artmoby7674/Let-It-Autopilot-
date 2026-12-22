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
 * A pilot's own weapon selection. The pilot is sent the weapons of the walker they pilot, grouped by kind; they pick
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
    private static final Map<UUID, List<AutopilotNetwork.WeaponGroup>> SENT = new HashMap<>();
    /** Pilots whose current click already fired the pulse guns. */
    private static final Map<UUID, Boolean> PULSED = new HashMap<>();

    private PilotWeapons() {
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
            for (WalkerGuns.Gun gun : WalkerGuns.guns(level, p)) {
                if (id.equals(BuiltInRegistries.BLOCK.getKey(level.getBlockState(gun.pos()).getBlock()).toString())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether this pilot has a weapon selected, so their left click belongs to it. */
    static boolean armed(ServerPlayer player) {
        Choice c = CHOICES.get(player.getUUID());
        return c != null && !c.id().isEmpty() && WalkerPilots.coreOf(player) != null;
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        boolean list = event.getServer().getTickCount() % LIST_INTERVAL == 0;
        WalkerPilots.forEachPiloted((core, pilot) -> {
            ServerLevel level = (ServerLevel) core.getLevel();
            if (list) {
                List<AutopilotNetwork.WeaponGroup> groups = groups(level, core);
                if (!groups.equals(SENT.get(pilot.getUUID()))) {
                    SENT.put(pilot.getUUID(), groups);
                    PacketDistributor.sendToPlayer(pilot, new AutopilotNetwork.WeaponListPayload(groups));
                }
            }
            PilotLock.seen(level, core, pilot);
            Choice choice = CHOICES.get(pilot.getUUID());
            if (choice != null && !choice.id().isEmpty()) {
                use(level, core, pilot, choice);
            }
        });
        if (list) {
            // Forget pilots who stopped, so they get their list again next time.
            SENT.keySet().removeIf(id -> {
                ServerPlayer p = event.getServer().getPlayerList().getPlayer(id);
                return p == null || WalkerPilots.coreOf(p) == null;
            });
        }
    }

    /** The walker's weapons by kind (block), small guns first. */
    private static List<AutopilotNetwork.WeaponGroup> groups(ServerLevel level, WalkerCoreBlockEntity core) {
        SubLevel body = Sable.HELPER.getContaining(level, core.getBlockPos());
        if (body == null) {
            return List.of();
        }
        Map<String, int[]> counts = new LinkedHashMap<>();   // id -> {tier, count}
        for (SubLevel part : WariumCompat.parts(level, WariumCompat.root(level, body))) {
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
                for (SubLevel part : parts) {
                    Pose3dc pose = part.logicalPose();
                    for (WalkerGuns.Gun gun : WalkerGuns.guns(level, part)) {
                        // Fires only when the shell would actually reach the lock (see WalkerGuns.clearShot).
                        if (choice.id().equals(BuiltInRegistries.BLOCK.getKey(level.getBlockState(gun.pos()).getBlock()).toString())
                                && WalkerGuns.inRange(pose, gun, lock.point())
                                && WalkerGuns.aimAt(level, pose, gun.pos(), lock.point())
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
        Vec3 target = TurretAim.lookSpot(level, pilot, core);
        boolean pulse = choice.held() && PULSED.putIfAbsent(pilot.getUUID(), true) == null;
        for (SubLevel part : WariumCompat.parts(level, WariumCompat.root(level, body))) {
            Pose3dc pose = part.logicalPose();
            for (WalkerGuns.Gun gun : WalkerGuns.guns(level, part)) {
                if (!choice.id().equals(BuiltInRegistries.BLOCK.getKey(level.getBlockState(gun.pos()).getBlock()).toString())) {
                    continue;
                }
                WalkerGuns.aim(level, pose, gun.pos(), dev.letitwalkautopilot.util.Ballistics.aimPoint(
                        pose.transformPosition(Vec3.atCenterOf(gun.pos())), target,
                        TurretAim.wariumSpeed(level, gun.pos())));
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
