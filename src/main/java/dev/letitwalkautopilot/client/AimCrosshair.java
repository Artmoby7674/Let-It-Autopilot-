package dev.letitwalkautopilot.client;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.letitwalkautopilot.network.GunSight;
import dev.letitwalkautopilot.util.SightMath;
import dev.letitwalkautopilot.util.SightRay;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Quaternionf;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * A "> ° <" marks a spot, placed on screen where that spot is seen from the camera. While piloting a walker (in first
 * or third person) it is the goal for its guns: the pilot's look, but only moving the ways the walker's gun swivels
 * allow between them, relative to its body (no swivels: straight ahead). Each gun also gets a small "." where its
 * shell would land. When not piloting, the marker shows in third person only (where Minecraft hides its crosshair) and
 * is where the player looks. Sights see through the walker's own structures. Up to {@link #RANGE} blocks.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class AimCrosshair {
    private static final double RANGE = 256;
    private static final String MARK = "> ° <";
    /** In Weapons Control: the guns do not follow the sight, they shoot at the pilot's lock. */
    private static final String MARK_WEAPONS = ") ° (";
    private static final String DOT = ".";
    /** Longest a shell is followed, in ticks. */
    private static final int MAX_TICKS = 400;

    /** Where each gun's shell lands, in the world (worked out each tick). */
    private static final List<Vec3> landings = new ArrayList<>();
    /** The landing spots on screen, from -1 to 1 on both axes (y up). */
    private static final List<Vector2f> dots = new ArrayList<>();

    private static boolean visible;
    /** The main spot on screen, from -1 to 1 on both axes (y up). */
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
        AutopilotNetwork.GunSightPayload sight = GunSight.current();
        // Only while piloting a walker (on foot, Minecraft's own crosshair is enough).
        if (player == null || mc.level == null || sight == null || !dev.letitwalk.client.PilotInput.isActive()) {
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
        SubLevelContainer container = SubLevelContainer.getContainer(mc.level);
        if (sight != null && container != null && container.getSubLevel(sight.body()) instanceof ClientSubLevel body) {
            Pose3dc pose = body.renderPose(partial);
            dir = SightMath.constrain(dir, pose.transformNormal(sight.forward()), pose.transformNormal(sight.axis()),
                    sight.freedom());
            dir = SightMath.limit(dir, sight.arcs(), pose::transformNormal);
        }
        Camera camera = event.getCamera();
        Vector2f main = project(event, camera, spot(mc, player, eye, dir, own(sight), partial));
        visible = main != null;
        if (main != null) {
            ndcX = main.x;
            ndcY = main.y;
        }
        for (Vec3 point : landings) {
            Vector2f dot = project(event, camera, point);
            if (dot != null) {
                dots.add(dot);
            }
        }
    }

    /** Works out where every gun's shell lands, once a tick (the dots are only placed on screen each frame). */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        landings.clear();
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        AutopilotNetwork.GunSightPayload sight = GunSight.current();
        if (player == null || mc.level == null || sight == null) {
            return;
        }
        SubLevelContainer container = SubLevelContainer.getContainer(mc.level);
        if (container == null) {
            return;
        }
        Set<UUID> own = own(sight);
        for (AutopilotNetwork.GunRay ray : sight.guns()) {
            if (container.getSubLevel(ray.part()) instanceof ClientSubLevel part) {
                Pose3dc pose = part.logicalPose();
                fly(mc, player, pose.transformPosition(ray.origin()), pose.transformNormal(ray.dir()).normalize(),
                        ray.speed(), own);
            }
        }
    }

    /**
     * Follows a shell like Minecraft moves an arrow (each tick: move, lose 1% of its speed, fall 0.05) and marks where
     * it lands. With no known speed, a straight line up to {@link #RANGE} blocks.
     */
    private static void fly(Minecraft mc, LocalPlayer player, Vec3 from, Vec3 dir, float speed, Set<UUID> own) {
        boolean straight = speed <= 0f;
        Vec3 pos = from;
        Vec3 vel = dir.scale(straight ? 4.0 : speed);
        double travelled = 0;
        int minY = mc.level.getMinBuildHeight() - 16;
        for (int tick = 0; tick < MAX_TICKS; tick++) {
            Vec3 next = pos.add(vel);
            Vec3 hit = SightRay.clip(mc.level, pos, next, player, own, SubLevel::logicalPose);
            if (hit != null) {
                landings.add(hit);
                return;
            }
            travelled += vel.length();
            pos = next;
            if (straight) {
                if (travelled >= RANGE) {
                    landings.add(pos);
                    return;
                }
            } else {
                vel = vel.scale(0.99).add(0, -0.05, 0);
                if (pos.y < minY) {
                    return;
                }
            }
        }
    }

    /** Where a ray first hits a block (past the walker's own structures), or its end {@link #RANGE} blocks away. */
    private static Vec3 spot(Minecraft mc, LocalPlayer player, Vec3 from, Vec3 dir, Set<UUID> own, float partial) {
        Vec3 end = from.add(dir.scale(RANGE));
        Vec3 hit = SightRay.clip(mc.level, from, end, player, own,
                sub -> sub instanceof ClientSubLevel c ? c.renderPose(partial) : sub.logicalPose());
        return hit == null ? end : hit;
    }

    /** The walker's own structures (body and turrets), which sights see through. */
    private static Set<UUID> own(AutopilotNetwork.GunSightPayload sight) {
        Set<UUID> own = new HashSet<>();
        if (sight != null) {
            own.add(sight.body());
            own.addAll(sight.own());   // legs and turrets too
            for (AutopilotNetwork.GunRay ray : sight.guns()) {
                own.add(ray.part());
            }
        }
        return own;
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
        if ((!visible && dots.isEmpty()) || mc.options.hideGui || mc.screen != null) {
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
        AutopilotNetwork.GunSightPayload sight = GunSight.current();
        String mark = sight != null && sight.weaponsControl() ? MARK_WEAPONS : MARK;
        g.drawString(font, mark, x - font.width(mark) / 2, y - font.lineHeight / 2, 0xFFFFFF, true);
    }
}
