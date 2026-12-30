package dev.letitwalkautopilot.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.config.AutopilotClientConfig;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.letitwalkautopilot.network.GunSight;
import dev.letitwalkautopilot.weapon.GunType;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Artillery sights, while aiming with an Artillery gun (see {@link GunType}): gray scales drawn as lines and
 * numbers, centred on the centre of mass of the structure the guns stand on and fixed to the world's directions, so
 * turning moves the view across them as across real things. They are drawn over everything, all the way round.
 * <ul>
 * <li>A compass ring on a big upright cylinder: a tick every 5 degrees (every degree when zoomed in), a number every
 * 15, N E S W at the quarters. It slides up and down the cylinder to stay just under the sight (up to 60 degrees up
 * or down), and the exact bearing is written under the sight.</li>
 * <li>An elevation bar just right of the sight, from straight down to straight up, ticked and numbered the same, with
 * the exact elevation written left of it.</li>
 * </ul>
 * A mark in the sight colour on each scale is the sight; one in the lead colour, where the barrel points now. The
 * scales are far out (as far as {@link #RADIUS}), so a third-person camera off their centre still reads them true.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class ArtilleryBubble {
    private static final double RADIUS = 2048;
    /** How far below the sight the ring sits, and right of it the bar, in degrees (unzoomed). */
    private static final double RING_BELOW = 10;
    private static final double BAR_RIGHT = 12;
    /** The ring follows the look up and down no further than this, in degrees. */
    private static final double RING_LIMIT = 60;
    /** Tick lengths, in degrees (unzoomed). */
    private static final double MINOR = 0.8;
    private static final double MAJOR = 1.8;
    /** The camera's near limit: lines are cut where they pass behind it. */
    private static final float NEAR = 0.05f;
    private static final int GRAY = 0xFFB4B4B4;
    private static final int TEXT_GRAY = 0xFFD0D0D0;

    /** A line on screen, ends from -1 to 1 across it (y up; further out when off screen). */
    private record Line(float x0, float y0, float x1, float y1, float width, int color) {
    }

    /**
     * Text at a spot on screen; {@code h}: -1 left of it, 0 centred, 1 right of it; {@code v}: -1 above it, 0 centred,
     * 1 below it, 2 a line further below.
     */
    private record Label(float x, float y, String text, int h, int v, int color) {
    }

    private static final List<Line> lines = new ArrayList<>();
    /** The old world-loading dots, while far terrain is being worked out (a step every quarter second). */
    private static final String[] LOADING = {"O o o", "o O o", "o o O", "o O o"};
    private static final List<Label> labels = new ArrayList<>();

    private ArtilleryBubble() {
    }

    /** The direction of a bearing (degrees from north, toward east) and elevation (degrees up). */
    private static Vec3 dir(double bearing, double elevation) {
        double b = Math.toRadians(bearing);
        double e = Math.toRadians(elevation);
        return new Vec3(Math.cos(e) * Math.sin(b), Math.sin(e), -Math.cos(e) * Math.cos(b));
    }

    private static double bearingOf(Vec3 d) {
        double b = Math.toDegrees(Math.atan2(d.x, -d.z));
        return b < 0 ? b + 360 : b;
    }

    private static double elevationOf(Vec3 d) {
        return Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, d.normalize().y))));
    }

    /** A spot on the cylinder: its bearing, and the height seen at {@code elevation} from the middle. */
    private static Vec3 cyl(Vec3 c, double bearing, double elevation) {
        double b = Math.toRadians(bearing);
        return c.add(RADIUS * Math.sin(b), RADIUS * Math.tan(Math.toRadians(elevation)), -RADIUS * Math.cos(b));
    }

    /** A spot on the sphere around {@code c}, {@code across} degrees to the east of the bearing's meridian. */
    private static Vec3 sph(Vec3 c, double bearing, double elevation, double across) {
        Vec3 p = dir(bearing, elevation);
        double b = Math.toRadians(bearing);
        Vec3 east = new Vec3(Math.cos(b), 0, Math.sin(b));
        return c.add(p.add(east.scale(Math.tan(Math.toRadians(across)))).normalize().scale(RADIUS));
    }

    private static String label(int degrees) {
        return switch (degrees) {
            case 0 -> "N";
            case 90 -> "E";
            case 180 -> "S";
            case 270 -> "W";
            default -> String.format(Locale.ROOT, "%03d", degrees);
        };
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        lines.clear();
        labels.clear();
        Minecraft mc = Minecraft.getInstance();
        AutopilotNetwork.GunSightPayload sight = GunSight.current();
        if (mc.player == null || mc.level == null || sight == null || !AimCrosshair.sightsUp()) {
            return;
        }
        SubLevelContainer container = SubLevelContainer.getContainer(mc.level);
        if (container == null) {
            return;
        }
        // The first Artillery gun: its barrel is marked. No Artillery gun, no bubble.
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        Vec3 muzzle = null;
        Vec3 barrel = null;
        for (AutopilotNetwork.GunRay ray : sight.guns()) {
            if (ray.type() == GunType.ARTILLERY.ordinal()
                    && container.getSubLevel(ray.part()) instanceof ClientSubLevel part && !part.isRemoved()) {
                Pose3dc pose = part.renderPose(partial);
                muzzle = pose.transformPosition(ray.origin());
                barrel = pose.transformNormal(ray.dir()).normalize();
                break;
            }
        }
        if (muzzle == null) {
            return;
        }
        // Centred on the centre of mass of what the guns stand on (the gun itself for turrets on the ground).
        Vec3 c = muzzle;
        if (container.getSubLevel(sight.body()) instanceof ClientSubLevel body && !body.isRemoved()) {
            Vector3dc com = body.renderPose(partial).position();
            c = new Vec3(com.x(), com.y(), com.z());
        }
        Camera camera = event.getCamera();
        Matrix4f projection = event.getProjectionMatrix();
        Vector3f lf = camera.getLookVector();
        Vec3 look = new Vec3(lf.x(), lf.y(), lf.z()).normalize();
        double bearing = bearingOf(look);
        double elevation = elevationOf(look);
        double s = 1.0 / Math.max(1.0, SightZoom.current());   // zoomed in, the scales keep their size on screen
        boolean fine = s < 0.34;   // zoomed 3 times or more: a tick every degree
        int sightColor = 0xFF000000 | AutopilotClientConfig.color(AutopilotClientConfig.SIGHT_COLOR);
        int barrelColor = 0xFF000000 | AutopilotClientConfig.color(AutopilotClientConfig.LEAD_COLOR);

        // The compass ring, all the way round.
        double ring = Math.max(-RING_LIMIT, Math.min(RING_LIMIT, elevation - RING_BELOW * s));
        for (int i = 0; i < 360; i += 2) {
            segment(camera, projection, cyl(c, i, ring), cyl(c, i + 2, ring), 1f, GRAY);
        }
        for (int d = 0; d < 360; d += fine ? 1 : 5) {
            boolean major = d % 15 == 0;
            boolean mid = d % 5 == 0;
            double len = major ? MAJOR : mid ? MINOR : MINOR * 0.5;
            segment(camera, projection, cyl(c, d, ring), cyl(c, d, ring - len * s), major ? 1.5f : 1f, GRAY);
            if (major) {
                label(camera, projection, cyl(c, d, ring + 0.3 * s), label(d), 0, -1, TEXT_GRAY);
            }
        }
        segment(camera, projection, cyl(c, bearing, ring + 0.8 * s), cyl(c, bearing, ring - MAJOR * s), 2f, sightColor);
        double barrelBearing = bearingOf(barrel);
        segment(camera, projection, cyl(c, barrelBearing, ring + 0.8 * s), cyl(c, barrelBearing, ring - MAJOR * s), 2f,
                barrelColor);
        label(camera, projection, cyl(c, bearing, ring - (MAJOR + 0.4) * s),
                String.format(Locale.ROOT, "%05.1f°", bearing >= 359.95 ? 0.0 : bearing), 0, 1, TEXT_GRAY);

        // The elevation bar, from straight down to straight up, on the meridian beside the sight: on the side of the
        // shoulder view (left with the top-left view, else right), its numbers and the exact elevation outward, so
        // the sight never covers them.
        int out = ShoulderCam.side() < 0 ? -1 : 1;
        double bar = bearing + out * BAR_RIGHT * s / Math.max(0.1, Math.cos(Math.toRadians(elevation)));
        for (int e = -90; e < 90; e += 2) {
            segment(camera, projection, sph(c, bar, e, 0), sph(c, bar, e + 2, 0), 1f, GRAY);
        }
        for (int e = -90; e <= 90; e += fine ? 1 : 5) {
            boolean major = e % 15 == 0;
            boolean mid = e % 5 == 0;
            double len = major ? MAJOR : mid ? MINOR : MINOR * 0.5;
            segment(camera, projection, sph(c, bar, e, 0), sph(c, bar, e, -out * len * s), major ? 1.5f : 1f, GRAY);
            // Numbers too near the exact elevation would sit under it: left out.
            if (major && Math.abs(e - elevation) > 2.5 * s) {
                label(camera, projection, sph(c, bar, e, out * 0.4 * s), e == 0 ? "0" : String.format(Locale.ROOT, "%+d", e),
                        out, 0, TEXT_GRAY);
            }
        }
        segment(camera, projection, sph(c, bar, elevation, -out * MAJOR * s), sph(c, bar, elevation, out * 0.8 * s), 2f,
                sightColor);
        double barrelElevation = elevationOf(barrel);
        // The barrel's elevation: an arrow pointing at the ruler from outside it (a line would cover the sight's).
        label(camera, projection, sph(c, bar, barrelElevation, out * 0.3 * s), out < 0 ? ">" : "<", out, 0,
                barrelColor);
        label(camera, projection, sph(c, bar, elevation, out * 1.6 * s),
                String.format(Locale.ROOT, "%+05.1f°", elevation), out, 0, 0xFFFFFFFF);

        // Where the shell lands, under the bearing: its X and Z, and under those its distance.
        Vec3 landing = AimCrosshair.artilleryLanding();
        String line;
        String distance = null;
        switch (AimCrosshair.prediction()) {
            case MOVING -> line = "- - -";
            case CALCULATING -> line = LOADING[(int) (System.currentTimeMillis() / 250 % LOADING.length)];
            case LANDED -> {
                if (landing == null) {
                    line = "- - -";
                    break;
                }
                double range = Math.sqrt((landing.x - muzzle.x) * (landing.x - muzzle.x)
                        + (landing.z - muzzle.z) * (landing.z - muzzle.z));
                line = String.format(Locale.ROOT, "X %d  Z %d", (int) Math.floor(landing.x),
                        (int) Math.floor(landing.z));
                distance = String.format(Locale.ROOT, "%s%d m", AimCrosshair.artilleryEstimated() ? "~" : "",
                        Math.round(range));
            }
            default -> line = "- - -";
        }
        Vec3 under = cyl(c, bearing, ring - (MAJOR + 0.4) * s);
        label(camera, projection, under, line, 0, 2, TEXT_GRAY);
        if (distance != null) {
            label(camera, projection, under, distance, 0, 3, TEXT_GRAY);
        }
    }

    /** A spot in the camera's clip space (w: its distance in front of the camera). */
    private static Vector4f clip(Camera camera, Matrix4f projection, Vec3 spot) {
        Vec3 rel = spot.subtract(camera.getPosition());
        Vector3f view = new Vector3f((float) rel.x, (float) rel.y, (float) rel.z);
        new Quaternionf(camera.rotation()).conjugate().transform(view);
        return new Vector4f(view, 1f).mul(projection);
    }

    /** A line between two spots, cut where it passes behind the camera, so lines off screen still reach it. */
    private static void segment(Camera camera, Matrix4f projection, Vec3 from, Vec3 to, float width, int color) {
        Vector4f a = clip(camera, projection, from);
        Vector4f b = clip(camera, projection, to);
        if (a.w < NEAR && b.w < NEAR) {
            return;
        }
        if (a.w < NEAR || b.w < NEAR) {
            float t = (NEAR - a.w) / (b.w - a.w);
            Vector4f cut = new Vector4f(a).lerp(b, t);
            if (a.w < NEAR) {
                a = cut;
            } else {
                b = cut;
            }
        }
        lines.add(new Line(a.x / a.w, a.y / a.w, b.x / b.w, b.y / b.w, width, color));
    }

    private static void label(Camera camera, Matrix4f projection, Vec3 spot, String text, int h, int v, int color) {
        Vector4f p = clip(camera, projection, spot);
        if (p.w < NEAR) {
            return;
        }
        float x = p.x / p.w;
        float y = p.y / p.w;
        if (Math.abs(x) < 1.5f && Math.abs(y) < 1.5f) {
            labels.add(new Label(x, y, text, h, v, color));
        }
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if ((lines.isEmpty() && labels.isEmpty()) || mc.options.hideGui || mc.screen != null) {
            return;
        }
        GuiGraphics g = GuiTextures.onTop(event.getGuiGraphics());
        int w = g.guiWidth();
        int h = g.guiHeight();
        double guiScale = mc.getWindow().getGuiScale();
        g.flush();
        if (!lines.isEmpty()) {
            Matrix4f m = g.pose().last().pose();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            RenderSystem.disableDepthTest();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            // Widths in screen pixels, made thicker at GUI scale 1 so the scales stay easy to see.
            float pixel = (float) (Math.max(1.0, 2.0 / guiScale) / guiScale);
            for (Line l : lines) {
                float x0 = gx(l.x0(), w), y0 = gy(l.y0(), h), x1 = gx(l.x1(), w), y1 = gy(l.y1(), h);
                float dx = x1 - x0, dy = y1 - y0;
                float len = (float) Math.sqrt(dx * dx + dy * dy);
                if (len < 1.0e-4f) {
                    continue;
                }
                float half = l.width() * pixel * 0.5f;
                float nx = -dy / len * half, ny = dx / len * half;
                buffer.addVertex(m, x0 + nx, y0 + ny, 0).setColor(l.color());
                buffer.addVertex(m, x0 - nx, y0 - ny, 0).setColor(l.color());
                buffer.addVertex(m, x1 - nx, y1 - ny, 0).setColor(l.color());
                buffer.addVertex(m, x1 + nx, y1 + ny, 0).setColor(l.color());
            }
            MeshData mesh = buffer.build();
            if (mesh != null) {
                BufferUploader.drawWithShader(mesh);
            }
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
        // Numbers big enough to read even at GUI scale 1.
        Font font = mc.font;
        float scale = (float) Math.max(1.0, 2.0 / guiScale);
        for (Label l : labels) {
            float tw = font.width(l.text());
            float tx = l.h() < 0 ? -tw : l.h() == 0 ? -tw / 2 : 0;
            float ty = l.v() < 0 ? -font.lineHeight : l.v() == 0 ? -font.lineHeight / 2f
                    : 1 + (l.v() - 1) * (font.lineHeight + 1);
            g.pose().pushPose();
            g.pose().translate(gx(l.x(), w), gy(l.y(), h), 0);
            g.pose().scale(scale, scale, 1);
            g.pose().translate(tx, ty, 0);
            g.drawString(font, l.text(), 0, 0, l.color(), true);
            g.pose().popPose();
        }
    }

    private static float gx(float ndc, int w) {
        return (ndc + 1f) * 0.5f * w;
    }

    private static float gy(float ndc, int h) {
        return (1f - ndc) * 0.5f * h;
    }
}
