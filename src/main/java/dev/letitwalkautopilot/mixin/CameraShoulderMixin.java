package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.letitwalkautopilot.client.ShoulderCam;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Places the third-person camera for the shoulder views and for piloting (see ShoulderCam). */
@Mixin(Camera.class)
public abstract class CameraShoulderMixin {
    @Shadow private Vec3 position;
    @Shadow private BlockGetter level;
    @Shadow private Entity entity;
    @Shadow @Final private Vector3f forwards;
    @Shadow @Final private Vector3f up;
    @Shadow @Final private Vector3f left;

    @Shadow
    protected abstract void setPosition(Vec3 pos);

    @WrapOperation(method = "setup", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;getMaxZoom(F)F"))
    private float letitwalkAutopilot$distance(Camera camera, float distance, Operation<Float> original) {
        if (level instanceof Level world) {
            Vec3 placed = ShoulderCam.place(world, entity, position, forwards, up, left, distance);
            if (placed != null) {
                setPosition(placed);
                return 0f;   // vanilla's move then leaves it where it is
            }
        }
        return original.call(camera, distance);
    }
}
