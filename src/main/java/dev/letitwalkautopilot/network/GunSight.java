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

    /**
     * The sight, if one arrived lately (the server sends one every quarter second while piloting a walker or using a
     * controller with gun swivels bound to it; a controller's goes stale sooner, so leaving it ends the view quickly).
     */
    @Nullable
    public static AutopilotNetwork.GunSightPayload current() {
        AutopilotNetwork.GunSightPayload p = latest;
        long age = System.currentTimeMillis() - receivedAt;
        return p != null && age < (p.remote() ? 600 : 1000) ? p : null;
    }

    /** True while using a controller that has gun swivels bound to it. */
    public static boolean controlling() {
        AutopilotNetwork.GunSightPayload p = current();
        return p != null && p.remote();
    }
}
