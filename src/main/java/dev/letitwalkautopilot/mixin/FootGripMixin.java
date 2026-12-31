package dev.letitwalkautopilot.mixin;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.walker.BuiltLeg;
import dev.letitwalk.walker.LegRuntime;
import dev.letitwalk.walker.WalkerCargo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A toe fixed to the world holds the leg by its palm: toes are not joints Let it Walk's solver knows. */
@Mixin(value = WalkerCargo.class, remap = false)
public abstract class FootGripMixin {
    @Inject(method = "updateGrips", at = @At("TAIL"))
    private static void letitwalkAutopilot$gripOnPalm(WalkerCoreBlockEntity be, CallbackInfo ci) {
        for (LegRuntime leg : be.legs) {
            BuiltLeg built = leg.built;
            int palm = built.joints.size() - 1;
            if (leg.grip != null && palm >= 0 && leg.grip.segment() > palm
                    && leg.grip.segment() < built.segmentOffsets.length) {
                leg.grip = new WalkerCargo.Grip(palm, leg.grip.plot().add(built.segmentOffsets[leg.grip.segment()])
                        .subtract(built.segmentOffsets[palm]), leg.grip.world());
            }
        }
    }
}
