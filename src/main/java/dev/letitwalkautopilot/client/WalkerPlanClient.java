package dev.letitwalkautopilot.client;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.block.AutopilotBlocks;
import dev.letitwalkautopilot.item.WalkerPlanItem;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.letitwalkautopilot.path.WalkerPlanData;
import com.simibubi.create.AllSpecialTextures;
import net.createmod.catnip.outliner.Outliner;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

/**
 * Client side of the Walker Plan: opens the editor, sends the result to the server, and draws the plan in the world
 * while a Walker Plan is held. Nodes are white boxes; the links between them are gray.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class WalkerPlanClient {
    private static final int NODE_COLOR = 0xFFFFFF;
    private static final int LINK_COLOR = 0x8A8A8A;
    private static final float LINE_WIDTH = 1 / 14f;
    private static final double NODE_SIZE = 0.3125;
    private static final int CIRCLE_SEGMENTS = 32;

    private WalkerPlanClient() {
    }

    public static void open(InteractionHand hand, WalkerPlanData plan) {
        Minecraft.getInstance().setScreen(new WalkerPlanScreen(plan,
                edited -> send(hand, edited, false),
                edited -> {
                    send(hand, edited, true);
                    var player = Minecraft.getInstance().player;
                    if (player != null) {
                        player.displayClientMessage(Component.literal(
                                "Right-click blocks to place nodes. Right-click a node to remove it. "
                                        + "Shift + right-click air to finish."), false);
                    }
                }));
    }

    private static void send(InteractionHand hand, WalkerPlanData plan, boolean editing) {
        PacketDistributor.sendToServer(new AutopilotNetwork.SavePlanPayload(hand.ordinal(), plan.toTag(), editing));
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return;
        }
        ItemStack stack = mc.player.getMainHandItem();
        if (!stack.is(AutopilotBlocks.WALKER_PLAN.get())) {
            stack = mc.player.getOffhandItem();
            if (!stack.is(AutopilotBlocks.WALKER_PLAN.get())) {
                return;
            }
        }
        draw(mc.level, WalkerPlanItem.read(stack));
    }

    /**
     * Re-shows every outline each tick; the Outliner fades out any that stop being shown. Like Create: Automatics'
     * Trip Plan: a little white box on top of each clicked block, joined by a thin 3D line, but gray.
     */
    private static void draw(Level level, WalkerPlanData plan) {
        Outliner outliner = Outliner.getInstance();
        List<Vec3> points = new ArrayList<>();
        for (int[] node : plan.patrolNodes()) {
            points.add(node.length > 2 && node[2] != WalkerPlanData.NO_Y
                    ? new Vec3(node[0] + 0.5, node[2] + 1.5, node[1] + 0.5)   // centre of the block above the click
                    : ground(level, node[0], node[1]));
        }
        for (int i = 0; i + 1 < points.size(); i++) {
            outliner.showLine("letitwalk_plan_link_" + i, points.get(i), points.get(i + 1))
                    .colored(LINK_COLOR).lineWidth(LINE_WIDTH);
        }
        if (plan.isPatrol() && !plan.isAttack()) {
            // Patrols loop: link the last node back to the first.
            outliner.showLine("letitwalk_plan_loop", points.get(points.size() - 1), points.get(0))
                    .colored(LINK_COLOR).lineWidth(LINE_WIDTH);
        }
        for (int i = 0; i < points.size(); i++) {
            // Faces filled with Create's faint white glue texture, which is what makes the boxes read as white.
            outliner.showAABB("letitwalk_plan_node_" + i, centeredBox(points.get(i), NODE_SIZE))
                    .colored(NODE_COLOR)
                    .withFaceTextures(AllSpecialTextures.GLUE, AllSpecialTextures.GLUE)
                    .disableLineNormals()
                    .lineWidth(LINE_WIDTH);
        }
        if (plan.isAttack()) {
            Vec3 t = ground(level, plan.attackX(), plan.attackZ());
            if (!points.isEmpty()) {
                outliner.showLine("letitwalk_plan_to_target", points.get(points.size() - 1), t)
                        .colored(LINK_COLOR).lineWidth(LINE_WIDTH);
            }
            outliner.showAABB("letitwalk_plan_target", centeredBox(t, NODE_SIZE * 2))
                    .colored(NODE_COLOR)
                    .withFaceTextures(AllSpecialTextures.GLUE, AllSpecialTextures.GLUE)
                    .disableLineNormals()
                    .lineWidth(LINE_WIDTH);
            double r = plan.attackRadius();
            for (int i = 0; i < CIRCLE_SEGMENTS; i++) {
                double a0 = Math.PI * 2 * i / CIRCLE_SEGMENTS;
                double a1 = Math.PI * 2 * (i + 1) / CIRCLE_SEGMENTS;
                Vec3 p0 = new Vec3(t.x + Math.cos(a0) * r, t.y, t.z + Math.sin(a0) * r);
                Vec3 p1 = new Vec3(t.x + Math.cos(a1) * r, t.y, t.z + Math.sin(a1) * r);
                outliner.showLine("letitwalk_plan_circle_" + i, p0, p1).colored(LINK_COLOR).lineWidth(LINE_WIDTH);
            }
        }
    }

    private static AABB centeredBox(Vec3 c, double size) {
        double h = size * 0.5;
        return new AABB(c.x - h, c.y - h, c.z - h, c.x + h, c.y + h, c.z + h);
    }

    /** The top of the ground at a column, so nodes sit on the surface. */
    private static Vec3 ground(Level level, int x, int z) {
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        return new Vec3(x + 0.5, y + 0.5, z + 0.5);
    }
}
