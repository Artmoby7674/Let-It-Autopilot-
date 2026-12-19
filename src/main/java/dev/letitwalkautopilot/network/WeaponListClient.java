package dev.letitwalkautopilot.network;

import java.util.List;

/** The weapons of the walker this client pilots, by kind, as the server last sent them. */
public final class WeaponListClient {
    private static volatile List<AutopilotNetwork.WeaponGroup> groups = List.of();

    private WeaponListClient() {
    }

    static void receive(AutopilotNetwork.WeaponListPayload payload) {
        groups = List.copyOf(payload.groups());
    }

    public static List<AutopilotNetwork.WeaponGroup> groups() {
        return groups;
    }

    /** Forgets the list (piloting stopped); the server sends it again when piloting starts. */
    public static void clear() {
        groups = List.of();
    }
}
