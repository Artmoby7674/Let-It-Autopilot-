package dev.letitwalkautopilot.mixin;

import dev.letitwalkautopilot.weapon.TurretFold;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Let it Walk calls this whenever a Physics Assembler takes a structure apart, walker or not, before folding the
 * legs back. Turrets on gun swivels are folded back first, so they come back as blocks with everything else.
 */
@Mixin(targets = "dev.letitwalk.walker.WalkerFold", remap = false)
public abstract class WalkerFoldTurretMixin {

    @Inject(method = "beforeDisassembly", at = @At("HEAD"))
    private static void letitwalkAutopilot$foldTurrets(ServerSubLevel sub, CallbackInfo ci) {
        TurretFold.foldAll(sub);
    }
}
