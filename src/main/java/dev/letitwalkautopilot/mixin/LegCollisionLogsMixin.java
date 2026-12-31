package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.letitwalk.walker.LegCollision;
import dev.letitwalkautopilot.foot.WalkerTerrain;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Logs the walker breaks are no obstacle when Let it Walk checks whether a step's leg pose hits blocks. */
@Mixin(value = LegCollision.class, remap = false)
public abstract class LegCollisionLogsMixin {
    @ModifyExpressionValue(method = "solidAt", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private static BlockState letitwalkAutopilot$logs(BlockState state) {
        return WalkerTerrain.noObstacle(state) ? Blocks.AIR.defaultBlockState() : state;
    }
}
