package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.letitwalkautopilot.network.SteamClient;
import dev.letitwalkautopilot.steam.SteamBoost;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.neoforged.neoforge.client.event.InputEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The pilot's side of gear 6: the wheel reaches it with steam, and says what is missing without. */
@Mixin(targets = "dev.letitwalk.client.PilotInput", remap = false)
public abstract class PilotGearMixin {
    @Shadow private static int gear;

    @ModifyReturnValue(method = "topGear", at = @At("RETURN"))
    private static int letitwalkAutopilot$steamGear(int top) {
        return SteamClient.topGear(top);
    }

    /** With the boost off, gear 5 is the end of the wheel, as in Let it Walk: no message. */
    @Inject(method = "onScroll", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/client/event/InputEvent$MouseScrollingEvent;setCanceled(Z)V",
            shift = At.Shift.AFTER), cancellable = true)
    private static void letitwalkAutopilot$lastGear(InputEvent.MouseScrollingEvent event, CallbackInfo ci) {
        if (gear == SteamBoost.GEAR - 1 && event.getScrollDeltaY() > 0 && !SteamClient.enabled()) {
            ci.cancel();
        }
    }

    @WrapOperation(method = "onScroll", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/chat/Component;translatable(Ljava/lang/String;[Ljava/lang/Object;)Lnet/minecraft/network/chat/MutableComponent;"))
    private static MutableComponent letitwalkAutopilot$whyShut(String key, Object[] args, Operation<MutableComponent> original) {
        return args.length > 0 && args[0] instanceof Integer wanted && wanted == SteamBoost.GEAR + 1
                ? SteamClient.whyShut().copy() : original.call(key, args);
    }
}
