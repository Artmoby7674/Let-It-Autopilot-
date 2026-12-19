package dev.letitwalkautopilot.weapon;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Who is piloting each walker, from Let it Walk's control packets (sent at least every 5 ticks while piloting). */
public final class WalkerPilots {
    /** A pilot counts as gone after this many ticks without a packet. */
    private static final long TIMEOUT = 15;

    private record Pilot(UUID player, long time) {
    }

    private static final Map<WalkerCoreBlockEntity, Pilot> PILOTS = Collections.synchronizedMap(new WeakHashMap<>());

    private WalkerPilots() {
    }

    public static void heard(WalkerCoreBlockEntity core, ServerPlayer player) {
        PILOTS.put(core, new Pilot(player.getUUID(), player.level().getGameTime()));
    }

    /** Every walker piloted right now, with its pilot. */
    public static void forEachPiloted(java.util.function.BiConsumer<WalkerCoreBlockEntity, ServerPlayer> action) {
        for (WalkerCoreBlockEntity core : java.util.List.copyOf(PILOTS.keySet())) {
            if (!core.isRemoved() && core.getLevel() instanceof ServerLevel level) {
                ServerPlayer pilot = pilot(level, core);
                if (pilot != null) {
                    action.accept(core, pilot);
                }
            }
        }
    }

    /** The walker this player pilots right now, or null. */
    @Nullable
    public static WalkerCoreBlockEntity coreOf(ServerPlayer player) {
        synchronized (PILOTS) {
            for (Map.Entry<WalkerCoreBlockEntity, Pilot> e : PILOTS.entrySet()) {
                if (e.getValue().player().equals(player.getUUID()) && !e.getKey().isRemoved()
                        && e.getKey().getLevel() instanceof ServerLevel level && pilot(level, e.getKey()) == player) {
                    return e.getKey();
                }
            }
        }
        return null;
    }

    /** The player piloting this walker right now, or null. */
    @Nullable
    public static ServerPlayer pilot(ServerLevel level, WalkerCoreBlockEntity core) {
        Pilot p = PILOTS.get(core);
        if (p == null || level.getGameTime() - p.time() > TIMEOUT) {
            return null;
        }
        return level.getServer().getPlayerList().getPlayer(p.player()) instanceof ServerPlayer sp
                && sp.level() == level ? sp : null;
    }
}
