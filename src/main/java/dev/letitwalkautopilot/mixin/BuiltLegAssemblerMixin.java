package dev.letitwalkautopilot.mixin;

import dev.letitwalk.walker.LegRuntime;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.letitwalkautopilot.foot.FootPlan;
import dev.letitwalkautopilot.util.HingePlan;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

import java.util.List;
import java.util.Set;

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

    /** Ends each leg at its palm, with toes past it (see FootPlan). */
    @Inject(method = "walkChain", at = @At("RETURN"), cancellable = true)
    private static void letitwalkAutopilot$palmAndToes(@Coerce Object view, BlockPos root, Set<BlockPos> used,
                                                       CallbackInfoReturnable<Object> cir) {
        cir.setReturnValue(FootPlan.split(view, cir.getReturnValue(), used));
    }

    @Inject(method = "buildLegs", at = @At("RETURN"))
    private static void letitwalkAutopilot$linkToes(ServerLevel level, @Coerce Object plan, ServerSubLevel hull,
                                                    Vec3 hullOff, List<List<ServerSubLevel>> segs,
                                                    List<List<Vec3>> offs, Vec3 coreCorner,
                                                    CallbackInfoReturnable<List<LegRuntime>> cir) {
        FootPlan.link(level, plan, segs, offs, cir.getReturnValue());
    }

    /** The configured value, or Let it Walk's own if the config is not loaded yet. */
    private static int letitwalkAutopilot$get(ModConfigSpec.IntValue value, int fallback) {
        return AutopilotConfig.SPEC.isLoaded() ? value.get() : fallback;
    }
}
