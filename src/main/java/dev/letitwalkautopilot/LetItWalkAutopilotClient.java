package dev.letitwalkautopilot;

import dev.letitwalkautopilot.client.MechConfigScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/**
 * Client-only setup: the config menu (Mods, Let It Autopilot, Config) opens the wild mech spawn list, and our items get
 * Create's shift-for-summary tooltips.
 */
@Mod(value = LetItWalkAutopilot.MODID, dist = Dist.CLIENT)
public final class LetItWalkAutopilotClient {
    public LetItWalkAutopilotClient(net.neoforged.bus.api.IEventBus modBus, ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class, MechConfigScreen::new);
        // Create's shift-for-summary tooltips on our items.
        modBus.addListener((net.neoforged.fml.event.lifecycle.FMLClientSetupEvent e) ->
                e.enqueueWork(dev.letitwalkautopilot.client.CreateTooltips::register));
    }
}
