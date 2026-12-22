package dev.letitwalkautopilot.data;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddReloadListenerEvent;

/** Registers the addon's datapack folders (weapons, behaviors, mechs), reloaded with /reload. */
@EventBusSubscriber(modid = "letitwalk_autopilot")
public final class AutopilotData {
    private AutopilotData() {
    }

    @SubscribeEvent
    static void onReloadListeners(AddReloadListenerEvent event) {
        event.addListener(new WeaponProfiles());
        event.addListener(new WalkerBehaviors());
        event.addListener(new DataMechs());
    }
}
