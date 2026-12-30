package dev.letitwalkautopilot.client;

import com.mojang.math.Axis;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.letitwalkautopilot.network.MissileMarksClient;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.List;

/**
 * A spinning "◇" on missiles in flight: white, half a turn a second (30 RPM), on the player's own while aiming; red,
 * a turn a second (60 RPM), on those coming for them or their vehicle, always.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class MissileMarkers {
    private static final String MARK = "◇";
    private static final int WHITE = 0xFFFFFF;
    private static final int RED = 0xFF3030;
    /** Degrees a second: 30 and 60 turns a minute. */
    private static final float OWN_SPIN = 180f;
    private static final float INCOMING_SPIN = 360f;

    private record OnScreen(float x, float y, boolean incoming) {
    }

    private static List<OnScreen> shown = List.of();

    private MissileMarkers() {
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        List<AutopilotNetwork.MissileMark> marks = MissileMarksClient.marks();
        if (mc.level == null || marks.isEmpty()) {
            shown = List.of();
            return;
        }
        boolean aiming = AimCrosshair.aiming();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        Camera camera = event.getCamera();
        Quaternionf toView = new Quaternionf(camera.rotation()).conjugate();
        List<OnScreen> out = new ArrayList<>();
        for (AutopilotNetwork.MissileMark mark : marks) {
            if (!mark.incoming() && !aiming) {
                continue;   // one's own missiles are marked on the sight only
            }
            // The missile itself, smoothly, when it is close enough to be seen; else where the server last saw it.
            Entity e = mc.level.getEntity(mark.entity());
            Vec3 at = e != null ? e.getPosition(partial).add(0, e.getBbHeight() / 2, 0) : mark.at();
            Vec3 rel = at.subtract(camera.getPosition());
            Vector3f view = toView.transform(new Vector3f((float) rel.x, (float) rel.y, (float) rel.z));
            Vector4f clip = new Vector4f(view, 1f).mul(event.getProjectionMatrix());
            if (clip.w <= 1.0e-4f) {
                continue;   // behind the camera
            }
            float x = clip.x / clip.w;
            float y = clip.y / clip.w;
            if (Math.abs(x) <= 1.2f && Math.abs(y) <= 1.2f) {
                out.add(new OnScreen(x, y, mark.incoming()));
            }
        }
        shown = out;
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (shown.isEmpty() || mc.options.hideGui || mc.screen != null) {
            return;
        }
        GuiGraphics g = GuiTextures.onTop(event.getGuiGraphics());
        Font font = mc.font;
        float seconds = (System.currentTimeMillis() % 60_000L) / 1000f;
        for (OnScreen s : shown) {
            float x = (s.x() + 1f) * 0.5f * g.guiWidth();
            float y = (1f - s.y()) * 0.5f * g.guiHeight();
            float angle = (seconds * (s.incoming() ? INCOMING_SPIN : OWN_SPIN)) % 360f;
            g.pose().pushPose();
            g.pose().translate(x, y, 0);
            g.pose().mulPose(Axis.ZP.rotationDegrees(angle));
            // Centred on the missile: the glyph's middle, not its corner, turns about it.
            g.drawString(font, MARK, -font.width(MARK) / 2f, -font.lineHeight / 2f + 1, s.incoming() ? RED : WHITE, false);
            g.pose().popPose();
        }
    }
}
