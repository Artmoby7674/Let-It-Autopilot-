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
 * While the sights are up, "Toggle Zoom" (the sprint key by default) or holding "Hold Zoom" (unbound by default), both
 * under Let It Autopilot in Controls, zooms in smoothly onto the main sight (it sits at the centre of the screen, so a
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
        while (WeaponKeys.ZOOM_TOGGLE.consumeClick()) {
            if (up && mc.screen == null) {
                toggled = !toggled;
            }
        }
        if (!up) {
            toggled = false;   // lowering the sights ends the zoom
        }
        boolean held = up && mc.screen == null && (toggled || WeaponKeys.ZOOM_HOLD.isDown());
        target = held ? (dev.letitwalkautopilot.config.AutopilotClientConfig.SPEC.isLoaded()
                ? dev.letitwalkautopilot.config.AutopilotClientConfig.ZOOM.get() : 4.0) : 1.0;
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
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                    dev.letitwalkautopilot.network.AutopilotNetwork.LockClickPayload.INSTANCE);
        }
    }
}
