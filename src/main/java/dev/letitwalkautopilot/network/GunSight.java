package dev.letitwalkautopilot.network;

import org.jetbrains.annotations.Nullable;

/** The latest gun sight the server sent this client (no client-only classes here, so the payload is safe anywhere). */
public final class GunSight {
    @Nullable
    private static volatile AutopilotNetwork.GunSightPayload latest;
    private static volatile long receivedAt;

    private GunSight() {
    }

    static void receive(AutopilotNetwork.GunSightPayload payload) {
        latest = payload;
        receivedAt = System.currentTimeMillis();
    }

    /** The sight, if one arrived in the last second (the server sends one every quarter second while piloting). */
    @Nullable
    public static AutopilotNetwork.GunSightPayload current() {
        return System.currentTimeMillis() - receivedAt < 1000 ? latest : null;
    }
}
