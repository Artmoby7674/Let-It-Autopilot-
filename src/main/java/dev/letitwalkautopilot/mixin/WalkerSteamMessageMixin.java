package dev.letitwalkautopilot.mixin;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalkautopilot.steam.SteamBoost;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Says steam is why the jets have no lava, instead of asking for lava. */
@Mixin(targets = {"dev.letitwalk.walker.WalkerFlight", "dev.letitwalk.walker.WalkerDash"}, remap = false)
public abstract class WalkerSteamMessageMixin {
    @ModifyVariable(method = "tell", at = @At("HEAD"), argsOnly = true)
    private static String letitwalkAutopilot$steam(String key, WalkerCoreBlockEntity be, ServerSubLevel hull, String same) {
        boolean lava = key.equals("let_it_walk.flight.no_fuel") || key.equals("let_it_walk.flight.out_of_fuel")
                || key.equals("let_it_walk.dash.no_lava");
        return lava && SteamBoost.steam(be) ? "letitwalk_autopilot.steam.no_lava" : key;
    }
}
