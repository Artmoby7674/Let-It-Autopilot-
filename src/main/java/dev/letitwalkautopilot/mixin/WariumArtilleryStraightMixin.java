package dev.letitwalkautopilot.mixin;

import dev.letitwalkautopilot.weapon.WalkerGuns;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * WariumCE's artillery and battle cannons fire along an aim of their own, which can be well off the barrel (set by
 * Warium's aimers). On a structure, artillery fires straight along its barrel instead (see WalkerGuns.straightOnly).
 * Inert without WariumCE.
 */
@Mixin(targets = {
        "com.wariumce.procedures.ArtilleryFireScriptProcedure",
        "com.wariumce.procedures.BCFireScriptProcedure"
}, remap = false)
public abstract class WariumArtilleryStraightMixin {

    @Inject(method = "execute", at = @At("HEAD"))
    private static void letitwalkAutopilot$straight(LevelAccessor world, double x, double y, double z,
                                                    BlockState state, CallbackInfo ci) {
        if (world instanceof ServerLevel level) {
            BlockPos pos = BlockPos.containing(x, y, z);
            if (WalkerGuns.straightOnly(level, pos)) {
                WalkerGuns.straighten(level, pos);
            }
        }
    }
}
