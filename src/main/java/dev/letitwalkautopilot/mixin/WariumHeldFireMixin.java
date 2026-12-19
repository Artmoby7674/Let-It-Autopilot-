package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.letitwalkautopilot.weapon.GunTrigger;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * WariumCE's rapid-fire guns (machine guns, minigun, autocannons) shoot every tick they are powered. A gun the
 * walker's autopilot is firing counts as powered, so it needs no wiring. Inert without WariumCE.
 */
@Mixin(targets = {
        "com.wariumce.procedures.MGFireScriptProcedure",
        "com.wariumce.procedures.LMGFireScriptBlockProcedure",
        "com.wariumce.procedures.HMGFireScriptProcedure",
        "com.wariumce.procedures.MinigunFireScriptProcedure",
        "com.wariumce.procedures.ACFireScriptProcedure",
        "com.wariumce.procedures.LACFireScriptProcedure",
        "com.wariumce.procedures.RACFireScriptProcedure"
}, remap = false)
public abstract class WariumHeldFireMixin {

    @WrapOperation(method = "execute", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;hasNeighborSignal(Lnet/minecraft/core/BlockPos;)Z"))
    private static boolean letitwalkAutopilot$autopilotFires(Level level, BlockPos pos, Operation<Boolean> original) {
        return original.call(level, pos) || GunTrigger.powered(level, pos);
    }
}
