package dev.letitwalkautopilot.client.ant;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.letitwalkautopilot.ant.AntLegs;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import static dev.letitwalkautopilot.LetItWalkAutopilot.MODID;

/**
 * The Courier Ant model, built from the Blockbench file (helper_spider_walker). The body is drawn as is; each leg is
 * two parts (the short upper segment and the long lower one) that are bent at render time to reach the foot
 * positions from {@link AntLegs}.
 */
public final class CourierAntModel {
    public static final ModelLayerLocation LAYER =
            new ModelLayerLocation(ResourceLocation.fromNamespaceAndPath(MODID, "courier_ant"), "main");

    /** Texture offsets of each leg's upper and lower segment, in the order of {@link AntLegs#LEGS}. */
    private static final int[][] LEG_UV = {
            {26, 0, 24, 13}, {26, 2, 24, 15}, {24, 21, 24, 17},
            {26, 4, 16, 24}, {0, 26, 24, 19}, {6, 26, 0, 24},
    };

    private final ModelPart body;
    private final ModelPart[] upper = new ModelPart[6];
    private final ModelPart[] lower = new ModelPart[6];

    public CourierAntModel(ModelPart root) {
        body = root.getChild("body");
        for (int i = 0; i < 6; i++) {
            upper[i] = root.getChild("upper" + i);
            lower[i] = root.getChild("lower" + i);
        }
    }

    public static LayerDefinition createLayer() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        // Blockbench (y up, origin at the feet) to entity model space (y down, feet at y = 24), x mirrored.
        PartDefinition body = root.addOrReplaceChild("body", CubeListBuilder.create()
                        .texOffs(0, 13).addBox(-2.5f, 18, -6, 5, 4, 7)
                        .texOffs(0, 0).addBox(-3, 16, 1, 6, 6, 7),
                PartPose.ZERO);
        // Antennas: flat 1x2 planes on the front of the head, hinged at their base and leaning 15 degrees forward.
        // Both sides are painted, so the plane is inflated a hair: its front and back faces then sit apart instead of
        // in one plane, where (drawn without culling) they would flicker against each other.
        for (int side = -1; side <= 1; side += 2) {
            body.addOrReplaceChild(side < 0 ? "right_antenna" : "left_antenna",
                    CubeListBuilder.create().texOffs(2, 15).addBox(-0.5f, -2, 0, 1, 2, 0, new CubeDeformation(0.05f)),
                    PartPose.offsetAndRotation(side, 18, -6, (float) Math.toRadians(15), 0, 0));
        }
        for (int i = 0; i < 6; i++) {
            int side = (int) AntLegs.LEGS[i][2];
            int[] uv = LEG_UV[i];
            float upperX = side > 0 ? 0 : (float) -AntLegs.UPPER;
            float lowerX = side > 0 ? 0 : (float) -AntLegs.LOWER;
            root.addOrReplaceChild("upper" + i, CubeListBuilder.create().texOffs(uv[0], uv[1])
                    .addBox(upperX, -0.5f, -0.5f, (float) AntLegs.UPPER, 1, 1), PartPose.ZERO);
            root.addOrReplaceChild("lower" + i, CubeListBuilder.create().texOffs(uv[2], uv[3])
                    .addBox(lowerX, -0.5f, -0.5f, (float) AntLegs.LOWER, 1, 1), PartPose.ZERO);
        }
        return LayerDefinition.create(mesh, 64, 64);
    }

    /**
     * Draws the ant in model space (the caller has already applied the usual entity flip). {@code feet} are the foot
     * targets in model space (pixels); a null entry means the rest pose.
     */
    public void render(PoseStack pose, VertexConsumer vc, int light, int overlay, Vec3[] feet) {
        body.render(pose, vc, light, overlay);
        for (int i = 0; i < 6; i++) {
            double[] leg = AntLegs.LEGS[i];
            double side = leg[2];
            Vec3 hip = new Vec3(leg[0], AntLegs.HIP_Y, leg[1]);
            Vec3 target = feet == null || feet[i] == null ? AntLegs.restModel(i) : feet[i];
            Vec3 d = target.subtract(hip);

            double r = Math.sqrt(d.x * d.x + d.z * d.z);
            double yaw = side > 0 ? Math.atan2(-d.z, d.x) : Math.atan2(d.z, -d.x);
            double l1 = AntLegs.UPPER;
            double l2 = AntLegs.LOWER;
            double dist = Math.max(Math.abs(l2 - l1) + 0.01, Math.min(l1 + l2 - 0.01, Math.sqrt(r * r + d.y * d.y)));
            double toTarget = Math.atan2(d.y, r);
            double cos = (l1 * l1 + dist * dist - l2 * l2) / (2 * l1 * dist);
            // Down is positive y here; subtracting the angle lifts the knee above the line to the foot.
            double hipAngle = toTarget - Math.acos(Math.max(-1, Math.min(1, cos)));
            double kneeR = l1 * Math.cos(hipAngle);
            double kneeY = l1 * Math.sin(hipAngle);
            double lowerAngle = Math.atan2(d.y - kneeY, r - kneeR);

            pose.pushPose();
            pose.translate(hip.x / 16, hip.y / 16, hip.z / 16);
            pose.mulPose(new Quaternionf().rotationY((float) yaw));
            pose.mulPose(new Quaternionf().rotationZ((float) (side * hipAngle)));
            upper[i].render(pose, vc, light, overlay);
            pose.translate(side * l1 / 16, 0, 0);
            pose.mulPose(new Quaternionf().rotationZ((float) (side * (lowerAngle - hipAngle))));
            lower[i].render(pose, vc, light, overlay);
            pose.popPose();
        }
    }
}
