package dev.letitwalkautopilot.mixin;

import net.minecraft.client.KeyMapping;
import dev.letitwalk.content.PilotControlsBlockEntity;
import dev.letitwalk.content.RemoteControllerItem;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.ItemStackHandler;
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
 * A click with a frequency bound to it on the controller stays Let it Walk's (it only sends the signal and does not
 * break or use blocks), like before.
 */
@Mixin(targets = "dev.letitwalk.client.PilotInput", remap = false)
public abstract class PilotInputMixin {

    @Shadow private static int limb;
    @Shadow private static BlockPos active;
    @Shadow private static byte source;
    @Shadow @Final public static KeyMapping LEAN;

    @Unique
    private static boolean letitwalkAutopilot$steering() {
        return limb > 0 || (LEAN != null && LEAN.isDown());
    }

    /**
     * Whether the controller being piloted has a frequency on this redstone key (0 right click, 1 left click). Pilot
     * Controls and handheld remotes are checked; a Dashpanels panel is not (its clicks always reach Minecraft).
     */
    @Unique
    private static boolean letitwalkAutopilot$bound(int index) {
        Minecraft mc = Minecraft.getInstance();
        if (active == null || mc.player == null || mc.level == null || index < 0) {
            return false;
        }
        // A selected weapon owns left click: it fires the weapon and nothing else.
        if (index == 1 && dev.letitwalkautopilot.client.WeaponSelect.armed()) {
            return true;
        }
        // The server's word first (it reads the controller itself); the client's copy can be out of date.
        if (source != 3 && dev.letitwalkautopilot.network.PilotBindingsClient.bound(index)) {
            return true;
        }
        ItemStackHandler frequencies = null;
        if (source == 0 && mc.level.getBlockEntity(active) instanceof PilotControlsBlockEntity controls) {
            frequencies = controls.frequencies;
        } else if (source == 1 || source == 2) {
            ItemStack remote = source == 1 ? mc.player.getMainHandItem() : mc.player.getOffhandItem();
            frequencies = RemoteControllerItem.frequencies(remote);
        }
        if (frequencies == null || 2 * index + 1 >= frequencies.getSlots()) {
            return false;
        }
        return !frequencies.getStackInSlot(2 * index).isEmpty() || !frequencies.getStackInSlot(2 * index + 1).isEmpty();
    }

    /** Let clicks reach Minecraft: hand Let it Walk's click-swallowing loop a harmless copy of the mouse keys. */
    @Redirect(method = "onClientTickPre", at = @At(value = "INVOKE",
            target = "Ldev/letitwalk/client/PilotInput;redstoneKey(I)Lnet/minecraft/client/KeyMapping;"))
    private static KeyMapping letitwalkAutopilot$keepClicks(int index) {
        KeyMapping key = redstoneKey(index);
        Minecraft mc = Minecraft.getInstance();
        boolean mouse = key == mc.options.keyUse || key == mc.options.keyAttack;
        return mouse && !letitwalkAutopilot$steering() && !letitwalkAutopilot$bound(index) ? dev.letitwalkautopilot.client.UnusedKey.KEY : key;
    }

    @Shadow
    public static KeyMapping redstoneKey(int index) {
        throw new AssertionError();
    }

    @Inject(method = "onInteraction", at = @At("HEAD"), cancellable = true)
    private static void letitwalkAutopilot$onlyBlockWhileSteering(InputEvent.InteractionKeyMappingTriggered event,
                                                                  CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        int index = event.getKeyMapping() == mc.options.keyUse ? 0 : event.getKeyMapping() == mc.options.keyAttack ? 1 : -1;
        if (!letitwalkAutopilot$steering() && !letitwalkAutopilot$bound(index)) {
            ci.cancel();   // skip Let it Walk's handler: the click goes through
        }
    }
}
