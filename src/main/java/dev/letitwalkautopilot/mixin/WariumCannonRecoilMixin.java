package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.letitwalkautopilot.config.AutopilotConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * WariumCE pushes a Sable structure back when one of its guns fires. This sets how hard the battle cannon and the
 * artillery kick, keeping Warium's direction, speed scaling and gamerule. Inert without WariumCE.
 */
@Mixin(targets = "com.wariumce.util.BlockWeaponRecoil", remap = false)
public abstract class WariumCannonRecoilMixin {

    @WrapOperation(method = "spawn", at = @At(value = "INVOKE",
            target = "Lcom/wariumce/integration/sable/SableRecoil;apply(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/Vec3;)V"))
    private static void letitwalkAutopilot$cannonRecoil(ServerLevel level, BlockPos gun, Vec3 impulse,
                                                        Operation<Void> original) {
        original.call(level, gun, impulse.scale(letitwalkAutopilot$scale(level, gun)));
    }

    private static double letitwalkAutopilot$scale(ServerLevel level, BlockPos gun) {
        double wanted = AutopilotConfig.SPEC.isLoaded() ? AutopilotConfig.CANNON_RECOIL.get() : 0;
        if (wanted <= 0) {
            return 1;
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(gun).getBlock());
        if (!"wariumce".equals(id.getNamespace())) {
            return 1;
        }
        return switch (id.getPath()) {
            case "battle_cannon_breech" -> wanted / 200.0;   // Warium's own battle cannon kick
            case "artillerybreech" -> wanted / 320.0;        // Warium's own artillery kick
            default -> 1;
        };
    }
}
