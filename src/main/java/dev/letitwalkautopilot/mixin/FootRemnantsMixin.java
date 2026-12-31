package dev.letitwalkautopilot.mixin;

import dev.letitwalk.walker.LegRuntime;
import dev.letitwalk.walker.WalkerRemnants;
import dev.letitwalkautopilot.foot.FootRig;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** Keeps the toes on the limp legs of a walker that lost its core. */
@Mixin(value = WalkerRemnants.class, remap = false)
public abstract class FootRemnantsMixin {
    @Inject(method = "buildRagdoll", at = @At("RETURN"))
    private static void letitwalkAutopilot$toes(ServerSubLevelContainer container, CompoundTag data,
                                                CallbackInfoReturnable<List<PhysicsConstraintHandle>> cir) {
        for (Tag t : data.getList("legs", Tag.TAG_COMPOUND)) {
            LegRuntime leg = LegRuntime.load((CompoundTag) t);
            if (leg != null && !leg.built.joints.isEmpty()) {
                FootRig.limpToes(container, leg.built, cir.getReturnValue());
            }
        }
    }
}
