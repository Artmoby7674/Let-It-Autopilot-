package dev.letitwalkautopilot.network;

import org.jetbrains.annotations.Nullable;

/** The latest gun sight the server sent this client (no client-only classes here, so the payload is safe anywhere). */
public final class GunSight {
    @Nullable
    private static volatile AutopilotNetwork.GunSightPayload latest;
    private static volatile int age;
    /** The sight is dropped after this many client ticks without a new one (the server tells when it ends, see below). */
    private static final int KEEP = 100;

    private GunSight() {
    }

    static void receive(AutopilotNetwork.GunSightPayload payload) {
        if (payload.remote() && payload.own().isEmpty()) {
            // The server's word that this player left their controller (see SwivelControl).
            AutopilotNetwork.GunSightPayload p = latest;
            if (p != null && p.remote()) {
                latest = null;
            }
            return;
        }
        latest = payload;
        age = 0;
    }

    /**
     * Every client tick. Counted in ticks the game really ran, not by the clock: a freeze or the pause menu must not
     * end the sight, which would throw the aiming camera out of its view and back.
     */
    public static void tick(boolean inWorld, boolean paused) {
        if (!inWorld) {
            latest = null;
        } else if (!paused && age < KEEP) {
            age++;
        }
    }

    /**
     * The sight, if one arrived lately (the server sends one every quarter second while piloting a walker or using a
     * controller with gun swivels bound to it). It outlasts a lag spike; leaving a controller ends it at once.
     */
    @Nullable
    public static AutopilotNetwork.GunSightPayload current() {
        AutopilotNetwork.GunSightPayload p = latest;
        return p != null && age < KEEP ? p : null;
    }

    /** True while using a controller that has gun swivels bound to it. */
    public static boolean controlling() {
        AutopilotNetwork.GunSightPayload p = current();
        return p != null && p.remote();
    }
}
