package dev.letitwalkautopilot.compat;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.walker.WalkerTracker;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.weapon.WalkerPilots;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Who a walker belongs to, so walkers of friends never fight: the player who last piloted it, or who first set up its
 * autopilot. Kept by the walker's own id, which Let it Walk gives each Walker Core and keeps across reloads (positions
 * will not do: Sable gives a new walker the place of one that is gone). Friends are the
 * same player, or with Open Parties and Claims installed, players in the same party or allied parties.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID)
public final class WalkerOwners extends SavedData {
    private static final String NAME = LetItWalkAutopilot.MODID + "_walker_owners";
    private static final SavedData.Factory<WalkerOwners> FACTORY =
            new SavedData.Factory<>(WalkerOwners::new, WalkerOwners::load);
    private static final boolean OPAC = ModList.get().isLoaded("openpartiesandclaims");
    private static boolean opacFailed;

    private final Map<String, UUID> owners = new HashMap<>();

    private static WalkerOwners get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    @Nullable
    private static WalkerCoreBlockEntity core(ServerLevel level, @Nullable BlockPos pos) {
        return pos != null && level.isLoaded(pos) && level.getBlockEntity(pos) instanceof WalkerCoreBlockEntity be ? be : null;
    }

    /**
     * The key of a walker. Owners saved by position (before 1.1.20) move over to the id of the walker standing there
     * now, once; not to a wild mech, which has no owner.
     */
    private String key(ServerLevel level, WalkerCoreBlockEntity core) {
        String id = "id|" + core.walkerId();
        UUID old = owners.remove(level.dimension().location() + "|" + core.getBlockPos().asLong());
        if (old != null) {
            if (!wild(level, core)) {
                owners.putIfAbsent(id, old);
            }
            setDirty();
        }
        return id;
    }

    private static boolean wild(ServerLevel level, WalkerCoreBlockEntity core) {
        SubLevel body = Sable.HELPER.getContaining(level, core.getBlockPos());
        return body != null && dev.letitwalkautopilot.util.PlotScan.find(body,
                dev.letitwalkautopilot.blockentity.AutopilotBlockEntity.class,
                dev.letitwalkautopilot.blockentity.AutopilotBlockEntity::isWild) != null;
    }

    /** Records the owner of the walker whose core is at {@code core}; {@code replace}: even if it has one. */
    public static void claim(ServerLevel level, BlockPos core, UUID player, boolean replace) {
        WalkerCoreBlockEntity be = core(level, core);
        if (be == null) {
            return;
        }
        WalkerOwners data = get(level.getServer());
        String k = data.key(level, be);
        UUID old = data.owners.get(k);
        if (old == null || replace && !old.equals(player)) {
            data.owners.put(k, player);
            data.setDirty();
        }
    }

    /** The owner of the walker {@code any} belongs to (body, leg or turret), or null for none (a wild mech). */
    @Nullable
    public static UUID ownerOf(ServerLevel level, SubLevel any) {
        SubLevel body = dev.letitwalkautopilot.weapon.WalkerGuns.vehicle(level, any);
        WalkerCoreBlockEntity core = core(level, WalkerTracker.coreOf(body));
        if (core == null) {
            return null;
        }
        WalkerOwners data = get(level.getServer());
        return data.owners.get(data.key(level, core));
    }

    /**
     * Whether a player may change the autopilot at {@code pos} (its mode, plan or Player ID). Without Open Parties and
     * Claims, anyone; with it, not in a stranger's claim, and not on a stranger's walker. Wild mechs are anyone's.
     */
    public static boolean mayCommand(ServerLevel level, BlockPos pos, net.minecraft.world.entity.player.Player player) {
        if (player.isSpectator() || !mayUse(level, pos, player)) {
            return false;
        }
        SubLevel on = Sable.HELPER.getContaining(level, pos);
        if (!partiesActive() || on == null || level.getBlockEntity(pos)
                instanceof dev.letitwalkautopilot.blockentity.AutopilotBlockEntity be && be.isWild()) {
            return true;
        }
        UUID owner = ownerOf(level, on);
        return owner == null || friends(level.getServer(), owner, player.getUUID());
    }

    /** Whether the walker of this core is a wild mech. */
    public static boolean isWild(ServerLevel level, WalkerCoreBlockEntity core) {
        return wild(level, core);
    }

    /** The owner of the walker of this core, or null. */
    @Nullable
    public static UUID ownerOf(ServerLevel level, WalkerCoreBlockEntity core) {
        WalkerOwners data = get(level.getServer());
        return data.owners.get(data.key(level, core));
    }

    /** Whether a walker of {@code owner} may change the block at a world position: not in a stranger's claim. */
    public static boolean mayBreak(ServerLevel level, BlockPos pos, @Nullable UUID owner) {
        if (!partiesActive()) {
            return true;
        }
        try {
            UUID claimed = OpacCompat.claimOwner(level, pos);
            return claimed == null || friends(level.getServer(), claimed, owner);
        } catch (RuntimeException e) {
            LetItWalkAutopilot.LOGGER.warn("Open Parties and Claims claim check failed; block left alone", e);
            return false;
        } catch (LinkageError e) {
            opacFailed = true;
            LetItWalkAutopilot.LOGGER.warn("Open Parties and Claims claim check failed; claims are not checked", e);
            return true;
        }
    }

    /** Whether Open Parties and Claims is installed and working. */
    public static boolean partiesActive() {
        return OPAC && !opacFailed;
    }

    /**
     * Whether a player may work gun swivels and controllers at {@code pos} (bind, assemble, fold): anywhere without
     * Open Parties and Claims; with it, outside claims or in a claim of theirs, their party's or an allied party's.
     * A block on a structure is judged where the structure is in the world.
     */
    public static boolean mayUse(ServerLevel level, BlockPos pos, net.minecraft.world.entity.player.Player player) {
        if (!partiesActive()) {
            return true;
        }
        try {
            BlockPos at = pos;
            SubLevel on = dev.ryanhcode.sable.Sable.HELPER.getContaining(level, pos);
            if (on != null) {
                at = BlockPos.containing(on.logicalPose().transformPosition(net.minecraft.world.phys.Vec3.atCenterOf(pos)));
            }
            UUID owner = OpacCompat.claimOwner(level, at);
            return owner == null || friends(level.getServer(), owner, player.getUUID());
        } catch (RuntimeException e) {
            LetItWalkAutopilot.LOGGER.warn("Open Parties and Claims claim check failed; refused this once", e);
            return false;
        } catch (LinkageError e) {
            opacFailed = true;
            LetItWalkAutopilot.LOGGER.warn("Open Parties and Claims claim check failed; claims are not checked", e);
            return true;
        }
    }

    /** Whether two players are friends: the same player, same party or allied parties. */
    public static boolean friends(MinecraftServer server, @Nullable UUID a, @Nullable UUID b) {
        if (a == null || b == null) {
            return false;
        }
        if (a.equals(b)) {
            return true;
        }
        if (!OPAC || opacFailed) {
            return false;
        }
        try {
            return OpacCompat.friends(server, a, b);
        } catch (RuntimeException e) {
            LetItWalkAutopilot.LOGGER.warn("Open Parties and Claims party check failed", e);
            return false;
        } catch (LinkageError e) {
            opacFailed = true;
            LetItWalkAutopilot.LOGGER.warn("Open Parties and Claims party check failed; walkers will only spare "
                    + "their own owner's walkers", e);
            return false;
        }
    }

    /** Whether two walkers (any of their parts) belong to friends. */
    public static boolean friendlyWalkers(ServerLevel level, SubLevel a, SubLevel b) {
        return friends(level.getServer(), ownerOf(level, a), ownerOf(level, b));
    }

    /** Pilots own what they pilot (checked every second). */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % 20 != 0) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            WalkerCoreBlockEntity core = WalkerPilots.coreOf(player);
            if (core != null && core.getLevel() instanceof ServerLevel level
                    && Sable.HELPER.getContaining(level, core.getBlockPos()) != null) {
                claim(level, core.getBlockPos(), player.getUUID(), true);
            }
        }
    }

    private static WalkerOwners load(CompoundTag tag, HolderLookup.Provider registries) {
        WalkerOwners data = new WalkerOwners();
        for (Tag t : tag.getList("Owners", Tag.TAG_COMPOUND)) {
            CompoundTag e = (CompoundTag) t;
            if (e.hasUUID("Owner")) {
                data.owners.put(e.getString("Core"), e.getUUID("Owner"));
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        owners.forEach((k, v) -> {
            CompoundTag e = new CompoundTag();
            e.putString("Core", k);
            e.putUUID("Owner", v);
            list.add(e);
        });
        tag.put("Owners", list);
        return tag;
    }
}
