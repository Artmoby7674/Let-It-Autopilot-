package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.walker.WalkerBrain;
import dev.letitwalkautopilot.steam.SteamBoost;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Arrays;

/** Adds gear 6. The shaft alone still gives gear 5 at most; steam opens the last one. See {@link SteamBoost}. */
@Mixin(value = WalkerBrain.class, remap = false)
public abstract class WalkerGearMixin {
    @Shadow @Final @Mutable public static double[] GEAR_SPEED;
    @Shadow @Final @Mutable public static int[] GEAR_RPM;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void letitwalkAutopilot$sixthGear(CallbackInfo ci) {
        if (GEAR_SPEED.length == SteamBoost.GEAR && GEAR_RPM.length == SteamBoost.GEAR) {
            GEAR_SPEED = Arrays.copyOf(GEAR_SPEED, SteamBoost.GEAR + 1);
            GEAR_SPEED[SteamBoost.GEAR] = 7.5;
            GEAR_RPM = Arrays.copyOf(GEAR_RPM, SteamBoost.GEAR + 1);
            GEAR_RPM[SteamBoost.GEAR] = GEAR_RPM[SteamBoost.GEAR - 1];
        }
    }

    @ModifyReturnValue(method = "maxGear", at = @At("RETURN"))
    private static int letitwalkAutopilot$shaftGears(int gear) {
        return Math.min(gear, SteamBoost.GEAR - 1);
    }

    @WrapOperation(method = "plan", at = @At(value = "INVOKE", target = "Ldev/letitwalk/walker/WalkerBrain;maxGear(F)I"))
    private static int letitwalkAutopilot$steamGear(float rpm, Operation<Integer> original, WalkerCoreBlockEntity be,
                                                    ServerSubLevel sub, Pose3dc pose) {
        return SteamBoost.topGear(be, original.call(rpm));
    }

    /** Gear 6 costs the shaft what gear 5 does: steam pays for the rest. */
    @ModifyArg(method = "plan", index = 3, at = @At(value = "INVOKE",
            target = "Ldev/letitwalk/walker/WalkerEnergy;load(Ldev/letitwalk/content/WalkerCoreBlockEntity;Ljava/util/List;II)D"))
    private static int letitwalkAutopilot$shaftStress(int topGear) {
        return Math.min(topGear, SteamBoost.GEAR - 1);
    }
}
