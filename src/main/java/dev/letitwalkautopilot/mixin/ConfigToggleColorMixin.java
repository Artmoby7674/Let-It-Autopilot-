package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.ChatFormatting;
import net.minecraft.client.OptionInstance;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * In this mod's General settings (NeoForge's config screen), on/off settings read "Enabled" in green and "Disabled"
 * in red instead of ON / OFF. Other mods' config screens are left alone.
 */
@Mixin(value = ConfigurationScreen.ConfigurationSectionScreen.class, remap = false)
public abstract class ConfigToggleColorMixin {
    @Shadow
    protected abstract String getTranslationKey(String key);

    @ModifyArg(method = "createBooleanValue", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/OptionInstance;<init>(Ljava/lang/String;Lnet/minecraft/client/OptionInstance$TooltipSupplier;Lnet/minecraft/client/OptionInstance$CaptionBasedToString;Lnet/minecraft/client/OptionInstance$ValueSet;Ljava/lang/Object;Ljava/util/function/Consumer;)V"),
            index = 2)
    private OptionInstance.CaptionBasedToString<Boolean> letitwalkAutopilot$colored(
            OptionInstance.CaptionBasedToString<Boolean> original, @Local(argsOnly = true) String key) {
        String translation = getTranslationKey(key);
        if (translation == null || !translation.startsWith("letitwalk_autopilot.")) {
            return original;
        }
        return (caption, value) -> Boolean.TRUE.equals(value)
                ? Component.translatable("letitwalk_autopilot.config.on").withStyle(ChatFormatting.GREEN)
                : Component.translatable("letitwalk_autopilot.config.off").withStyle(ChatFormatting.RED);
    }
}
