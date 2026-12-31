package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.letitwalk.core.JointChain;
import dev.letitwalk.walker.LegRuntime;
import dev.letitwalkautopilot.foot.FootRig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Which footholds a leg reaches, with its palm kept flat. */
@Mixin(value = LegRuntime.class, remap = false)
public abstract class FootReachMixin {
    @WrapOperation(method = "reachableLocal([DLnet/minecraft/core/BlockPos;D)Z", at = @At(value = "INVOKE",
            target = "Ldev/letitwalk/core/JointChain;reachable([D[DD[I)Z"))
    private boolean letitwalkAutopilot$flatPalm(JointChain chain, double[] foot, double[] angles, double tolerance,
                                                int[] budget, Operation<Boolean> original) {
        LegRuntime leg = (LegRuntime) (Object) this;
        FootRig rig = FootRig.of(leg.built);
        return leg.arm || !rig.hasAnkle() ? original.call(chain, foot, angles, tolerance, budget)
                : rig.reachable(foot, angles, tolerance, budget);
    }
}
