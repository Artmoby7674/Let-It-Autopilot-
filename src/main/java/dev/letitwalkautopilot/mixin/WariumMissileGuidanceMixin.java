package dev.letitwalkautopilot.mixin;

import dev.letitwalkautopilot.weapon.MissileGuidance;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * WariumCE's IR missile and seeker spear look for something warm near them each tick and turn to it. After that,
 * one launched from a walker or a vehicle with gun swivels is turned toward its vehicle's target lock instead
 * (see MissileGuidance). Inert without WariumCE.
 */
@Mixin(targets = {
        "com.wariumce.procedures.IRMissileFlightTickProcedure",
        "com.wariumce.procedures.SeekerSpearFlightProcedure"
}, remap = false)
public abstract class WariumMissileGuidanceMixin {
    @Inject(method = "execute", at = @At("TAIL"))
    private static void letitwalkAutopilot$steer(LevelAccessor world, double x, double y, double z, Entity missile,
                                                 CallbackInfo ci) {
        if (missile != null && !missile.isRemoved() && world instanceof ServerLevel level) {
            MissileGuidance.steer(level, missile);
        }
    }
}
