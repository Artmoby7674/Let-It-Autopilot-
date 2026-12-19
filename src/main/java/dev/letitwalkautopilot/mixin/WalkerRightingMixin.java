package dev.letitwalkautopilot.mixin;

import dev.letitwalkautopilot.config.AutopilotConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Gentler self-righting: Let it Walk turns a standing walker's body back to level with a fixed strength of 4.0
 * (the third 4.0 in substep, after the two in the height controller). This uses [walker] rightingStrength instead.
 */
@Mixin(targets = "dev.letitwalk.walker.WalkerPhysics", remap = false)
public abstract class WalkerRightingMixin {
    @ModifyConstant(method = "substep", constant = @Constant(doubleValue = 4.0, ordinal = 2))
    private static double letitwalkAutopilot$righting(double original) {
        return AutopilotConfig.SPEC.isLoaded() ? AutopilotConfig.RIGHTING_STRENGTH.get() : original;
    }
}
