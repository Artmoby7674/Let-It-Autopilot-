package dev.letitwalkautopilot.client;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.minecraft.client.Camera;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.letitwalkautopilot.network.GunSight;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * In third person (where Minecraft hides its crosshair) a "> ° <" marks a spot, placed on screen where that spot is
 * seen from the camera. While piloting a walker it is where the walker's guns point: along the barrel of the gun on
 * its highest turret (so it only moves the ways the gun swivels allow, and with the body), or with no gun, straight
 * ahead of the walker from the pilot's eyes. Otherwise it is where the player looks. Up to {@link #RANGE} blocks.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class AimCrosshair {
    private static final double RANGE = 256;
    private static final String MARK = "> ° <";

    private static boolean visible;
    /** The spot on screen, from -1 to 1 on both axes (y up). */
    private static float ndcX;
    private static float ndcY;

    private AimCrosshair() {
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        visible = false;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.options.getCameraType() == CameraType.FIRST_PERSON) {
            return;
        }
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        Vec3 eye = player.getEyePosition(partial);
        // Seated on a structure, the player sits in its plot: bring the eyes out to where they are in the world.
        if (Sable.HELPER.getContaining(mc.level, eye) instanceof ClientSubLevel seat) {
            eye = seat.renderPose(partial).transformPosition(eye);
        }
        Vec3 dir = player.getViewVector(partial);
        // Piloting: where the walker's guns point (they only turn the ways their swivels allow), or with no gun,
        // straight ahead of the walker. Otherwise, where the player looks.
        AutopilotNetwork.GunSightPayload sight = GunSight.current();
        if (sight != null && SubLevelContainer.getContainer(mc.level).getSubLevel(sight.part()) instanceof ClientSubLevel sub) {
            Pose3dc pose = sub.renderPose(partial);
            dir = pose.transformNormal(sight.dir()).normalize();
            if (sight.gun()) {
                eye = pose.transformPosition(sight.origin());
            }
        }
        Vec3 end = eye.add(dir.scale(RANGE));
        BlockHitResult hit = mc.level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player));
        Vec3 spot = hit.getType() == HitResult.Type.MISS ? end : hit.getLocation();

        // Into the camera's own space (looking down -Z), from the camera itself: the event's model-view matrix does
        // not hold the camera's turn at this stage, which left the marker stuck instead of following the view.
        Camera camera = event.getCamera();
        Vec3 rel = spot.subtract(camera.getPosition());
        Vector3f view = new Vector3f((float) rel.x, (float) rel.y, (float) rel.z);
        new Quaternionf(camera.rotation()).conjugate().transform(view);
        Vector4f clip = new Vector4f(view, 1f);
        clip.mul(event.getProjectionMatrix());
        if (clip.w <= 1.0e-4f) {
            return;   // behind the camera
        }
        ndcX = clip.x / clip.w;
        ndcY = clip.y / clip.w;
        visible = Math.abs(ndcX) <= 1.2f && Math.abs(ndcY) <= 1.2f;
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!visible || mc.options.hideGui || mc.screen != null
                || mc.options.getCameraType() == CameraType.FIRST_PERSON) {
            return;
        }
        GuiGraphics g = event.getGuiGraphics();
        Font font = mc.font;
        int x = Math.round((ndcX + 1f) * 0.5f * g.guiWidth());
        int y = Math.round((1f - ndcY) * 0.5f * g.guiHeight());
        g.drawString(font, MARK, x - font.width(MARK) / 2, y - font.lineHeight / 2, 0xFFFFFF, true);
    }
}
