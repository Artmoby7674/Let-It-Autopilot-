package dev.letitwalkautopilot.mixin;

import dev.letitwalk.content.LegJointBlockEntity;
import dev.letitwalkautopilot.util.HingeAxis;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Before assembly, a hinge with a chosen bend axis is drawn with its pin along that axis. */
@Mixin(targets = "dev.letitwalk.client.LegJointRenderer", remap = false)
public abstract class LegJointRendererAxisMixin {
    @Redirect(method = "pose", at = @At(value = "INVOKE",
            target = "Ldev/letitwalk/content/LegJointBlockEntity;axis()Lorg/joml/Vector3f;"))
    private static Vector3f letitwalkAutopilot$chosenAxis(LegJointBlockEntity be) {
        Vector3f axis = be.axis();
        if (axis == null && be.getBlockState().hasProperty(HingeAxis.AXIS)) {
            Vec3 pin = be.getBlockState().getValue(HingeAxis.AXIS).pin();
            if (pin != null) {
                return new Vector3f((float) pin.x, (float) pin.y, (float) pin.z);
            }
        }
        return axis;
    }
}
