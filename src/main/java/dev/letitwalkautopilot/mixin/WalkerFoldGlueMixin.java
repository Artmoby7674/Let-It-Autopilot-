package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.letitwalkautopilot.util.GlueCarry;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * When a walker is taken apart, Let it Walk first moves each leg's blocks back into the body, then Create Simulated
 * disassembles the body (taking the body's glue back to the world). The legs' glue was left in the leg parts and
 * deleted with them; now it moves into the body with its blocks, so it comes back too.
 */
@Mixin(targets = "dev.letitwalk.walker.WalkerFold", remap = false)
public abstract class WalkerFoldGlueMixin {

    @WrapOperation(method = "fold", at = @At(value = "INVOKE",
            target = "Ldev/ryanhcode/sable/api/SubLevelAssemblyHelper;moveBlocks(Lnet/minecraft/server/level/ServerLevel;Ldev/ryanhcode/sable/api/SubLevelAssemblyHelper$AssemblyTransform;Ljava/lang/Iterable;)V"))
    private static void letitwalkAutopilot$carryLegGlue(ServerLevel level, SubLevelAssemblyHelper.AssemblyTransform transform,
                                                        Iterable<BlockPos> blocks, Operation<Void> original) {
        GlueCarry.moveBlocks(level, transform, blocks, () -> original.call(level, transform, blocks));
    }
}
