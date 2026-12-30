package dev.letitwalkautopilot.network;

import java.util.List;

/** The weapons of the walker this client pilots, by kind, as the server last sent them. */
public final class WeaponListClient {
    private static volatile List<AutopilotNetwork.WeaponGroup> groups = List.of();

    private static volatile long receivedAt;

    private WeaponListClient() {
    }

    static void receive(AutopilotNetwork.WeaponListPayload payload) {
        groups = List.copyOf(payload.groups());
        var level = net.minecraft.client.Minecraft.getInstance().level;
        receivedAt = level == null ? 0 : level.getGameTime();
    }

    public static List<AutopilotNetwork.WeaponGroup> groups() {
        return groups;
    }

    /** Game time when the list came, to count reloads down in between. */
    public static long receivedAt() {
        return receivedAt;
    }

    /** Forgets the list (piloting stopped); the server sends it again when piloting starts. */
    public static void clear() {
        groups = List.of();
    }
}
