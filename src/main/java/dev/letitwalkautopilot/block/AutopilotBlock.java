package dev.letitwalkautopilot.block;

import com.mojang.serialization.MapCodec;
import dev.letitwalkautopilot.blockentity.AutopilotBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import dev.letitwalkautopilot.item.PlayerIdItem;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/** The autopilot: a single 1x1x1 block that links to a Walker Core next to it. */
public class AutopilotBlock extends BaseEntityBlock {
    public static final MapCodec<AutopilotBlock> CODEC = simpleCodec(AutopilotBlock::new);

    public AutopilotBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new AutopilotBlockEntity(pos, state);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null
                : createTickerHelper(type, AutopilotBlocks.BLOCK_ENTITY.get(), AutopilotBlockEntity::serverTick);
    }

    /** Right-click with a bound Player ID: puts it in (swapping out any ID already there). */
    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (!(stack.getItem() instanceof PlayerIdItem)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (PlayerIdItem.boundPlayer(stack) == null) {
            if (!level.isClientSide) {
                player.displayClientMessage(Component.translatable("message.letitwalk_autopilot.player_id.blank"), true);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        if (level instanceof net.minecraft.server.level.ServerLevel server
                && !dev.letitwalkautopilot.compat.WalkerOwners.mayCommand(server, pos, player)) {
            player.displayClientMessage(Component.translatable("message.letitwalk_autopilot.not_yours"), true);
            return ItemInteractionResult.FAIL;
        }
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof AutopilotBlockEntity be) {
            ItemStack old = be.swapPlayerId(stack.copyWithCount(1));
            stack.shrink(1);
            if (!old.isEmpty() && !player.getInventory().add(old)) {
                player.drop(old, false);
            }
            player.displayClientMessage(Component.translatable("message.letitwalk_autopilot.player_id.inserted",
                    PlayerIdItem.boundName(be.playerId())), true);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hit) {
        if (level instanceof net.minecraft.server.level.ServerLevel server) {
            if (!dev.letitwalkautopilot.compat.WalkerOwners.mayCommand(server, pos, player)) {
                player.displayClientMessage(Component.translatable("message.letitwalk_autopilot.not_yours"), true);
                return InteractionResult.FAIL;
            }
        }
        // A wild mech stays wild until it is taken over: looking at its screen does not make it anyone's.
        if (level instanceof net.minecraft.server.level.ServerLevel server
                && !(level.getBlockEntity(pos) instanceof AutopilotBlockEntity wild && wild.isWild())) {
            // Whoever first sets up a walker's autopilot owns the walker (until someone pilots it).
            var sub = dev.ryanhcode.sable.Sable.HELPER.getContaining(server, pos);
            BlockPos core = sub == null ? null : dev.letitwalk.walker.WalkerTracker.coreOf(sub);
            if (core != null) {
                dev.letitwalkautopilot.compat.WalkerOwners.claim(server, core, player.getUUID(), false);
            }
        }
        if (player.isShiftKeyDown()) {
            // Shift + right-click with an empty hand: take the Player ID out.
            if (!level.isClientSide && level.getBlockEntity(pos) instanceof AutopilotBlockEntity be
                    && !be.playerId().isEmpty()) {
                ItemStack old = be.swapPlayerId(ItemStack.EMPTY);
                if (!player.getInventory().add(old)) {
                    player.drop(old, false);
                }
                player.displayClientMessage(Component.translatable("message.letitwalk_autopilot.player_id.removed"),
                        true);
                return InteractionResult.SUCCESS;
            }
            if (level.isClientSide && level.getBlockEntity(pos) instanceof AutopilotBlockEntity be
                    && !be.playerId().isEmpty()) {
                return InteractionResult.SUCCESS;
            }
        }
        if (level.isClientSide) {
            dev.letitwalkautopilot.client.AutopilotHud.open(pos);
        }
        return InteractionResult.SUCCESS;
    }

    /** Breaking the autopilot drops its Player ID too. */
    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        List<ItemStack> drops = super.getDrops(state, params);
        if (params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof AutopilotBlockEntity be
                && !be.playerId().isEmpty()) {
            drops = new ArrayList<>(drops);
            drops.add(be.playerId().copy());
        }
        return drops;
    }

    @Override
    protected boolean isSignalSource(BlockState state) {
        return true;
    }

    @Override
    protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        // Minecraft gives the direction from the asking block to this one: the side it touches is the opposite.
        return level.getBlockEntity(pos) instanceof AutopilotBlockEntity be ? be.signalFor(direction.getOpposite()) : 0;
    }

    @Override
    protected int getDirectSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return getSignal(state, level, pos, direction);
    }
}
