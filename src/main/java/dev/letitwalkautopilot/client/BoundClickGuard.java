package dev.letitwalkautopilot.client;

import dev.letitwalk.client.PilotInput;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.network.PilotBindingsClient;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * While piloting, a click with a frequency bound to it only sends its signal: it never starts breaking (or using) the
 * block it hits, even in creative where breaking is instant. The server refuses it too (see PilotBindings).
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class BoundClickGuard {
    private BoundClickGuard() {
    }

    @SubscribeEvent
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getLevel().isClientSide() && PilotInput.isActive()
                && (PilotBindingsClient.bound(1) || WeaponSelect.armed())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel().isClientSide() && PilotInput.isActive() && PilotBindingsClient.bound(0)) {
            event.setCanceled(true);
        }
    }
}
