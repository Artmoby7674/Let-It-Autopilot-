package dev.letitwalkautopilot.network;

import dev.letitwalkautopilot.steam.SteamBoost;
import net.minecraft.network.chat.Component;

/** What the server last said about the steam boost of the walker this client pilots. */
public final class SteamClient {
    private static volatile AutopilotNetwork.SteamPayload status =
            new AutopilotNetwork.SteamPayload(false, false, false, 1, 0, 0);

    private SteamClient() {
    }

    static void receive(AutopilotNetwork.SteamPayload payload) {
        status = payload;
    }

    public static boolean enabled() {
        return status.enabled();
    }

    /** The highest gear, given the one the shaft allows. */
    public static int topGear(int byShaft) {
        return byShaft >= SteamBoost.GEAR - 1 && status.open() ? SteamBoost.GEAR : Math.min(byShaft, SteamBoost.GEAR - 1);
    }

    /** Boiler pressure for the core, 0 to 1. */
    public static float pressure() {
        return status.boiler() ? status.pressure() / 100F : 0;
    }

    /** Why gear 6 is shut. */
    public static Component whyShut() {
        return status.boiler()
                ? Component.translatable("letitwalk_autopilot.steam.weak", status.needed(), status.free())
                : Component.translatable("letitwalk_autopilot.steam.no_boiler", status.needed());
    }
}
