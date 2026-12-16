package dev.letitwalkautopilot.item;

import dev.letitwalkautopilot.path.WalkerPlanData;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * The Walker Plan. Right-click in the air to edit it; right-click an autopilot or a Walker Core to give the plan to
 * that mech (see {@link dev.letitwalkautopilot.item.WalkerPlanEvents}).
 */
public class WalkerPlanItem extends Item {
    public WalkerPlanItem(Properties properties) {
        super(properties);
    }

    /** Reads the plan stored on the item, or an empty plan. */
    public static WalkerPlanData read(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? WalkerPlanData.empty() : WalkerPlanData.fromTag(data.copyTag());
    }

    private static final String EDITING = "Editing";

    /** Stores the plan on the item, keeping the node-placing flag. */
    public static void write(ItemStack stack, WalkerPlanData plan) {
        write(stack, plan, isEditing(stack));
    }

    /** Stores the plan on the item and sets whether right-clicking blocks places nodes. */
    public static void write(ItemStack stack, WalkerPlanData plan, boolean editing) {
        var tag = plan.toTag();
        tag.putBoolean(EDITING, editing);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }

    /** True while the player is placing nodes in the world with this plan. */
    public static boolean isEditing(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBoolean(EDITING);
    }

    /**
     * While placing nodes: right-click a block to add a node there, or right-click an existing node to remove it.
     */
    @Override
    public InteractionResult useOn(UseOnContext context) {
        ItemStack stack = context.getItemInHand();
        if (!isEditing(stack)) {
            return InteractionResult.PASS;
        }
        Level level = context.getLevel();
        if (!level.isClientSide) {
            WalkerPlanData plan = read(stack);
            // Blocks on a mech or other vehicle live in a far-away plot: use where they are in the world.
            var world = dev.letitwalkautopilot.util.Steering.worldCenter(level, context.getClickedPos());
            int x = net.minecraft.util.Mth.floor(world.x);
            int z = net.minecraft.util.Mth.floor(world.z);
            int y = net.minecraft.util.Mth.floor(world.y);
            String message = null;
            for (int i = 0; i < plan.patrolNodes().size(); i++) {
                int[] n = plan.patrolNodes().get(i);
                boolean sameBlock = n[0] == x && n[1] == z && (n.length < 3 || n[2] == y);
                if (sameBlock) {
                    plan.removePatrolNode(i);
                    message = "Node " + (i + 1) + " removed";
                    break;
                }
            }
            if (message == null) {
                plan.addPatrolNode(x, y, z);
                message = "Node " + plan.patrolNodes().size() + " added";
            }
            write(stack, plan, true);
            if (context.getPlayer() != null) {
                context.getPlayer().displayClientMessage(Component.literal(message), true);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (isEditing(stack) && player.isShiftKeyDown()) {
            // Shift + right-click the air: stop placing nodes.
            if (!level.isClientSide) {
                write(stack, read(stack), false);
                player.displayClientMessage(Component.literal("Finished placing nodes"), true);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        if (level.isClientSide) {
            dev.letitwalkautopilot.client.WalkerPlanClient.open(hand, read(stack));
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        WalkerPlanData plan = read(stack);
        if (!plan.patrolNodes().isEmpty()) {
            tooltip.add(Component.literal(plan.patrolNodes().size() + " patrol nodes"
                    + (plan.isPatrol() && !plan.isAttack() ? " (loop)" : "")).withColor(0xA0A0A0));
        }
        if (plan.isAttack()) {
            tooltip.add(Component.literal("Attack " + plan.attackX() + ", " + plan.attackZ() + "  radius "
                    + plan.attackRadius() + "  for " + plan.attackSeconds() + " s").withColor(0xA0A0A0));
        }
        if (isEditing(stack)) {
            tooltip.add(Component.literal("Placing nodes: right-click blocks, Shift + right-click air to finish")
                    .withColor(0xA0A0A0));
        }
        if (plan.timeoutSeconds() > 0) {
            tooltip.add(Component.literal("Leaves after " + plan.timeoutSeconds() + " s").withColor(0xA0A0A0));
        }
        if (plan.patrolNodes().isEmpty() && !plan.isAttack()) {
            tooltip.add(Component.literal("Empty: right-click a mech to stop its trip").withColor(0xA0A0A0));
        }
    }
}
