package dev.letitwalkautopilot.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyModifier;
import org.lwjgl.glfw.GLFW;

/**
 * Keybinds for the pilot's weapon list, under "Let It Autopilot" in Controls. Defaults are Shift and the two keys at
 * the bottom left of the keyboard (Z and X on QWERTY, W and X on AZERTY).
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class WeaponKeys {
    public static final String CATEGORY = "key.categories.letitwalk_autopilot";

    public static final KeyMapping PREVIOUS = new KeyMapping("key.letitwalk_autopilot.weapon_previous",
            KeyConflictContext.IN_GAME, KeyModifier.SHIFT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Z, CATEGORY);
    public static final KeyMapping NEXT = new KeyMapping("key.letitwalk_autopilot.weapon_next",
            KeyConflictContext.IN_GAME, KeyModifier.SHIFT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_X, CATEGORY);
    /**
     * Only while the sights are up: so the zoom keys may share a key with movement (sprint) without Controls
     * showing a conflict.
     */
    public static final net.neoforged.neoforge.client.settings.IKeyConflictContext AIMING =
            new net.neoforged.neoforge.client.settings.IKeyConflictContext() {
                @Override
                public boolean isActive() {
                    return KeyConflictContext.IN_GAME.isActive() && AimCrosshair.sightsUp();
                }

                @Override
                public boolean conflicts(net.neoforged.neoforge.client.settings.IKeyConflictContext other) {
                    return other == this;
                }
            };
    /** Zoom onto the sight while aiming, on and off at each press; the sprint key (left Ctrl) by default. */
    public static final KeyMapping ZOOM_TOGGLE = new KeyMapping("key.letitwalk_autopilot.zoom_toggle",
            AIMING, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_CONTROL, CATEGORY);
    /** Zoom onto the sight while held; unbound by default. */
    public static final KeyMapping ZOOM_HOLD = new KeyMapping("key.letitwalk_autopilot.zoom_hold",
            AIMING, InputConstants.UNKNOWN, CATEGORY);

    private WeaponKeys() {
    }

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(PREVIOUS);
        event.register(NEXT);
        event.register(ZOOM_TOGGLE);
        event.register(ZOOM_HOLD);
    }
}
