package dev.letitwalkautopilot.mixin;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.walker.LegRuntime;
import dev.letitwalk.walker.TerrainProbe;
import dev.letitwalk.walker.WalkerBrain;
import dev.letitwalkautopilot.foot.WalkerTerrain;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Footprints where feet come down, and logs that do not stop the legs of a walker heavy enough to break them. */
@Mixin(value = WalkerBrain.class, remap = false)
public abstract class FootfallMixin {
    @Inject(method = "footfall", at = @At("TAIL"))
    private static void letitwalkAutopilot$print(Level level, TerrainProbe.Ground ground, float weight, LegRuntime leg,
                                                 CallbackInfo ci) {
        WalkerTerrain.footfall(leg);
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private static void letitwalkAutopilot$planning(WalkerCoreBlockEntity be, ServerSubLevel sub, CallbackInfo ci) {
        WalkerTerrain.planning(be);
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private static void letitwalkAutopilot$planned(WalkerCoreBlockEntity be, ServerSubLevel sub, CallbackInfo ci) {
        WalkerTerrain.planning(null);
    }
}
