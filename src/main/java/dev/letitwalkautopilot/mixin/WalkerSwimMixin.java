package dev.letitwalkautopilot.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Fixes Let it Walk's swim stroke running backwards. Each leg's foot moves by cos(phase) forward and +sin(phase) up,
 * so the foot sweeps forward at the bottom of the cycle and back at the top. Negating the sin term makes the power
 * stroke happen low and backwards, like a real paddle.
 */
@Mixin(targets = "dev.letitwalk.walker.WalkerSwim", remap = false)
public abstract class WalkerSwimMixin {
    @Redirect(method = "row", at = @At(value = "INVOKE", target = "Ljava/lang/Math;sin(D)D"))
    private static double letitwalkAutopilot$reverseStroke(double angle) {
        return -Math.sin(angle);
    }
}
