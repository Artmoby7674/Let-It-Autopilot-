package dev.letitwalkautopilot.client;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.compat.WariumRename;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.CommonComponents;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;

import java.util.List;

/** Before any world is opened: says which old Warium blocks have no new name yet and would vanish. */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class WariumRenameWarning {
    private static boolean shown;

    private WariumRenameWarning() {
    }

    @SubscribeEvent
    public static void onOpening(ScreenEvent.Opening event) {
        List<String> missing = WariumRename.unmatched();
        if (shown || missing.isEmpty() || !(event.getNewScreen() instanceof TitleScreen title)) {
            return;
        }
        shown = true;
        String some = String.join(", ", missing.subList(0, Math.min(6, missing.size())));
        event.setNewScreen(new AlertScreen(() -> Minecraft.getInstance().setScreen(title),
                Component.translatable("letitwalk_autopilot.warium_rename.title"),
                Component.translatable("letitwalk_autopilot.warium_rename.text", missing.size(), some),
                CommonComponents.GUI_PROCEED, true));
    }
}
