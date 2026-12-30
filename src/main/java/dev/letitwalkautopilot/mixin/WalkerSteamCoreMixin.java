package dev.letitwalkautopilot.mixin;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalkautopilot.steam.SteamBoost;
import dev.letitwalkautopilot.steam.SteamPuffs;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import net.minecraft.world.level.material.Fluids;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Watches for a boiler at the core's back, and lets no lava in while there is one. */
@Mixin(value = WalkerCoreBlockEntity.class, remap = false)
public abstract class WalkerSteamCoreMixin {
    @Shadow @Final public FluidTank lavaTank;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void letitwalkAutopilot$noLavaOnSteam(CallbackInfo ci) {
        WalkerCoreBlockEntity self = (WalkerCoreBlockEntity) (Object) this;
        lavaTank.setValidator(stack -> stack.is(Fluids.LAVA) && !SteamBoost.steam(self));
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void letitwalkAutopilot$steam(CallbackInfo ci) {
        SteamBoost.tick((WalkerCoreBlockEntity) (Object) this);
    }

    /** An assembled walker is driven from here, not from {@code tick}. */
    @Inject(method = "sable$tick", at = @At("TAIL"))
    private void letitwalkAutopilot$steamPuffs(CallbackInfo ci) {
        SteamPuffs.tick((WalkerCoreBlockEntity) (Object) this);
    }
}
