package dev.letitwalkautopilot.client;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.CalculatePlayerTurnEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

/**
 * While the sights are up, "Toggle Zoom" (left Ctrl by default) or holding "Hold Zoom" (unbound by default), both
 * under Let It Autopilot in Controls, once for walkers and once for control blocks, zooms in smoothly onto the main
 * sight (it sits at the centre of the screen, so a
 * narrower view zooms onto it). The mouse slows down with the zoom. Right click, using a controller, locks onto what
 * is under the sight (see SwivelControl) and does nothing else meanwhile.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class SightZoom {
    /** How fast the view eases toward the zoom, per second. */
    private static final double EASE = 12.0;

    private static double target = 1.0;
    private static boolean toggled;
    private static double zoom = 1.0;
    private static long lastFrame;

    private SightZoom() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        boolean up = mc.player != null && AimCrosshair.sightsUp();
        if (!WeaponSelect.down(mc, mc.options.keyUse.getKey())) {
            lockSent = false;
        }
        if (!up) {
            toggled = false;   // lowering the sights ends the zoom
        }
        boolean held = up && mc.screen == null && (toggled
                || WeaponSelect.pressed(mc, WeaponKeys.current().zoomHold()));
        target = held ? (dev.letitwalkautopilot.config.AutopilotClientConfig.SPEC.isLoaded()
                ? dev.letitwalkautopilot.config.AutopilotClientConfig.ZOOM.get() : 4.0) : 1.0;
    }

    private static boolean toggleDown;
    /** The toggle key went down but is also held for the weapon list's keys: it counts when let go, if alone. */
    private static boolean toggleWaits;
    /** The held right click already locked. */
    private static boolean lockSent;

    /**
     * The toggle is read from the keyboard itself: typewriters swallow key presses, and Minecraft's own key handling
     * ignores a key like Shift or Ctrl set on its own, or any key while one of those is held.
     */
    @SubscribeEvent
    public static void onFrame(net.neoforged.neoforge.client.event.RenderFrameEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        WeaponKeys.Set keys = WeaponKeys.current();
        boolean listening = mc.player != null && mc.screen == null && mc.isWindowActive() && AimCrosshair.sightsUp();
        boolean down = listening && WeaponSelect.pressed(mc, keys.zoomToggle());
        if (!listening) {
            toggleWaits = false;
        } else if (down && !toggleDown) {
            if (keys.previous().getKeyModifier().matches(keys.zoomToggle().getKey())
                    || keys.next().getKeyModifier().matches(keys.zoomToggle().getKey())) {
                toggleWaits = true;   // Shift for the zoom and Shift + Z for the list, say
            } else {
                toggled = !toggled;
            }
        } else if (toggleWaits && (WeaponSelect.down(mc, keys.previous().getKey())
                || WeaponSelect.down(mc, keys.next().getKey()))) {
            toggleWaits = false;   // it was for the list
        } else if (toggleWaits && !down) {
            toggleWaits = false;
            toggled = !toggled;
        }
        toggleDown = down;
    }

    @SubscribeEvent
    public static void onFov(ViewportEvent.ComputeFov event) {
        if (!event.usedConfiguredFov()) {
            return;   // the hand's own view: leave it
        }
        long now = System.nanoTime();
        double dt = lastFrame == 0 ? 0 : Math.min(0.1, (now - lastFrame) / 1.0e9);
        lastFrame = now;
        zoom += (target - zoom) * (1 - Math.exp(-EASE * dt));
        if (Math.abs(zoom - target) < 1.0e-3) {
            zoom = target;
        }
        if (zoom > 1.0) {
            event.setFOV(event.getFOV() / zoom);
        }
    }

    /** Slower mouse while zoomed, so a turn moves the view across the screen as fast as unzoomed. */
    @SubscribeEvent
    public static void onTurn(CalculatePlayerTurnEvent event) {
        if (zoom <= 1.0) {
            return;
        }
        // Minecraft turns by (0.6 s + 0.2)^3: scale that by 1 / zoom.
        double s = event.getMouseSensitivity();
        double scaled = ((0.6 * s + 0.2) / Math.cbrt(zoom) - 0.2) / 0.6;
        event.setMouseSensitivity(Math.max(-0.333, scaled));
    }

    /** How much the view is zoomed this frame (1: not at all). */
    public static double current() {
        return zoom;
    }

    /**
     * Right click, using a controller with the sights up, locks onto what is under the sight instead of using items
     * or blocks. Cancelled first thing, so other mods never see the click: Create would take it as leaving the lectern
     * controller being used.
     */
    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.HIGHEST)
    public static void onInteract(InputEvent.InteractionKeyMappingTriggered event) {
        if (event.isUseItem() && AimCrosshair.sightsUp() && dev.letitwalkautopilot.network.GunSight.controlling()) {
            event.setCanceled(true);
            event.setSwingHand(false);
            if (lockSent) {
                return;   // still the same click: Minecraft repeats it while the button is held
            }
            lockSent = true;
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                    dev.letitwalkautopilot.network.AutopilotNetwork.LockClickPayload.INSTANCE);
        }
    }
}
