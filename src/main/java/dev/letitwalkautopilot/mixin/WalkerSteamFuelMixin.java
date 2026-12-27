package dev.letitwalkautopilot.mixin;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalkautopilot.steam.SteamBoost;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A core on steam has no lava for its jets; what is left in it waits until the boiler is gone. */
@Mixin(targets = "dev.letitwalk.walker.WalkerFuel", remap = false)
public abstract class WalkerSteamFuelMixin {
    @Inject(method = "lava", at = @At("HEAD"), cancellable = true)
    private static void letitwalkAutopilot$none(WalkerCoreBlockEntity be, CallbackInfoReturnable<Integer> cir) {
        if (SteamBoost.steam(be)) {
            cir.setReturnValue(0);
        }
    }

    @Inject(method = "burn", at = @At("HEAD"), cancellable = true)
    private static void letitwalkAutopilot$burnNone(WalkerCoreBlockEntity be, double amount,
                                                    CallbackInfoReturnable<Boolean> cir) {
        if (SteamBoost.steam(be)) {
            cir.setReturnValue(false);
        }
    }
}
