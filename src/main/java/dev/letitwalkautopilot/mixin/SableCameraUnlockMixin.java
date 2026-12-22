package dev.letitwalkautopilot.mixin;

import dev.letitwalkautopilot.client.UnlockedCam;
import dev.ryanhcode.sable.mixinhelpers.camera.camera_rotation.EntitySubLevelRotationHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * While aiming in the addon's third-person views, the camera keeps the world's up and north, as in Sable's Unlocked
 * Contraption Camera, instead of tilting and turning with the structure (see {@link UnlockedCam}).
 */
@Mixin(value = EntitySubLevelRotationHelper.class, remap = false)
public abstract class SableCameraUnlockMixin {
    @Inject(method = "shouldCameraRotate", at = @At("HEAD"), cancellable = true, remap = false)
    private static void letitwalkAutopilot$unlocked(CallbackInfoReturnable<Boolean> cir) {
        if (UnlockedCam.active()) {
            cir.setReturnValue(false);
        }
    }
}
