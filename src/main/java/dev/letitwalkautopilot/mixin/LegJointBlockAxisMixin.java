package dev.letitwalkautopilot.mixin;

import dev.letitwalkautopilot.util.HingeAxis;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Gives Let it Walk's leg joints a bend axis property. A hinge placed on a floor or ceiling bends around the direction
 * the player looked when placing it; anything else stays on Let it Walk's automatic axis.
 */
@Mixin(targets = "dev.letitwalk.content.LegJointBlock", remap = false)
public abstract class LegJointBlockAxisMixin extends Block {

    public LegJointBlockAxisMixin(Properties properties) {
        super(properties);
    }

    @Inject(method = "createBlockStateDefinition", at = @At("TAIL"))
    private void letitwalkAutopilot$addHingeAxis(StateDefinition.Builder<Block, BlockState> builder, CallbackInfo ci) {
        builder.add(HingeAxis.AXIS);
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void letitwalkAutopilot$defaultHingeAxis(boolean swivel, Properties properties, CallbackInfo ci) {
        registerDefaultState(defaultBlockState().setValue(HingeAxis.AXIS, HingeAxis.Bend.AUTO));
    }

    @Inject(method = "getStateForPlacement", at = @At("RETURN"), cancellable = true)
    private void letitwalkAutopilot$setHingeAxis(BlockPlaceContext context, CallbackInfoReturnable<BlockState> cir) {
        BlockState state = cir.getReturnValue();
        if (state == null || !state.hasProperty(HingeAxis.AXIS)) {
            return;
        }
        boolean swivel = ((dev.letitwalk.content.LegJointBlock) (Object) this).isSwivel();
        HingeAxis.Bend bend = HingeAxis.Bend.AUTO;
        if (!swivel && context.getClickedFace().getAxis().isVertical()) {
            bend = context.getHorizontalDirection().getAxis() == Direction.Axis.X ? HingeAxis.Bend.X : HingeAxis.Bend.Z;
        }
        cir.setReturnValue(state.setValue(HingeAxis.AXIS, bend));
    }
}
