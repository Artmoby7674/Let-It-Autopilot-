package dev.letitwalkautopilot.spawn;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.config.AutopilotConfig;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * World-wide (not per-player) record of wild mechs, kept in the overworld's data folder:
 * <ul>
 *   <li>the wild mechs that are alive and where they were last seen, so new ones do not spawn on top of them;</li>
 *   <li>the places where mechs were defeated, which never get ambushes again;</li>
 *   <li>world progress: +1 per defeated mech, -1 each time a player flees an aggressive mech. It unlocks bigger
 *   size classes for everyone (or locks them again).</li>
 * </ul>
 */
public final class MechWorldData extends SavedData {
    private static final String NAME = LetItWalkAutopilot.MODID + "_world";
    /** A wild mech not seen for this long (10 in-game days) no longer blocks spawns, in case it was deleted. */
    private static final long FORGET_AFTER = 24000L * 10;

    private static final SavedData.Factory<MechWorldData> FACTORY =
            new SavedData.Factory<>(MechWorldData::new, MechWorldData::load);

    private record Live(String dimension, double x, double z, int sizeClass, long lastSeen) {
    }

    private record Cleared(String dimension, double x, double z) {
    }

    private final Map<Long, Live> live = new HashMap<>();
    private final List<Cleared> cleared = new ArrayList<>();
    private int defeated;

    public static MechWorldData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    public int defeated() {
        return defeated;
    }

    /** The biggest size class that may spawn now. Classes 1-7 unlock as mechs are defeated; 8 needs more. */
    public int maxSizeClass() {
        int perClass = Math.max(1, AutopilotConfig.DEFEATS_PER_CLASS.get());
        int max = Math.min(7, 1 + defeated / perClass);
        return defeated >= AutopilotConfig.CLASS8_DEFEATS.get() ? 8 : max;
    }

    /** Records a new wild mech, or updates where an existing one is. */
    public void seen(long id, String dimension, double x, double z, int sizeClass, long now) {
        Live old = live.get(id);
        live.put(id, new Live(dimension, x, z, sizeClass > 0 ? sizeClass : old == null ? 1 : old.sizeClass(), now));
        setDirty();
    }

    /** A wild mech was beaten (or taken over): its area becomes safe for good and progress goes up. */
    public void defeat(long id, String dimension, double x, double z) {
        live.remove(id);
        cleared.add(new Cleared(dimension, x, z));
        defeated++;
        setDirty();
        LetItWalkAutopilot.LOGGER.info("Wild mech defeated at {}, {} ({} defeated in total)", (long) x, (long) z,
                defeated);
    }

    /**
     * A player escaped a wild aggressive mech (it gave up the chase). Fleeing takes progress back down, so smaller
     * mechs spawn again. Never below zero.
     */
    public void fled() {
        if (defeated > 0) {
            defeated--;
            setDirty();
        }
        LetItWalkAutopilot.LOGGER.info("A player fled a wild mech ({} progress left)", defeated);
    }

    /** True if a defeat cleared this spot. */
    public boolean isCleared(String dimension, double x, double z) {
        double r = AutopilotConfig.CLEARED_RADIUS.get();
        for (Cleared c : cleared) {
            if (c.dimension().equals(dimension) && Math.hypot(c.x() - x, c.z() - z) <= r) {
                return true;
            }
        }
        return false;
    }

    /** True if a living wild mech is too close to this spot for another to spawn. */
    public boolean hasLiveMechNear(String dimension, double x, double z, long now) {
        double r = AutopilotConfig.SPAWN_SPACING.get();
        boolean changed = false;
        boolean near = false;
        for (Iterator<Live> it = live.values().iterator(); it.hasNext(); ) {
            Live m = it.next();
            if (now - m.lastSeen() > FORGET_AFTER) {
                it.remove();
                changed = true;
            } else if (m.dimension().equals(dimension) && Math.hypot(m.x() - x, m.z() - z) <= r) {
                near = true;
            }
        }
        if (changed) {
            setDirty();
        }
        return near;
    }

    private static MechWorldData load(CompoundTag tag, HolderLookup.Provider registries) {
        MechWorldData data = new MechWorldData();
        data.defeated = tag.getInt("Defeated");
        ListTag liveList = tag.getList("Live", Tag.TAG_COMPOUND);
        for (int i = 0; i < liveList.size(); i++) {
            CompoundTag e = liveList.getCompound(i);
            data.live.put(e.getLong("Id"), new Live(e.getString("Dim"), e.getDouble("X"), e.getDouble("Z"),
                    e.getInt("Size"), e.getLong("Seen")));
        }
        ListTag clearedList = tag.getList("Cleared", Tag.TAG_COMPOUND);
        for (int i = 0; i < clearedList.size(); i++) {
            CompoundTag e = clearedList.getCompound(i);
            data.cleared.add(new Cleared(e.getString("Dim"), e.getDouble("X"), e.getDouble("Z")));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("Defeated", defeated);
        ListTag liveList = new ListTag();
        live.forEach((id, m) -> {
            CompoundTag e = new CompoundTag();
            e.putLong("Id", id);
            e.putString("Dim", m.dimension());
            e.putDouble("X", m.x());
            e.putDouble("Z", m.z());
            e.putInt("Size", m.sizeClass());
            e.putLong("Seen", m.lastSeen());
            liveList.add(e);
        });
        tag.put("Live", liveList);
        ListTag clearedList = new ListTag();
        for (Cleared c : cleared) {
            CompoundTag e = new CompoundTag();
            e.putString("Dim", c.dimension());
            e.putDouble("X", c.x());
            e.putDouble("Z", c.z());
            clearedList.add(e);
        }
        tag.put("Cleared", clearedList);
        return tag;
    }
}
