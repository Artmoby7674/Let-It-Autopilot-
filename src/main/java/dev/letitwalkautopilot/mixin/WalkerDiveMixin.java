package dev.letitwalkautopilot.mixin;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.walker.LegRuntime;
import dev.letitwalkautopilot.util.WalkerTweaks;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Diving: while the pilot holds the lower-body key, a swimming walker stops swimming, sinks and walks on the bottom.
 * Coming back up to the surface (by jumping) lets Let it Walk's swimming take over again. See {@link WalkerTweaks}.
 */
@Mixin(targets = "dev.letitwalk.walker.WalkerSwim", remap = false)
public abstract class WalkerDiveMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private static void letitwalkAutopilot$dive(WalkerCoreBlockEntity be, ServerSubLevel sub, List<LegRuntime> legs,
                                                Pose3dc pose, Vec3 com, Vec3 commandVel, Vector3d velocity, long time,
                                                CallbackInfoReturnable<Boolean> cir) {
        if (WalkerTweaks.diveInstead(be, legs, com)) {
            cir.setReturnValue(false);
        }
    }
}
