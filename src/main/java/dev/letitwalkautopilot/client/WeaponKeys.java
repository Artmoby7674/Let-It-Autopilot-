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

    private WeaponKeys() {
    }

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(PREVIOUS);
        event.register(NEXT);
    }
}
