package dev.letitwalkautopilot.mixin;

import dev.letitwalkautopilot.weapon.MissileWarnings;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lets Create: Radars' directional jammer throw off WariumCE's large radar missile (see MissileWarnings; the radar
 * spear is handled in WariumSpearGuidanceMixin). Inert without WariumCE.
 */
@Mixin(targets = "com.wariumce.procedures.LargeRadarMissileFlightProcedure", remap = false)
public abstract class WariumLargeRadarMissileMixin {
    @Inject(method = "execute", at = @At("HEAD"))
    private static void letitwalkAutopilot$jam(LevelAccessor world, double x, double y, double z, Entity missile,
                                               CallbackInfo ci) {
        if (missile != null && world instanceof ServerLevel level) {
            MissileWarnings.jamBegin(level, missile);
        }
    }

    @Inject(method = "execute", at = @At("TAIL"))
    private static void letitwalkAutopilot$unjam(LevelAccessor world, double x, double y, double z, Entity missile,
                                                 CallbackInfo ci) {
        MissileWarnings.jamEnd();
    }
}
