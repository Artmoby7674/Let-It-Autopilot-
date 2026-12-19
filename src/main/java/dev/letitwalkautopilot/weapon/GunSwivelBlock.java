package dev.letitwalkautopilot.weapon;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.Map;

/**
 * A turret bearing that turns on one axis: the axis it faces (the side it was placed against points away from it).
 * Built, it is one block (WHOLE). When it ends up on a Sable structure (a walker as it assembles, or a ship), it
 * splits in two: the BASE stays with the structure and the HEAD, with everything built on top of it, becomes its own
 * part turned by a motor. Only the top face carries the turret; nothing hangs off its sides.
 */
public class GunSwivelBlock extends DirectionalBlock implements EntityBlock {
    public static final MapCodec<GunSwivelBlock> CODEC = simpleCodec(GunSwivelBlock::new);
    public static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);

    /** Base is 0-6 pixels from the mounting face, head 6-16 (as modelled). */
    private static final Map<Direction, VoxelShape> WHOLE = shapes(0, 16);
    private static final Map<Direction, VoxelShape> BASE = shapes(0, 6);
    private static final Map<Direction, VoxelShape> HEAD = shapes(6, 16);

    public enum Part implements StringRepresentable {
        WHOLE, BASE, HEAD;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public GunSwivelBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.UP).setValue(PART, Part.WHOLE));
    }

    @Override
    protected MapCodec<? extends DirectionalBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getClickedFace());
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        Direction facing = state.getValue(FACING);
        return switch (state.getValue(PART)) {
            case WHOLE -> WHOLE.get(facing);
            case BASE -> BASE.get(facing);
            case HEAD -> HEAD.get(facing);
        };
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (!state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof GunSwivelBlockEntity be) {
            be.release();
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new GunSwivelBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                  BlockEntityType<T> type) {
        return level.isClientSide || type != Weapons.GUN_SWIVEL_BE.get() ? null
                : (l, p, s, be) -> ((GunSwivelBlockEntity) be).serverTick();
    }

    /** A 14x14 slab from {@code from} to {@code to} pixels along each facing, measured from the mounting side. */
    private static Map<Direction, VoxelShape> shapes(int from, int to) {
        Map<Direction, VoxelShape> map = new EnumMap<>(Direction.class);
        for (Direction d : Direction.values()) {
            double a = d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? from : 16 - to;
            double b = d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? to : 16 - from;
            map.put(d, switch (d.getAxis()) {
                case X -> Block.box(a, 1, 1, b, 15, 15);
                case Y -> Block.box(1, a, 1, 15, b, 15);
                case Z -> Block.box(1, 1, a, 15, 15, b);
            });
        }
        return map;
    }

}
