package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.letitwalkautopilot.client.UnlockedCam;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Sable turns the player's look into the structure's frame when they sit down on one, and back when they get up. While
 * the aiming camera is unlocked the look is already the world's, so it stays as it was (see {@link UnlockedCam}).
 */
@Mixin(value = LocalPlayer.class, priority = 2000)
public abstract class UnlockedRideMixin {

    @WrapMethod(method = "startRiding(Lnet/minecraft/world/entity/Entity;Z)Z")
    private boolean letitwalkAutopilot$keepLook(Entity vehicle, boolean force, Operation<Boolean> original) {
        LocalPlayer self = (LocalPlayer) (Object) this;
        float x = self.getXRot();
        float y = self.getYRot();
        boolean result = original.call(vehicle, force);
        letitwalkAutopilot$restore(self, x, y);
        return result;
    }

    @WrapMethod(method = "removeVehicle()V")
    private void letitwalkAutopilot$keepLookUp(Operation<Void> original) {
        LocalPlayer self = (LocalPlayer) (Object) this;
        float x = self.getXRot();
        float y = self.getYRot();
        original.call();
        letitwalkAutopilot$restore(self, x, y);
    }

    private static void letitwalkAutopilot$restore(LocalPlayer self, float x, float y) {
        if (UnlockedCam.active() && (self.getXRot() != x || self.getYRot() != y)) {
            self.setXRot(x);
            self.setYRot(y);
            self.xRotO = x;
            self.yRotO = y;
            self.setYHeadRot(y);
        }
    }
}
