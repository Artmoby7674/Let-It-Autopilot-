package dev.letitwalkautopilot.mixin;

import dev.letitwalkautopilot.client.CreativeBanner;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Leaves a row for the addon's banner in Let it Walk's creative tab (see CreativeBanner). */
@Mixin(CreativeModeInventoryScreen.class)
public abstract class CreativeTabSectionMixin {

    @Inject(method = {"selectTab", "refreshCurrentTabContents"}, at = @At("TAIL"))
    private void letitwalkAutopilot$section(CallbackInfo ci) {
        CreativeBanner.pad((CreativeModeInventoryScreen) (Object) this);
    }
}
