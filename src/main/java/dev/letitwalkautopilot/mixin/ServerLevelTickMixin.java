package dev.letitwalkautopilot.mixin;

import dev.letitwalkautopilot.weapon.WariumTicks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Notes when a WariumCE block's scheduled tick runs, so ones that stopped ticking can be restarted. */
@Mixin(ServerLevel.class)
public abstract class ServerLevelTickMixin {

    @Inject(method = "tickBlock", at = @At("HEAD"), require = 1)
    private void letitwalkAutopilot$noteTick(BlockPos pos, Block block, CallbackInfo ci) {
        WariumTicks.ticked((ServerLevel) (Object) this, pos, block);
    }
}
