package dev.letitwalkautopilot.client;

import com.simibubi.create.foundation.item.ItemDescription;
import com.simibubi.create.foundation.item.TooltipModifier;
import dev.letitwalkautopilot.block.AutopilotBlocks;
import net.createmod.catnip.lang.FontHelper;
import net.minecraft.world.item.Item;

/**
 * Create's "Hold [Shift] for Summary" tooltips on this addon's items, in Create's colours. The texts are language
 * keys after the item's own name key (block.letitwalk_autopilot.gun_swivel, item.letitwalk_autopilot.walker_plan, ...):
 * <pre>
 *   &lt;name key&gt;.tooltip.summary      the description under the name
 *   &lt;name key&gt;.tooltip.condition1   "When ..." heading (grey)
 *   &lt;name key&gt;.tooltip.behaviour1   what happens then (indented)
 *   ... condition2 / behaviour2, and so on
 * </pre>
 * Words between _underscores_ are highlighted. An item without a summary key shows no extra tooltip.
 */
public final class CreateTooltips {
    private CreateTooltips() {
    }

    public static void register() {
        for (var register : java.util.List.of(AutopilotBlocks.ITEMS, dev.letitwalkautopilot.ant.CourierAnts.ITEMS)) {
            for (var entry : register.getEntries()) {
                Item item = entry.get();
                TooltipModifier.REGISTRY.register(item,
                        new ItemDescription.Modifier(item, FontHelper.Palette.STANDARD_CREATE));
            }
        }
    }
}
