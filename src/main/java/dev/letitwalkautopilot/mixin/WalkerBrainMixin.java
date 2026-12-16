package dev.letitwalkautopilot.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Lets walker feet step up a higher ledge (0.9 x stand height instead of 0.6), so a walker coming out of water can get
 * a foot onto the shore. This is a guess at the main cause of the climb-out trouble and needs an in-game test.
 */
@Mixin(targets = "dev.letitwalk.walker.WalkerBrain", remap = false)
public abstract class WalkerBrainMixin {
    @ModifyConstant(method = "climbHeight", constant = @Constant(doubleValue = 0.6))
    private static double letitwalkAutopilot$higherStep(double original) {
        return 0.9;
    }
}
