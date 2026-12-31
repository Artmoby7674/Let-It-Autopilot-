package dev.letitwalkautopilot.mixin;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.walker.WalkerFrame;
import dev.letitwalkautopilot.foot.FootRig;
import dev.letitwalkautopilot.util.WalkerTweaks;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Before Let it Walk turns the leg joints each tick: track the body's motion (for hanging legs that swing), and leave
 * the joints where they are once a parked walker has settled, so its legs hold still.
 */
@Mixin(targets = "dev.letitwalk.walker.BuiltLegDriver", remap = false)
public abstract class WalkerLegDriverMixin {
    @Inject(method = "solve", at = @At("HEAD"), cancellable = true)
    private static void letitwalkAutopilot$beforeSolve(WalkerCoreBlockEntity be, ServerSubLevel body, long time,
                                                       CallbackInfo ci) {
        WalkerTweaks.beforeSolve(be, WalkerFrame.pose(body.logicalPose(), be.toSurface,
                WalkerFrame.scaleOf(body.logicalPose())), time);
        if (WalkerTweaks.legsFrozen(be)) {
            FootRig.hold(be);
            ci.cancel();
        } else {
            FootRig.beforeSolve(be, body, time);
        }
    }
}
