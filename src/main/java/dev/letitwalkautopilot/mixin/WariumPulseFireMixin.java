package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.letitwalkautopilot.weapon.GunTrigger;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * WariumCE's cannons, rocket pods and spear missile hardpoints fire when a neighbour change finds them powered. The autopilot fires one by
 * holding it powered and sending it a neighbour change, so it needs no wiring. Inert without WariumCE.
 */
@Mixin(targets = {
        "com.wariumce.block.BattleCannonBreechBlock",
        "com.wariumce.block.ArtillerybreechBlock",
        "com.wariumce.block.RocketPodBlock",
        "com.wariumce.block.LargeRocketPodBlock",
        "com.wariumce.block.StrikeSpearMissileHardpointBlock",
        "com.wariumce.block.RadarSpearMissileHardpointBlock",
        "com.wariumce.block.SeekerSpearMissileHardpointBlock",
        "com.wariumce.block.FireSpearMissileHardpointBlock"
}, remap = false)
public abstract class WariumPulseFireMixin {

    @WrapOperation(method = "neighborChanged", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getBestNeighborSignal(Lnet/minecraft/core/BlockPos;)I"))
    private int letitwalkAutopilot$autopilotFires(Level level, BlockPos pos, Operation<Integer> original) {
        int signal = original.call(level, pos);
        return signal > 0 || !GunTrigger.powered(level, pos) ? signal : 15;
    }
}
