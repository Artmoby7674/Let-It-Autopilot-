package dev.letitwalkautopilot.mixin;

import dev.letitwalkautopilot.util.GlueCarry;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Let it Walk assembles a walker's body and legs with Sable's assembleBlocks, which leaves super glue and honey glue
 * behind in the world. Route those calls through {@link GlueCarry} so the glue moves onto the walker with the blocks.
 */
@Mixin(targets = "dev.letitwalk.walker.BuiltLegAssembler", remap = false)
public abstract class WalkerGlueMixin {

    @Redirect(method = {"assemble", "rescan"}, at = @At(value = "INVOKE",
            target = "Ldev/ryanhcode/sable/api/SubLevelAssemblyHelper;assembleBlocks(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Ljava/lang/Iterable;Ldev/ryanhcode/sable/companion/math/BoundingBox3ic;)Ldev/ryanhcode/sable/sublevel/ServerSubLevel;"))
    private static ServerSubLevel letitwalkAutopilot$carryGlue(ServerLevel level, BlockPos anchor,
                                                               Iterable<BlockPos> blocks, BoundingBox3ic bounds) {
        return GlueCarry.assemble(level, anchor, blocks, bounds);
    }
}
