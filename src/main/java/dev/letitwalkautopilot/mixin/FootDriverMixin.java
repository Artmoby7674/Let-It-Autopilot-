package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.core.JointChain;
import dev.letitwalk.walker.BuiltLeg;
import dev.letitwalk.walker.BuiltLegDriver;
import dev.letitwalk.walker.LegRuntime;
import dev.letitwalk.walker.WalkerCargo;
import dev.letitwalk.walker.WalkerFrame;
import dev.letitwalkautopilot.foot.FootRig;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.server.level.ServerLevel;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.UUID;

/** Flat palms and bending toes on Let it Walk's legs (see FootRig). */
@Mixin(value = BuiltLegDriver.class, remap = false)
public abstract class FootDriverMixin {
    @WrapOperation(method = "solve", at = @At(value = "INVOKE",
            target = "Ldev/letitwalk/core/JointChain;solveRobust([D[DID)D"))
    private static double letitwalkAutopilot$ankle(JointChain chain, double[] foot, double[] angles, int iterations,
                                                   double tolerance, Operation<Double> original,
                                                   @Local LegRuntime leg) {
        FootRig rig = FootRig.of(leg.built);
        return leg.arm || !rig.hasAnkle() ? original.call(chain, foot, angles, iterations, tolerance)
                : rig.solve(foot, angles, iterations, tolerance);
    }

    /** The turn of each leg part, added up along the leg; for a palm the last one is replaced. */
    @WrapOperation(method = "substep", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lorg/joml/Quaterniond;mul(Lorg/joml/Quaterniondc;)Lorg/joml/Quaterniond;"))
    private static Quaterniond letitwalkAutopilot$palm(Quaterniond q, Quaterniondc joint,
                                                       Operation<Quaterniond> original, @Local LegRuntime leg,
                                                       @Local(name = "k") int k) {
        Quaterniond result = original.call(q, joint);
        Quaterniondc palm = FootRig.of(leg.built).palmTurn(k);
        return palm == null ? result : q.set(palm);
    }

    @Inject(method = "substep", at = @At("RETURN"))
    private static void letitwalkAutopilot$toes(WalkerCoreBlockEntity be, ServerSubLevel body, double dt,
                                                CallbackInfoReturnable<Map<UUID, WalkerCargo.Pose>> cir) {
        FootRig.placeToes(be, body, dt, cir.getReturnValue());
    }

    /** Let it Walk takes the leg's last part for the one with the foot; with toes that is the palm. */
    @Inject(method = "updateActualFeet", at = @At("TAIL"))
    private static void letitwalkAutopilot$footOnPalm(WalkerCoreBlockEntity be, ServerLevel level, CallbackInfo ci) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        for (LegRuntime leg : be.legs) {
            int joints = leg.built.joints.size();
            if (container != null && joints > 0 && leg.built.segments.size() > joints) {
                leg.actualFoot = container.getSubLevel(leg.built.segments.get(joints - 1)) instanceof ServerSubLevel s
                        && !s.isRemoved() ? WalkerFrame.intoFrame(be.toSurface, be.frameScale,
                        s.logicalPose().transformPosition(leg.built.footPlot)) : null;
            }
        }
    }

    @Inject(method = "ensureContactFilters", at = @At("RETURN"))
    private static void letitwalkAutopilot$toeFilters(WalkerCoreBlockEntity be, ServerLevel level,
                                                      CallbackInfoReturnable<Boolean> cir) {
        FootRig.addFilters(be, level);
    }

    @Inject(method = "releaseFilters", at = @At("TAIL"))
    private static void letitwalkAutopilot$releaseToes(BuiltLeg built, CallbackInfo ci) {
        FootRig.release(built);
    }
}
