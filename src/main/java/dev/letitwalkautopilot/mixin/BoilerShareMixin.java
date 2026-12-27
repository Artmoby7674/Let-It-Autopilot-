package dev.letitwalkautopilot.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.simibubi.create.content.fluids.tank.BoilerData;
import com.simibubi.create.content.fluids.tank.FluidTankBlockEntity;
import dev.letitwalkautopilot.steam.BoilerShare;
import dev.letitwalkautopilot.steam.SteamBoost;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A walker core at a boiler takes levels from it as steam engines do. See {@link SteamBoost}. */
@Mixin(value = BoilerData.class, remap = false)
public abstract class BoilerShareMixin implements BoilerShare {
    @Unique
    private int letitwalkAutopilot$share;

    @Override
    public int letitwalkAutopilot$share() {
        return letitwalkAutopilot$share;
    }

    @ModifyReturnValue(method = "evaluate", at = @At("RETURN"))
    private boolean letitwalkAutopilot$countCores(boolean changed, FluidTankBlockEntity controller) {
        int before = letitwalkAutopilot$share;
        letitwalkAutopilot$share = SteamBoost.claimed(controller, before);
        return changed || before != letitwalkAutopilot$share;
    }

    /** Notices a core that was removed, turned or got heavier. */
    @Inject(method = "tick", at = @At("HEAD"))
    private void letitwalkAutopilot$recount(FluidTankBlockEntity controller, CallbackInfo ci) {
        if (letitwalkAutopilot$share > 0 && controller.getLevel() != null && !controller.getLevel().isClientSide
                && controller.getLevel().getGameTime() % 20 == 0
                && SteamBoost.claimed(controller, letitwalkAutopilot$share) != letitwalkAutopilot$share) {
            controller.updateBoilerState();
        }
    }

    @ModifyReturnValue(method = "isActive", at = @At("RETURN"))
    private boolean letitwalkAutopilot$activeWithCore(boolean active) {
        return active || letitwalkAutopilot$share > 0;
    }

    @ModifyExpressionValue(method = {"getEngineEfficiency", "updateOcclusion"}, at = @At(value = "FIELD",
            target = "Lcom/simibubi/create/content/fluids/tank/BoilerData;attachedEngines:I"))
    private int letitwalkAutopilot$shareSteam(int engines) {
        return engines + letitwalkAutopilot$share;
    }

    @Inject(method = "clear", at = @At("TAIL"))
    private void letitwalkAutopilot$clear(CallbackInfo ci) {
        letitwalkAutopilot$share = 0;
    }

    @ModifyReturnValue(method = "write", at = @At("RETURN"))
    private CompoundTag letitwalkAutopilot$write(CompoundTag tag) {
        if (letitwalkAutopilot$share > 0) {
            tag.putInt("WalkerCoreLevels", letitwalkAutopilot$share);
        }
        return tag;
    }

    @Inject(method = "read", at = @At("TAIL"))
    private void letitwalkAutopilot$read(CompoundTag tag, int size, CallbackInfo ci) {
        letitwalkAutopilot$share = tag.getInt("WalkerCoreLevels");
    }
}
