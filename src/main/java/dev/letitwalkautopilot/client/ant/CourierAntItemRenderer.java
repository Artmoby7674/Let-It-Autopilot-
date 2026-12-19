package dev.letitwalkautopilot.client.ant;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/** Draws the Courier Ant item with the ant's own model, legs in the rest pose. */
public class CourierAntItemRenderer extends BlockEntityWithoutLevelRenderer {
    private CourierAntModel model;

    public CourierAntItemRenderer() {
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers,
                             int light, int overlay) {
        if (model == null) {
            model = new CourierAntModel(Minecraft.getInstance().getEntityModels().bakeLayer(CourierAntModel.LAYER));
        }
        pose.pushPose();
        pose.translate(0.5, 0.15, 0.5);
        pose.scale(0.65f, 0.65f, 0.65f);
        // 90 degrees counter-clockwise seen from above, then the usual entity turn.
        pose.mulPose(Axis.YP.rotationDegrees(90 + 180));
        pose.scale(-1, -1, 1);
        pose.translate(0, -1.501, 0);
        model.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(
                CourierAntTextures.get(dev.letitwalkautopilot.ant.CourierAntItem.color(stack)))), light,
                overlay, null);
        pose.popPose();
    }
}
