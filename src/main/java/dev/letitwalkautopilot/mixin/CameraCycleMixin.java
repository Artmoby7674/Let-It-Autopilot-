package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.letitwalkautopilot.client.ShoulderCam;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** F5 also goes through the top-left and top-right views, after the one behind (see ShoulderCam). */
@Mixin(Minecraft.class)
public abstract class CameraCycleMixin {

    @WrapOperation(method = "handleKeybinds", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/CameraType;cycle()Lnet/minecraft/client/CameraType;"))
    private CameraType letitwalkAutopilot$shoulderViews(CameraType current, Operation<CameraType> original) {
        return ShoulderCam.cycle(current, original.call(current));
    }
}
