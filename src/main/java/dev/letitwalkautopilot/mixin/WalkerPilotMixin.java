package dev.letitwalkautopilot.mixin;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.network.WalkerControlPayload;
import dev.letitwalkautopilot.weapon.WalkerPilots;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Remembers who pilots each walker, so its gun swivels can aim where that player looks. */
@Mixin(value = WalkerControlPayload.class, remap = false)
public abstract class WalkerPilotMixin {
    @Inject(method = "drive", at = @At("TAIL"))
    private static void letitwalkAutopilot$heard(WalkerControlPayload msg, ServerPlayer player, WalkerCoreBlockEntity core,
                                                 CallbackInfo ci) {
        WalkerPilots.heard(core, player);
        dev.letitwalkautopilot.weapon.PilotBindings.heard(msg, player);
        dev.letitwalkautopilot.steam.SteamBoost.heard(core, player);
    }
}
