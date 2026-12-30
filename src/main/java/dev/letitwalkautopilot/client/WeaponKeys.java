package dev.letitwalkautopilot.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.letitwalk.client.PilotInput;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.network.GunSight;
import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.IKeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyModifier;
import org.lwjgl.glfw.GLFW;

/**
 * Keybinds for the weapon list and the zoom, under "Let It Autopilot" in Controls: one set for piloting a walker and
 * one for control blocks (typewriters, lectern controllers and the like with gun swivels bound to them). Both start
 * out the same: Shift and the two keys at the bottom left of the keyboard (Z and X on QWERTY, W and X on AZERTY) for
 * the list, left Ctrl to toggle the zoom, nothing for holding it.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class WeaponKeys {
    public static final String CATEGORY = "key.categories.letitwalk_autopilot";

    /**
     * Where a set of keys works. Only keys of the same set conflict, so the two sets may share keys with each other
     * and with movement without Controls showing a conflict.
     */
    private record Place(boolean walker) implements IKeyConflictContext {
        @Override
        public boolean isActive() {
            return KeyConflictContext.IN_GAME.isActive()
                    && (walker ? PilotInput.isActive() : !PilotInput.isActive() && GunSight.controlling());
        }

        @Override
        public boolean conflicts(IKeyConflictContext other) {
            return equals(other);
        }
    }

    /** The keys of one place. */
    public record Set(KeyMapping previous, KeyMapping next, KeyMapping zoomToggle, KeyMapping zoomHold) {
        private static Set of(String prefix, IKeyConflictContext place) {
            return new Set(
                    new KeyMapping(prefix + "weapon_previous", place, KeyModifier.SHIFT, InputConstants.Type.KEYSYM,
                            GLFW.GLFW_KEY_Z, CATEGORY),
                    new KeyMapping(prefix + "weapon_next", place, KeyModifier.SHIFT, InputConstants.Type.KEYSYM,
                            GLFW.GLFW_KEY_X, CATEGORY),
                    new KeyMapping(prefix + "zoom_toggle", place, InputConstants.Type.KEYSYM,
                            GLFW.GLFW_KEY_LEFT_CONTROL, CATEGORY),
                    new KeyMapping(prefix + "zoom_hold", place, InputConstants.UNKNOWN, CATEGORY));
        }
    }

    /** Piloting a walker (the names these keys always had, so players keep their settings). */
    public static final Set WALKER = Set.of("key.letitwalk_autopilot.", new Place(true));
    /** Using a control block. */
    public static final Set CONTROL = Set.of("key.letitwalk_autopilot.control.", new Place(false));

    private WeaponKeys() {
    }

    /** The keys that count now. */
    public static Set current() {
        return PilotInput.isActive() ? WALKER : CONTROL;
    }

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        for (Set set : new Set[]{WALKER, CONTROL}) {
            event.register(set.previous());
            event.register(set.next());
            event.register(set.zoomToggle());
            event.register(set.zoomHold());
        }
    }
}
