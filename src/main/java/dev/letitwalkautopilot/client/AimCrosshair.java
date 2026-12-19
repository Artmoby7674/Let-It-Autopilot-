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
import org.joml.Vector2f;
import org.joml.Vector3f;
import dev.letitwalkautopilot.util.SightMath;
import org.joml.Vector4f;

/**
 * In third person (where Minecraft hides its crosshair) a "> ° <" marks a spot, placed on screen where that spot is
 * seen from the camera. While piloting a walker it is the goal for its guns: the pilot's look, but only moving the
 * ways the walker's gun swivels allow between them, relative to its body (no swivels: straight ahead). With two guns
 * or more, a small "." also shows where each gun's shots would go. Otherwise the marker is where the player looks.
 * Up to {@link #RANGE} blocks.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class AimCrosshair {
    private static final double RANGE = 256;
    private static final String MARK = "> ° <";
    private static final String DOT = ".";
    private static final java.util.List<Vector2f> dots = new java.util.ArrayList<>();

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
        dots.clear();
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
        // Piloting: the pilot's look, but only the ways the walker's swivels let its guns turn (relative to its body).
        AutopilotNetwork.GunSightPayload sight = GunSight.current();
        SubLevelContainer container = SubLevelContainer.getContainer(mc.level);
        if (sight != null && container != null && container.getSubLevel(sight.body()) instanceof ClientSubLevel body) {
            Pose3dc pose = body.renderPose(partial);
            dir = SightMath.constrain(dir, pose.transformNormal(sight.forward()), pose.transformNormal(sight.axis()),
                    sight.freedom());
        }
        Camera camera = event.getCamera();
        Vector2f main = project(event, camera, spot(mc, player, eye, dir));
        visible = main != null;
        if (main != null) {
            ndcX = main.x;
            ndcY = main.y;
        }
        // Two guns or more: a dot where each one's shots would go.
        dots.clear();
        if (sight != null && container != null && sight.guns().size() >= 2) {
            for (AutopilotNetwork.GunRay ray : sight.guns()) {
                if (container.getSubLevel(ray.part()) instanceof ClientSubLevel part) {
                    Pose3dc pose = part.renderPose(partial);
                    Vec3 from = pose.transformPosition(ray.origin());
                    Vec3 along = pose.transformNormal(ray.dir()).normalize();
                    Vector2f dot = project(event, camera, spot(mc, player, from, along));
                    if (dot != null) {
                        dots.add(dot);
                    }
                }
            }
        }
    }

    /** Where a ray first hits a block, or its end {@link #RANGE} blocks away. */
    private static Vec3 spot(Minecraft mc, LocalPlayer player, Vec3 from, Vec3 dir) {
        Vec3 end = from.add(dir.scale(RANGE));
        BlockHitResult hit = mc.level.clip(new ClipContext(from, end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.MISS ? end : hit.getLocation();
    }

    /**
     * A spot's place on screen, from -1 to 1 on both axes (y up), or null if behind the camera or well off screen.
     * Into the camera's own space (looking down -Z), from the camera itself: the event's model-view matrix does not
     * hold the camera's turn at this stage.
     */
    private static Vector2f project(RenderLevelStageEvent event, Camera camera, Vec3 spot) {
        Vec3 rel = spot.subtract(camera.getPosition());
        Vector3f view = new Vector3f((float) rel.x, (float) rel.y, (float) rel.z);
        new Quaternionf(camera.rotation()).conjugate().transform(view);
        Vector4f clip = new Vector4f(view, 1f);
        clip.mul(event.getProjectionMatrix());
        if (clip.w <= 1.0e-4f) {
            return null;
        }
        float x = clip.x / clip.w;
        float y = clip.y / clip.w;
        return Math.abs(x) <= 1.2f && Math.abs(y) <= 1.2f ? new Vector2f(x, y) : null;
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if ((!visible && dots.isEmpty()) || mc.options.hideGui || mc.screen != null
                || mc.options.getCameraType() == CameraType.FIRST_PERSON) {
            return;
        }
        GuiGraphics g = event.getGuiGraphics();
        Font font = mc.font;
        // The "." glyph is one pixel at column 0, row 6: shift it so that pixel's middle sits on the spot.
        for (Vector2f dot : dots) {
            float dx = (dot.x + 1f) * 0.5f * g.guiWidth();
            float dy = (1f - dot.y) * 0.5f * g.guiHeight();
            g.pose().pushPose();
            g.pose().translate(dx - 0.5f, dy - 6.5f, 0f);
            g.drawString(font, DOT, 0, 0, 0xFFFFFF, true);
            g.pose().popPose();
        }
        if (!visible) {
            return;
        }
        int x = Math.round((ndcX + 1f) * 0.5f * g.guiWidth());
        int y = Math.round((1f - ndcY) * 0.5f * g.guiHeight());
        g.drawString(font, MARK, x - font.width(MARK) / 2, y - font.lineHeight / 2, 0xFFFFFF, true);
    }
}
