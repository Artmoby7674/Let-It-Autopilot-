package dev.letitwalkautopilot.mixin;

import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.letitwalkautopilot.util.HingePlan;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Replaces Let it Walk's hard-coded walker size limits, which are not in its config, with this mod's config
 * ([walker] maxBodyBlocks and maxLegSegmentBlocks). Past a limit assembly fails with "too many blocks".
 */
@Mixin(targets = "dev.letitwalk.walker.BuiltLegAssembler", remap = false)
public abstract class BuiltLegAssemblerMixin {

    /** The flood fill of the body, started from the core. */
    @ModifyConstant(method = "analyse", constant = @Constant(intValue = 4096))
    private static int letitwalkAutopilot$bodyLimit(int limit) {
        return letitwalkAutopilot$get(AutopilotConfig.MAX_BODY_BLOCKS, limit);
    }

    /** The flood fill of each leg segment while walking down a leg's joints. */
    @ModifyConstant(method = "walkChain", constant = @Constant(intValue = 512))
    private static int letitwalkAutopilot$segmentLimit(int limit) {
        return letitwalkAutopilot$get(AutopilotConfig.MAX_LEG_SEGMENT_BLOCKS, limit);
    }

    /** The same segment limit, used when an assembled walker is re-scanned. */
    @ModifyConstant(method = "gatherAll", constant = @Constant(intValue = 512))
    private static int letitwalkAutopilot$rescanLimit(int limit) {
        return letitwalkAutopilot$get(AutopilotConfig.MAX_LEG_SEGMENT_BLOCKS, limit);
    }

    /** Floor and ceiling hinges bend around the axis they were placed with (see HingePlan). */
    @Inject(method = "analyse", at = @At("RETURN"))
    private static void letitwalkAutopilot$hingeAxes(@Coerce Object view, BlockPos corePos, Direction facing,
                                                    CallbackInfoReturnable<Object> cir) {
        HingePlan.apply(view, facing, cir.getReturnValue());
    }

    /** The configured value, or Let it Walk's own if the config is not loaded yet. */
    private static int letitwalkAutopilot$get(ModConfigSpec.IntValue value, int fallback) {
        return AutopilotConfig.SPEC.isLoaded() ? value.get() : fallback;
    }
}
