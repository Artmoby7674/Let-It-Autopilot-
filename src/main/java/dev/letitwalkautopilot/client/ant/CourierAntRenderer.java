package dev.letitwalkautopilot.client.ant;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.letitwalkautopilot.ant.AntLegs;
import dev.letitwalkautopilot.ant.AntFrame;
import dev.letitwalkautopilot.ant.CourierAnt;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import static dev.letitwalkautopilot.LetItWalkAutopilot.MODID;

/** Draws the Courier Ant turned to the surface it walks on, with procedural legs and the package on its back. */
public class CourierAntRenderer extends EntityRenderer<CourierAnt> {
    public static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath(MODID, "textures/entity/courier_ant.png");

    /** Height (blocks) of the point the body turns about when looking around. */
    private static final double LOOK_PIVOT_Y = 4.5 / 16;

    private final CourierAntModel model;

    public CourierAntRenderer(EntityRendererProvider.Context context) {
        super(context);
        model = new CourierAntModel(context.bakeLayer(CourierAntModel.LAYER));
        shadowRadius = 0.25f;
    }

    @Override
    public void render(CourierAnt ant, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
        // On a Sable structure everything is kept in its coordinates: draw it through the structure's render pose
        // so the ant moves exactly with it.
        SubLevel sub = AntFrame.find(ant.level(), ant.getFrame());
        Pose3dc frame = sub instanceof ClientSubLevel client ? client.renderPose(partial) : AntFrame.pose(sub);
        Vec3 up = AntFrame.normalToWorld(frame, ant.renderUp(partial)).normalize();
        Vec3 forward = AntFrame.normalToWorld(frame, ant.renderForward(partial)).normalize();
        Vec3 pos = AntFrame.toWorld(frame, ant.renderLocal(partial));
        Vec3 shift = pos.subtract(ant.getPosition(partial));

        double lookYaw = ant.look() == null ? 0 : ant.look().yaw(partial);
        double lookPitch = ant.look() == null ? 0 : ant.look().pitch(partial);
        // The body turns about a point between the hips; the feet stay where they are planted.
        Quaternionf look = new Quaternionf().rotationY((float) lookYaw).rotateX((float) -lookPitch);
        Quaternionf unlook = new Quaternionf(look).conjugate();

        Vec3[] feet = new Vec3[6];
        if (ant.legs() != null) {
            Vec3 left = up.cross(forward).normalize();
            Vec3 f = left.cross(up).normalize();
            for (int i = 0; i < 6; i++) {
                Vec3 foot = ant.legs().foot(i, partial);
                if (foot == null) {
                    continue;
                }
                foot = AntFrame.toWorld(frame, foot);
                Vec3 d = foot.subtract(pos);
                Vector3f local = new Vector3f((float) d.dot(left), (float) (d.dot(up) - LOOK_PIVOT_Y), (float) d.dot(f));
                unlook.transform(local);
                feet[i] = new Vec3(local.x * 16, (1.501 - (local.y + LOOK_PIVOT_Y)) * 16, -local.z * 16);
            }
        }

        pose.pushPose();
        pose.translate(shift.x, shift.y, shift.z);
        pose.mulPose(orientation(up, forward));
        pose.translate(0, LOOK_PIVOT_Y, 0);
        pose.mulPose(look);
        pose.translate(0, -LOOK_PIVOT_Y, 0);

        ItemStack carried = ant.getCarried();
        if (!carried.isEmpty()) {
            pose.pushPose();
            // Real package size (the item model is the box at full scale, bottom at its base), resting on top of
            // the back (8 px up, centred 4.5 px behind) with a small gap so it does not clip into the ant.
            pose.translate(0, 8 / 16.0 + 0.5 + 0.03, -4.5 / 16);
            Minecraft.getInstance().getItemRenderer().renderStatic(carried, ItemDisplayContext.NONE, light,
                    OverlayTexture.NO_OVERLAY, pose, buffers, ant.level(), ant.getId());
            pose.popPose();
        }

        pose.mulPose(Axis.YP.rotationDegrees(180));
        pose.scale(-1, -1, 1);
        pose.translate(0, -1.501, 0);
        int overlay = LivingEntityRenderer.getOverlayCoords(ant, 0);
        model.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(
                CourierAntTextures.get(ant.getColor()))), light, overlay, feet);
        pose.popPose();
        super.render(ant, yaw, partial, pose, buffers, light);
    }

    /** Turns local axes (x left, y up, z forward) to the ant's left, up and forward. */
    public static Quaternionf orientation(Vec3 up, Vec3 forward) {
        Vec3 left = up.cross(forward).normalize();
        Vec3 f = left.cross(up).normalize();
        Matrix3f m = new Matrix3f(left.toVector3f(), up.toVector3f(), f.toVector3f());
        return new Quaternionf().setFromNormalized(m);
    }

    @Override
    public ResourceLocation getTextureLocation(CourierAnt ant) {
        return CourierAntTextures.get(ant.getColor());
    }
}
