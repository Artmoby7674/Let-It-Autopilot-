package dev.letitwalkautopilot;

import dev.letitwalkautopilot.client.MechConfigScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/** Client-only setup: the config menu (Mods, Let It Autopilot, Config) opens the wild mech spawn list. */
@Mod(value = LetItWalkAutopilot.MODID, dist = Dist.CLIENT)
public final class LetItWalkAutopilotClient {
    public LetItWalkAutopilotClient(ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class, MechConfigScreen::new);
    }
}
