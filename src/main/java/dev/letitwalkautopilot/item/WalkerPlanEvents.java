package dev.letitwalkautopilot.item;

import dev.letitwalkautopilot.block.AutopilotBlocks;
import dev.letitwalkautopilot.blockentity.AutopilotBlockEntity;
import dev.letitwalk.content.WalkerCoreBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * Right-clicking an autopilot, or a Walker Core with an autopilot near it, while holding a Walker Plan gives the plan
 * to that mech. This runs before the block's own click, so the core is not parked by it.
 */
public final class WalkerPlanEvents {
    private static final int CORE_SEARCH = 6;

    @SubscribeEvent
    public void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        ItemStack stack = event.getItemStack();
        if (!stack.is(AutopilotBlocks.WALKER_PLAN.get())) {
            return;
        }
        Level level = event.getLevel();
        AutopilotBlockEntity autopilot = findAutopilot(level, event.getPos());
        if (autopilot == null) {
            return;
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.sidedSuccess(level.isClientSide));
        if (level.isClientSide || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!dev.letitwalkautopilot.compat.WalkerOwners.mayCommand(player.serverLevel(), autopilot.getBlockPos(), player)) {
            player.displayClientMessage(Component.translatable("message.letitwalk_autopilot.not_yours"), true);
            return;
        }
        var plan = WalkerPlanItem.read(stack);
        autopilot.claim(player.serverLevel(), player);   // taking over a wild mech defeats it
        autopilot.applyPlan(plan);
        String message;
        if (plan.patrolNodes().isEmpty() && !plan.isAttack()) {
            message = "Trip cancelled";
        } else if (plan.timeoutSeconds() > 0) {
            message = "Plan given: the mech leaves in " + plan.timeoutSeconds() + " s";
        } else {
            message = "Plan given: the mech is leaving";
        }
        player.displayClientMessage(Component.literal(message), true);
    }

    private static AutopilotBlockEntity findAutopilot(Level level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof AutopilotBlockEntity be) {
            return be;
        }
        if (!(level.getBlockEntity(pos) instanceof WalkerCoreBlockEntity)) {
            return null;
        }
        dev.ryanhcode.sable.sublevel.SubLevel own = dev.ryanhcode.sable.Sable.HELPER.getContaining(level, pos);
        if (own != null) {
            AutopilotBlockEntity found = dev.letitwalkautopilot.util.PlotScan.find(own, AutopilotBlockEntity.class, be -> true);
            if (found != null) {
                return found;
            }
        }
        for (BlockPos p : BlockPos.betweenClosed(pos.offset(-CORE_SEARCH, -CORE_SEARCH, -CORE_SEARCH),
                pos.offset(CORE_SEARCH, CORE_SEARCH, CORE_SEARCH))) {
            if (level.getBlockEntity(p) instanceof AutopilotBlockEntity be) {
                return be;
            }
        }
        return null;
    }
}
