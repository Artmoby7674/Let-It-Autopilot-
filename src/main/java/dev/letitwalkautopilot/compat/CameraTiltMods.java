package dev.letitwalkautopilot.compat;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.neoforged.fml.ModList;

/**
 * Optional: Aero Cam Sync and Aero Player Tilt tilt the camera with the structure the player is on, on their own
 * (around Sable's camera lock). While the aiming camera is unlocked, both are asked to stand aside, through their
 * APIs, for a short lease renewed every tick and given back when it ends.
 */
public final class CameraTiltMods {
    /** How long each lease lasts (ms): a few ticks, so a stopped game or crash never leaves them off for long. */
    private static final long LEASE_MS = 250;
    private static Boolean camSync;
    private static Boolean playerTilt;
    private static boolean broken;

    private CameraTiltMods() {
    }

    /** Keeps them from tilting the camera a little longer (call every tick while unlocked). */
    public static void suppress() {
        run(true);
    }

    /** Lets them tilt the camera again. */
    public static void release() {
        run(false);
    }

    private static void run(boolean suppress) {
        if (broken) {
            return;
        }
        if (camSync == null) {
            camSync = ModList.get().isLoaded("aero_cam_sync");
            playerTilt = ModList.get().isLoaded("aero_player_tilt");
        }
        try {
            if (camSync) {
                Apis.camSync(suppress);
            }
            if (playerTilt) {
                Apis.playerTilt(suppress);
            }
        } catch (Throwable t) {
            broken = true;
            LetItWalkAutopilot.LOGGER.warn("Could not ask the camera tilt mods to stand aside", t);
        }
    }

    /** The calls into their APIs: only loaded once one of them is known to be installed. */
    private static final class Apis {
        private static com.playsi.aero_cam_sync.api.AcsHandle camSync;
        private static com.mlh.aero_player_tilt.api.PlayerTiltApi.Handle playerTilt;

        static void camSync(boolean suppress) {
            if (camSync == null) {
                camSync = com.playsi.aero_cam_sync.api.AeroCamSyncApi.forMod(LetItWalkAutopilot.MODID);
            }
            if (suppress) {
                camSync.suppress(LEASE_MS);
            } else {
                camSync.release();
            }
        }

        static void playerTilt(boolean suppress) {
            if (playerTilt == null) {
                playerTilt = com.mlh.aero_player_tilt.api.PlayerTiltApi.forMod(LetItWalkAutopilot.MODID);
            }
            if (suppress) {
                playerTilt.suppress(LEASE_MS);
            } else {
                playerTilt.release();
            }
        }
    }
}
