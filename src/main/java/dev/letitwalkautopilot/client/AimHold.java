package dev.letitwalkautopilot.client;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;

import java.lang.reflect.Field;

/**
 * When the guns stop following the camera and hold their aim: in Minecraft's front view (the camera faces the
 * player, so its look points backwards), and while Ji AFK Cinematic films the player with the camera.
 */
public final class AimHold {
    private static final String[] CINEMATIC_CLASSES = {
            "com.ji.afkcinematic.variants.v1_21_1.cinematic.CinematicCameraManager",
            "com.ji.afkcinematic.variants.v1_21.cinematic.CinematicCameraManager"
    };
    private static boolean looked;
    private static Field cinematicActive;

    private AimHold() {
    }

    /** Whether the aim should stay where it was. */
    public static boolean held() {
        return Minecraft.getInstance().options.getCameraType() == CameraType.THIRD_PERSON_FRONT || cinematic();
    }

    /** Ji AFK Cinematic is moving the camera (read from its own state; false when it is not installed). */
    public static boolean cinematic() {
        if (!looked) {
            looked = true;
            if (net.neoforged.fml.ModList.get().isLoaded("ji_afk_cinematic")) {
                for (String name : CINEMATIC_CLASSES) {
                    try {
                        Field f = Class.forName(name).getDeclaredField("active");
                        f.setAccessible(true);
                        cinematicActive = f;
                        break;
                    } catch (ReflectiveOperationException | RuntimeException ignored) {
                        // that variant is not the one loaded
                    }
                }
                if (cinematicActive == null) {
                    LetItWalkAutopilot.LOGGER.warn("Ji AFK Cinematic found, but not its camera state: aim is not held during its cinematics");
                }
            }
        }
        if (cinematicActive == null) {
            return false;
        }
        try {
            return cinematicActive.getBoolean(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            cinematicActive = null;
            return false;
        }
    }
}
