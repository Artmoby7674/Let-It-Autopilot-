package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.simibubi.create.content.fluids.tank.FluidTankBlockEntity;
import com.simibubi.create.foundation.utility.CreateLang;
import dev.letitwalkautopilot.steam.BoilerShare;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Goggles on a boiler show the levels a walker core takes from it. */
@Mixin(value = FluidTankBlockEntity.class, remap = false)
public abstract class TankShareTooltipMixin {
    @ModifyReturnValue(method = "addToGoggleTooltip", at = @At("RETURN"))
    private boolean letitwalkAutopilot$share(boolean shown, List<Component> tooltip, boolean sneaking) {
        FluidTankBlockEntity tank = ((FluidTankBlockEntity) (Object) this).getControllerBE();
        if (tank != null && (Object) tank.boiler instanceof BoilerShare share && share.letitwalkAutopilot$share() > 0) {
            CreateLang.builder().add(Component.translatable("letitwalk_autopilot.steam.share",
                    share.letitwalkAutopilot$share())).style(ChatFormatting.GOLD).forGoggles(tooltip, 1);
            return true;
        }
        return shown;
    }
}
