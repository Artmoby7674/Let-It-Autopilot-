package dev.letitwalkautopilot.client;

import dev.letitwalk.client.PilotInput;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.letitwalkautopilot.network.LockClient;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** A red "<  >" on the structure or entity the pilot locked (see PilotLock), while piloting. */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class LockMarker {
    private static final String MARK = "<   >";
    private static final int RED = 0xFF3030;

    private static boolean visible;
    private static float ndcX;
    private static float ndcY;

    private LockMarker() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (!PilotInput.isActive()) {
            LockClient.clear();
        }
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        visible = false;
        Minecraft mc = Minecraft.getInstance();
        AutopilotNetwork.LockPayload lock = LockClient.lock();
        if (mc.level == null || lock.kind() == 0) {
            return;
        }
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        Vec3 point = null;
        if (lock.kind() == 1) {
            Entity e = mc.level.getEntity(lock.entity());
            if (e != null) {
                point = e.getPosition(partial).add(0, e.getBbHeight() / 2, 0);
            }
        } else {
            SubLevelContainer container = SubLevelContainer.getContainer(mc.level);
            if (container != null && container.getSubLevel(lock.sub()) instanceof ClientSubLevel sub) {
                point = sub.renderPose(partial).transformPosition(lock.local());
            }
        }
        if (point == null) {
            return;
        }
        Camera camera = event.getCamera();
        Vec3 rel = point.subtract(camera.getPosition());
        Vector3f view = new Vector3f((float) rel.x, (float) rel.y, (float) rel.z);
        new Quaternionf(camera.rotation()).conjugate().transform(view);
        Vector4f clip = new Vector4f(view, 1f).mul(event.getProjectionMatrix());
        if (clip.w <= 1.0e-4f) {
            return;
        }
        ndcX = clip.x / clip.w;
        ndcY = clip.y / clip.w;
        visible = Math.abs(ndcX) <= 1.2f && Math.abs(ndcY) <= 1.2f;
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!visible || mc.options.hideGui || mc.screen != null) {
            return;
        }
        GuiGraphics g = event.getGuiGraphics();
        Font font = mc.font;
        int x = Math.round((ndcX + 1f) * 0.5f * g.guiWidth());
        int y = Math.round((1f - ndcY) * 0.5f * g.guiHeight());
        g.drawString(font, MARK, x - font.width(MARK) / 2, y - font.lineHeight / 2, RED, true);
    }
}
