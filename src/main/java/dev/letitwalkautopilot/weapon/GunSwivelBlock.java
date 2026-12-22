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
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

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

    /** The turret's front, for aiming a turret with no gun: the side square to the axis the placer looks toward. */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide || placer == null || !(level.getBlockEntity(pos) instanceof GunSwivelBlockEntity be)) {
            return;
        }
        if (placer instanceof Player p) {
            be.setOwner(p.getUUID());
        }
        Vec3 look = placer.getViewVector(1.0f);
        Vector3d v = new Vector3d(look.x, look.y, look.z);
        SubLevel on = Sable.HELPER.getContaining(level, pos);
        if (on != null) {
            new Quaterniond(on.logicalPose().orientation()).conjugate().transform(v);   // into the structure's space
        }
        Direction facing = state.getValue(FACING);
        Direction best = null;
        double bestDot = 0.3;
        for (Direction d : Direction.values()) {
            if (d.getAxis() == facing.getAxis()) {
                continue;
            }
            double dot = v.x * d.getStepX() + v.y * d.getStepY() + v.z * d.getStepZ();
            if (dot > bestDot) {
                bestDot = dot;
                best = d;
            }
        }
        if (best != null) {
            be.setForward(best);
        }
    }

    /**
     * Right-click with an empty hand: assembles the turret on the swivel into its own turning part, or folds an
     * assembled one back into blocks (clicking its base or its head).
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty()) {
            return InteractionResult.PASS;
        }
        if (!(level instanceof ServerLevel server)) {
            return InteractionResult.SUCCESS;
        }
        if (!dev.letitwalkautopilot.compat.WalkerOwners.mayUse(server, pos, player)) {
            player.displayClientMessage(Component.translatable("message.letitwalk_autopilot.swivel.claimed"), true);
            return InteractionResult.CONSUME;
        }
        String message = switch (state.getValue(PART)) {
            case WHOLE -> {
                if (level.getBlockEntity(pos) instanceof GunSwivelBlockEntity be) {
                    be.setHeld(false);
                }
                yield TurretAssembly.split(server, pos, true).key();
            }
            case BASE -> level.getBlockEntity(pos) instanceof GunSwivelBlockEntity be ? fold(server, be) : null;
            case HEAD -> {
                GunSwivelBlockEntity base = baseOf(server, pos);
                yield base != null ? fold(server, base) : null;
            }
        };
        if (message != null) {
            player.displayClientMessage(Component.translatable(message), true);
        }
        return InteractionResult.CONSUME;
    }

    private static String fold(ServerLevel level, GunSwivelBlockEntity base) {
        return TurretFold.foldOne(level, base) ? "message.letitwalk_autopilot.swivel.disassembled"
                : "message.letitwalk_autopilot.swivel.failed";
    }

    /** The base swivel turning the turret part this head block is on. */
    @Nullable
    private static GunSwivelBlockEntity baseOf(ServerLevel level, BlockPos head) {
        SubLevel part = Sable.HELPER.getContaining(level, head);
        if (part == null) {
            return null;
        }
        for (GunSwivelBlockEntity s : GunSwivelBlockEntity.LOADED) {
            if (s.getLevel() == level && part.getUniqueId().equals(s.turret())
                    && s.getBlockState().getValue(PART) == Part.BASE) {
                return s;
            }
        }
        return null;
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
