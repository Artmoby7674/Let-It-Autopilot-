package dev.letitwalkautopilot.mixin;

import dev.letitwalk.walker.LegRuntime;
import dev.letitwalkautopilot.util.WalkerTweaks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.UnaryOperator;

/** Adds the pendulum swing to where a free-hanging leg's foot is aimed. */
@Mixin(targets = "dev.letitwalk.walker.LegRuntime", remap = false)
public abstract class LegSwingMixin {
    @Inject(method = "airFootLocal", at = @At("RETURN"), cancellable = true)
    private void letitwalkAutopilot$swing(BlockPos core, double time, UnaryOperator<Vec3> toPlot,
                                          CallbackInfoReturnable<Vec3> cir) {
        Vec3 swing = WalkerTweaks.swingOffset((LegRuntime) (Object) this, core);
        if (swing != Vec3.ZERO) {
            cir.setReturnValue(cir.getReturnValue().add(swing));
        }
    }
}
