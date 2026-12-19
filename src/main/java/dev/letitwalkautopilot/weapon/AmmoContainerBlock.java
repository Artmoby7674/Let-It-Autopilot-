package dev.letitwalkautopilot.weapon;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Ammo storage that merges with touching containers like a Create vault: 1 or 2 wide (as tall as it is wide) and up to
 * 3 long (1 wide) or 5 long (2 wide), lying along X or Z with its red-dot end toward whoever placed it. Touching containers that don't fill such a box stay single.
 * Each block holds its own slots; the merged container shows them as one inventory.
 */
public class AmmoContainerBlock extends Block implements EntityBlock {
    /** The way the container's back end (the one with the red dot) faces: toward whoever placed it. */
    public static final net.minecraft.world.level.block.state.properties.DirectionProperty FACING =
            BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty WIDE = BooleanProperty.create("wide");
    public static final EnumProperty<Section> SECTION = EnumProperty.create("section", Section.class);
    public static final BooleanProperty RIGHT = BooleanProperty.create("right");
    public static final BooleanProperty UPPER = BooleanProperty.create("upper");
    /** The biggest container is 2x2x5. */
    static final int MAX_BLOCKS = 20;

    public enum Section implements StringRepresentable {
        /** Both ends in this block: a container one block long. */
        SOLO, FRONT, MIDDLE, BACK;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public AmmoContainerBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.SOUTH).setValue(WIDE, false)
                .setValue(SECTION, Section.SOLO).setValue(RIGHT, false).setValue(UPPER, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, WIDE, SECTION, RIGHT, UPPER);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new AmmoContainerBlockEntity(pos, state);
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moving) {
        super.onPlace(state, level, pos, oldState, moving);
        if (!level.isClientSide && !oldState.is(this)) {
            reform(level, pos);
        }
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moving) {
        if (state.is(newState.getBlock())) {
            super.onRemove(state, level, pos, newState, moving);
            return;
        }
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof AmmoContainerBlockEntity be && !moving) {
            for (int i = 0; i < be.items().getSlots(); i++) {
                Containers.dropItemStack(level, pos.getX(), pos.getY(), pos.getZ(), be.items().getStackInSlot(i));
            }
        }
        super.onRemove(state, level, pos, newState, moving);
        if (!level.isClientSide) {
            for (Direction d : Direction.values()) {
                if (level.getBlockState(pos.relative(d)).is(this)) {
                    reform(level, pos.relative(d));
                }
            }
        }
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (!stack.is(Weapons.WALKER_AMMO)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (!level.isClientSide) {
            ItemStack left = ItemHandlerHelper.insertItemStacked(inventory(level, pos), stack.copy(), false);
            int stored = stack.getCount() - left.getCount();
            if (!player.getAbilities().instabuild) {
                stack.shrink(stored);
            }
            if (stored == 0) {
                player.displayClientMessage(Component.translatable("message.letitwalk_autopilot.ammo_container.full"), true);
            } else {
                report(level, pos, player);
            }
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hit) {
        if (!level.isClientSide) {
            report(level, pos, player);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static void report(Level level, BlockPos pos, Player player) {
        IItemHandler inv = inventory(level, pos);
        int count = 0;
        for (int i = 0; i < inv.getSlots(); i++) {
            count += inv.getStackInSlot(i).getCount();
        }
        player.displayClientMessage(Component.translatable("message.letitwalk_autopilot.ammo_container.count", count), true);
    }

    /** The whole container's slots, as one inventory. */
    public static IItemHandler inventory(Level level, BlockPos pos) {
        List<AmmoContainerBlockEntity> parts = new ArrayList<>();
        for (BlockPos p : structure(level, pos)) {
            if (level.getBlockEntity(p) instanceof AmmoContainerBlockEntity be) {
                parts.add(be);
            }
        }
        return new net.neoforged.neoforge.items.wrapper.CombinedInvWrapper(
                parts.stream().map(AmmoContainerBlockEntity::items).toArray(net.neoforged.neoforge.items.IItemHandlerModifiable[]::new));
    }

    /** The blocks of the container this block belongs to: itself alone unless it is merged. */
    public static List<BlockPos> structure(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof AmmoContainerBlock)
                || !state.getValue(WIDE) && state.getValue(SECTION) == Section.SOLO) {
            return List.of(pos);
        }
        return connected(level, pos, state.getBlock(), MAX_BLOCKS);
    }

    /** Touching containers, up to limit + 1 (more than limit means too many). */
    private static List<BlockPos> connected(Level level, BlockPos start, Block block, int limit) {
        List<BlockPos> found = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> open = new ArrayDeque<>();
        open.add(start.immutable());
        seen.add(start.immutable());
        while (!open.isEmpty() && found.size() <= limit) {
            BlockPos p = open.poll();
            found.add(p);
            for (Direction d : Direction.values()) {
                BlockPos n = p.relative(d);
                if (seen.add(n) && level.getBlockState(n).is(block)) {
                    open.add(n);
                }
            }
        }
        return found;
    }

    /** Merges the containers touching pos into one, if they fill a valid box, or makes them all single. */
    private void reform(Level level, BlockPos pos) {
        List<BlockPos> blocks = connected(level, pos, this, MAX_BLOCKS);
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos p : blocks) {
            minX = Math.min(minX, p.getX()); minY = Math.min(minY, p.getY()); minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX()); maxY = Math.max(maxY, p.getY()); maxZ = Math.max(maxZ, p.getZ());
        }
        int dx = maxX - minX + 1, dy = maxY - minY + 1, dz = maxZ - minZ + 1;
        Direction.Axis axis = shapeAxis(dx, dy, dz, level.getBlockState(pos).getValue(FACING).getAxis());
        boolean valid = blocks.size() <= MAX_BLOCKS && blocks.size() == dx * dy * dz && axis != null;
        Direction facing = valid ? facing(level, pos, blocks, axis) : null;

        for (BlockPos p : blocks) {
            BlockState state = level.getBlockState(p);
            BlockState next;
            if (!valid || blocks.size() == 1) {
                next = state.setValue(WIDE, false).setValue(SECTION, Section.SOLO)
                        .setValue(RIGHT, false).setValue(UPPER, false);
            } else {
                // The models are drawn with the back (red dot) at +Z and turned to face FACING; their +X side,
                // "right", then lies counter-clockwise of FACING.
                int length = axis == Direction.Axis.Z ? dz : dx;
                int along = offset(p, facing, minX, minZ, maxX, maxZ);
                int across = offset(p, facing.getCounterClockWise(), minX, minZ, maxX, maxZ);
                Section section = length == 1 ? Section.SOLO
                        : along == length - 1 ? Section.BACK : along == 0 ? Section.FRONT : Section.MIDDLE;
                next = state.setValue(FACING, facing).setValue(WIDE, dy == 2).setValue(SECTION, section)
                        .setValue(RIGHT, dy == 2 && across == 1).setValue(UPPER, dy == 2 && p.getY() > minY);
            }
            if (next != state) {
                level.setBlock(p, next, Block.UPDATE_CLIENTS);
            }
            level.invalidateCapabilities(p);
        }
    }

    /** How far p is along a direction, from the box's opposite side. */
    private static int offset(BlockPos p, Direction d, int minX, int minZ, int maxX, int maxZ) {
        boolean positive = d.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        return d.getAxis() == Direction.Axis.X ? positive ? p.getX() - minX : maxX - p.getX()
                : positive ? p.getZ() - minZ : maxZ - p.getZ();
    }

    /** Keeps the way an already merged part faces, so adding a block doesn't turn the container around. */
    private static Direction facing(Level level, BlockPos pos, List<BlockPos> blocks, Direction.Axis axis) {
        for (BlockPos p : blocks) {
            BlockState s = level.getBlockState(p);
            if ((s.getValue(WIDE) || s.getValue(SECTION) != Section.SOLO) && s.getValue(FACING).getAxis() == axis) {
                return s.getValue(FACING);
            }
        }
        Direction placed = level.getBlockState(pos).getValue(FACING);
        return placed.getAxis() == axis ? placed : Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE);
    }

    /** The axis a container of this size lies along, or null if it can't be one container. */
    @Nullable
    private static Direction.Axis shapeAxis(int dx, int dy, int dz, Direction.Axis placed) {
        int width = dy;
        if (width > 2) {
            return null;
        }
        Direction.Axis axis;
        if (dx == width && dz == width) {
            axis = placed; // a cube: the way it was placed
        } else if (dx == width) {
            axis = Direction.Axis.Z;
        } else if (dz == width) {
            axis = Direction.Axis.X;
        } else {
            return null;
        }
        int length = axis == Direction.Axis.Z ? dz : dx;
        return length <= (width == 2 ? 5 : 3) ? axis : null;
    }
}
