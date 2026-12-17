package dev.letitwalkautopilot.mixin;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.InputEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While piloting (from the Pilot Controls, the handheld remote or a Dashpanels panel), Let it Walk swallows every left
 * and right click, so buttons, levers and anything else cannot be used. It does this twice: each tick it throws away
 * the clicks of its redstone keys (right click, left click, Q, E), and it cancels any click that gets through.
 * This keeps both only while the mouse actually steers: holding a limb key (hotbar number) or the lean / turn key.
 * Clicks bound to Redstone Links still fire, since Let it Walk reads those straight from the mouse buttons.
 */
@Mixin(targets = "dev.letitwalk.client.PilotInput", remap = false)
public abstract class PilotInputMixin {

    @Shadow private static int limb;
    @Shadow @Final public static KeyMapping LEAN;

    @Unique
    private static boolean letitwalkAutopilot$steering() {
        return limb > 0 || (LEAN != null && LEAN.isDown());
    }

    /** Let clicks reach Minecraft: hand Let it Walk's click-swallowing loop a harmless copy of the mouse keys. */
    @Redirect(method = "onClientTickPre", at = @At(value = "INVOKE",
            target = "Ldev/letitwalk/client/PilotInput;redstoneKey(I)Lnet/minecraft/client/KeyMapping;"))
    private static KeyMapping letitwalkAutopilot$keepClicks(int index) {
        KeyMapping key = redstoneKey(index);
        Minecraft mc = Minecraft.getInstance();
        boolean mouse = key == mc.options.keyUse || key == mc.options.keyAttack;
        return mouse && !letitwalkAutopilot$steering() ? dev.letitwalkautopilot.client.UnusedKey.KEY : key;
    }

    @Shadow
    public static KeyMapping redstoneKey(int index) {
        throw new AssertionError();
    }

    @Inject(method = "onInteraction", at = @At("HEAD"), cancellable = true)
    private static void letitwalkAutopilot$onlyBlockWhileSteering(InputEvent.InteractionKeyMappingTriggered event,
                                                                  CallbackInfo ci) {
        if (!letitwalkAutopilot$steering()) {
            ci.cancel();   // skip Let it Walk's handler: the click goes through
        }
    }
}
