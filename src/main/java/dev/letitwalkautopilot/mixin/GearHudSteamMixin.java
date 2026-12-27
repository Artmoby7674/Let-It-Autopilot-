package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.letitwalk.client.GearHud;
import dev.letitwalkautopilot.client.SteamBar;
import dev.letitwalkautopilot.steam.SteamBoost;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Arrays;

/** Hot air over the gear bar as the boiler builds pressure, and a white 6 in gear 6. */
@Mixin(value = GearHud.class, remap = false)
public abstract class GearHudSteamMixin {
    @Shadow @Final @Mutable private static int[] GEAR_END;

    /** Gear 6 fills the bar like gear 5. */
    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void letitwalkAutopilot$sixthGear(CallbackInfo ci) {
        if (GEAR_END.length == SteamBoost.GEAR) {
            GEAR_END = Arrays.copyOf(GEAR_END, SteamBoost.GEAR + 1);
            GEAR_END[SteamBoost.GEAR] = GEAR_END[SteamBoost.GEAR - 1];
        }
    }

    /** The third bar drawn is the gear bar (the others are the jump and the jet burst). */
    @WrapOperation(method = "render", at = @At(value = "INVOKE", ordinal = 2,
            target = "Ldev/letitwalk/client/GearHud;bar(Lnet/minecraft/client/gui/GuiGraphics;ILnet/minecraft/resources/ResourceLocation;ILjava/lang/String;I)V"))
    private static void letitwalkAutopilot$steam(GuiGraphics graphics, int open, ResourceLocation fill, int filled,
                                                 String label, int colour, Operation<Void> original) {
        boolean boosted = label.equals(String.valueOf(SteamBoost.GEAR + 1));
        original.call(graphics, open, fill, filled, label, boosted ? 0xFFFFFF : colour);
        SteamBar.draw(graphics, filled, boosted);
    }
}
