package dev.letitwalkautopilot.mixin;

import dev.letitwalkautopilot.util.LegGlue;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

/**
 * Honey-glued legs at assembly: see {@link LegGlue}. Nothing here names Let it Walk's private View type (a generated
 * helper that did could not reach it and crashed the game): only the fill's exclude set is swapped.
 */
@Mixin(targets = "dev.letitwalk.walker.BuiltLegAssembler", remap = false)
public abstract class LegGlueMixin {
    private static final String GATHER = "Ldev/letitwalk/walker/BuiltLegAssembler;gather("
            + "Ldev/letitwalk/walker/BuiltLegAssembler$View;Lnet/minecraft/core/BlockPos;Ljava/util/Set;I)Ljava/util/Set;";

    @Inject(method = "assemble", at = @At("HEAD"))
    private static void letitwalkAutopilot$assembleStart(ServerLevel level, BlockPos core, CallbackInfoReturnable<?> cir) {
        LegGlue.begin(level, core);
    }

    @Inject(method = "assemble", at = @At("RETURN"))
    private static void letitwalkAutopilot$assembleEnd(ServerLevel level, BlockPos core, CallbackInfoReturnable<?> cir) {
        LegGlue.end();
    }

    @Inject(method = "preview", at = @At("HEAD"))
    private static void letitwalkAutopilot$previewStart(ServerLevel level, BlockPos core, CallbackInfoReturnable<?> cir) {
        LegGlue.begin(level, core);
    }

    @Inject(method = "preview", at = @At("RETURN"))
    private static void letitwalkAutopilot$previewEnd(ServerLevel level, BlockPos core, CallbackInfoReturnable<?> cir) {
        LegGlue.end();
    }

    /** A re-scan of an assembled walker never uses the glue (and clears anything a failed assembly left behind). */
    @Inject(method = "rescan", at = @At("HEAD"))
    private static void letitwalkAutopilot$rescan(CallbackInfoReturnable<Boolean> cir) {
        LegGlue.end();
    }

    /** The body's fill from the core. */
    @ModifyArg(method = "analyse", at = @At(value = "INVOKE", target = GATHER), index = 2)
    private static Set<BlockPos> letitwalkAutopilot$hull(Set<BlockPos> exclude) {
        return LegGlue.hullExclude(exclude);
    }

    /** Each leg piece's fill from the block its joint faces. */
    @ModifyArg(method = "walkChain", at = @At(value = "INVOKE", target = GATHER), index = 2)
    private static Set<BlockPos> letitwalkAutopilot$segment(Set<BlockPos> used) {
        return LegGlue.segmentExclude(used);
    }
}
