package dev.letitwalkautopilot.weapon;

import com.simibubi.create.api.packager.InventoryIdentifier;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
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
import net.minecraft.world.item.context.UseOnContext;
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
import net.minecraft.world.level.levelgen.structure.BoundingBox;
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
 * Ammo storage that merges like a Create vault: 1 or 2 wide (as tall as it is wide) and up to 3 long (1 wide) or 5
 * long (2 wide), lying along X or Z with its red-dot end toward whoever placed it. Each block's state says where it
 * sits in its container, so a container knows its own blocks: a new block joins only if the result is still a valid
 * box, and full containers next to each other stay apart. Placing one on the end of a 2-wide container adds a whole
 * 2x2 layer (see AmmoContainerItem).
 * Each block holds its own slots; the merged container shows them as one inventory.
 */
public class AmmoContainerBlock extends Block implements EntityBlock, IWrenchable {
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

    /** Set while a whole layer is being placed, so the blocks merge once, when all four are in. */
    static boolean placingLayer;

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moving) {
        super.onPlace(state, level, pos, oldState, moving);
        // Only a new single block looks for a container to join; merged blocks being moved keep their place.
        if (!level.isClientSide && !oldState.is(this) && single(state) && !placingLayer) {
            merge(level, pos);
        } else if (!level.isClientSide && !oldState.is(this) && !single(state)) {
            // Set down by a contraption, perhaps turned on its side: checked once the whole container is there.
            level.scheduleTick(pos, this, 2);
        }
    }

    /** A part of this container went away: if it is now incomplete, its blocks come apart and merge again. */
    @Override
    protected void tick(BlockState state, net.minecraft.server.level.ServerLevel level, BlockPos pos,
                        net.minecraft.util.RandomSource random) {
        if (single(state) || intact(level, pos, state)) {
            return;
        }
        // The rest of the broken container: touching merged blocks of the same kind that are not whole either
        // (a whole container next to it is left alone).
        List<BlockPos> left = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> open = new ArrayDeque<>();
        open.add(pos.immutable());
        seen.add(pos.immutable());
        while (!open.isEmpty() && left.size() < MAX_BLOCKS) {
            BlockPos p = open.poll();
            BlockState s = level.getBlockState(p);
            if (s.is(this) && !single(s) && s.getValue(FACING) == state.getValue(FACING)
                    && s.getValue(WIDE) == state.getValue(WIDE) && !intact(level, p, s)) {
                left.add(p);
                for (Direction d : Direction.values()) {
                    if (seen.add(p.relative(d))) {
                        open.add(p.relative(d));
                    }
                }
                level.setBlock(p, s.setValue(WIDE, false).setValue(SECTION, Section.SOLO).setValue(RIGHT, false)
                        .setValue(UPPER, false), Block.UPDATE_CLIENTS);
                level.invalidateCapabilities(p);
            }
        }
        for (BlockPos p : left) {
            if (single(level.getBlockState(p))) {
                merge(level, p);
            }
        }
        updateComparators(level, left);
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
        if (!level.isClientSide && !single(state)) {
            // Checked a moment later: when a walker assembles, the whole container moves at once and stays whole.
            for (BlockPos p : expected(level, pos, state)) {
                if (!p.equals(pos) && level.getBlockState(p).is(this)) {
                    level.scheduleTick(p, this, 2);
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
            }
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected boolean hasAnalogOutputSignal(BlockState state) {
        return true;
    }

    /** How full the whole container is, whichever of its blocks is read. */
    @Override
    protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos) {
        return ItemHandlerHelper.calcRedstoneFromInventory(inventory(level, pos));
    }

    static void updateComparators(Level level, List<BlockPos> blocks) {
        for (BlockPos p : blocks) {
            level.updateNeighbourForOutputSignal(p, level.getBlockState(p).getBlock());
        }
    }

    /**
     * A wrench on the top or bottom turns the container: a quarter turn if it still fits the same spot, else end for
     * end. (Sneaking picks the clicked block up, as with any Create block.)
     */
    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        if (context.getClickedFace().getAxis().isHorizontal()) {
            return InteractionResult.PASS;
        }
        Level level = context.getLevel();
        if (!level.isClientSide) {
            List<BlockPos> blocks = structure(level, context.getClickedPos());
            BoundingBox box = bounds(blocks);
            Direction facing = state.getValue(FACING);
            shape(level, blocks, box.getXSpan() == box.getZSpan() ? facing.getClockWise() : facing.getOpposite());
            IWrenchable.playRotateSound(level, context.getClickedPos());
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static BoundingBox bounds(List<BlockPos> blocks) {
        return BoundingBox.encapsulatingPositions(blocks).orElseThrow();
    }

    /** Tells Create's stock network that all blocks of a container are the same inventory, so it is counted once. */
    static InventoryIdentifier identify(Level level, BlockPos pos) {
        return new InventoryIdentifier.Bounds(bounds(structure(level, pos)));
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

    static boolean single(BlockState state) {
        return !state.getValue(WIDE) && state.getValue(SECTION) == Section.SOLO;
    }

    /** The blocks of the container this block belongs to: itself alone unless it is merged (and whole). */
    public static List<BlockPos> structure(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof AmmoContainerBlock) || single(state) || !intact(level, pos, state)) {
            return List.of(pos);
        }
        return expected(level, pos, state);
    }

    /** Whether every block the state says belongs to its container is there and agrees. */
    private static boolean intact(Level level, BlockPos pos, BlockState state) {
        List<BlockPos> all = expected(level, pos, state);
        if (all.isEmpty()) {
            return false;
        }
        for (BlockPos p : all) {
            BlockState s = level.getBlockState(p);
            if (!(s.getBlock() instanceof AmmoContainerBlock) || s.getValue(FACING) != state.getValue(FACING)
                    || s.getValue(WIDE) != state.getValue(WIDE) || single(s) && all.size() > 1) {
                return false;
            }
        }
        return true;
    }

    /**
     * The container's blocks as this block's state describes them: along its facing from the FRONT end to the BACK
     * end, and for a wide one the block beside and above or below each. Empty if the state can't be followed.
     */
    private static List<BlockPos> expected(Level level, BlockPos pos, BlockState state) {
        if (state.getValue(SECTION) != Section.SOLO) {
            return walk(level, pos, state);
        }
        List<BlockPos> line = new ArrayList<>();
        line.add(pos.immutable());
        return widen(line, state);
    }

    private static List<BlockPos> widen(List<BlockPos> line, BlockState state) {
        if (!state.getValue(WIDE)) {
            return line;
        }
        Direction f = state.getValue(FACING);
        Direction across = state.getValue(RIGHT) ? f.getClockWise() : f.getCounterClockWise();
        Direction up = state.getValue(UPPER) ? Direction.DOWN : Direction.UP;
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos p : line) {
            out.add(p);
            out.add(p.relative(across));
            out.add(p.relative(up));
            out.add(p.relative(across).relative(up));
        }
        return out;
    }

    private static List<BlockPos> walk(Level level, BlockPos pos, BlockState state) {
        Direction f = state.getValue(FACING);
        List<BlockPos> line = new ArrayList<>();
        line.add(pos.immutable());
        int max = state.getValue(WIDE) ? 5 : 3;
        // Toward the FRONT end (against FACING).
        Section sec = state.getValue(SECTION);
        BlockPos p = pos;
        while (sec != Section.FRONT) {
            p = p.relative(f.getOpposite());
            BlockState s = level.getBlockState(p);
            if (!(s.getBlock() instanceof AmmoContainerBlock) || s.getValue(FACING) != f || line.size() >= max) {
                return List.of();
            }
            line.add(p.immutable());
            sec = s.getValue(SECTION);
            if (sec == Section.BACK || sec == Section.SOLO) {
                return List.of();
            }
        }
        // Toward the BACK end.
        sec = state.getValue(SECTION);
        p = pos;
        while (sec != Section.BACK) {
            p = p.relative(f);
            BlockState s = level.getBlockState(p);
            if (!(s.getBlock() instanceof AmmoContainerBlock) || s.getValue(FACING) != f || line.size() >= max) {
                return List.of();
            }
            line.add(p.immutable());
            sec = s.getValue(SECTION);
            if (sec == Section.FRONT || sec == Section.SOLO) {
                return List.of();
            }
        }
        return widen(line, state);
    }

    /**
     * A new single block at pos joins the biggest valid container it can: a box holding it, made only of single
     * blocks and whole containers. Nothing changes if no such box is bigger than the block itself.
     */
    private void merge(Level level, BlockPos pos) {
        Direction placed = level.getBlockState(pos).getValue(FACING);
        List<BlockPos> best = null;
        Direction.Axis bestAxis = null;
        for (Direction.Axis axis : new Direction.Axis[]{placed.getAxis(),
                placed.getAxis() == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X}) {
            Direction alongDir = Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE);
            Direction acrossDir = alongDir.getClockWise();
            for (int w = 1; w <= 2; w++) {
                for (int len = 1; len <= (w == 2 ? 5 : 3); len++) {
                    if (w * w * len <= 1 || best != null && w * w * len <= best.size()) {
                        continue;
                    }
                    for (int a = 0; a < len; a++) {
                        for (int c = 0; c < w; c++) {
                            for (int u = 0; u < w; u++) {
                                BlockPos min = pos.relative(alongDir, -a).relative(acrossDir, -c).below(u);
                                List<BlockPos> box = new ArrayList<>();
                                for (int i = 0; i < len; i++) {
                                    for (int j = 0; j < w; j++) {
                                        for (int k = 0; k < w; k++) {
                                            box.add(min.relative(alongDir, i).relative(acrossDir, j).above(k));
                                        }
                                    }
                                }
                                if (fits(level, box)) {
                                    best = box;
                                    bestAxis = axis;
                                }
                            }
                        }
                    }
                }
            }
        }
        if (best != null) {
            shape(level, best, facing(level, pos, best, bestAxis));
        }
    }

    /** Merges a single block at pos into the biggest container it can join (after a layer is placed). */
    void mergeAt(Level level, BlockPos pos) {
        if (single(level.getBlockState(pos))) {
            merge(level, pos);
        }
    }

    /** Whether every block of the box is a single container or part of a whole container inside the box. */
    private boolean fits(Level level, List<BlockPos> box) {
        Set<BlockPos> in = new HashSet<>(box);
        for (BlockPos p : box) {
            BlockState s = level.getBlockState(p);
            if (!s.is(this)) {
                return false;
            }
            if (!single(s)) {
                List<BlockPos> whole = structure(level, p);
                if (whole.size() <= 1 || !in.containsAll(whole)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Sets the states of a container filling this box, its back end toward {@code facing}. */
    private void shape(Level level, List<BlockPos> blocks, Direction facing) {
        Direction.Axis axis = facing.getAxis();
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos p : blocks) {
            minX = Math.min(minX, p.getX()); minY = Math.min(minY, p.getY()); minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX()); maxY = Math.max(maxY, p.getY()); maxZ = Math.max(maxZ, p.getZ());
        }
        int dx = maxX - minX + 1, dy = maxY - minY + 1, dz = maxZ - minZ + 1;
        for (BlockPos p : blocks) {
            BlockState state = level.getBlockState(p);
            // The models are drawn with the back (red dot) at +Z and turned to face FACING; their +X side,
            // "right", then lies counter-clockwise of FACING.
            int length = axis == Direction.Axis.Z ? dz : dx;
            int along = offset(p, facing, minX, minZ, maxX, maxZ);
            int across = offset(p, facing.getCounterClockWise(), minX, minZ, maxX, maxZ);
            Section section = length == 1 ? Section.SOLO
                    : along == length - 1 ? Section.BACK : along == 0 ? Section.FRONT : Section.MIDDLE;
            BlockState next = state.setValue(FACING, facing).setValue(WIDE, dy == 2).setValue(SECTION, section)
                    .setValue(RIGHT, dy == 2 && across == 1).setValue(UPPER, dy == 2 && p.getY() > minY);
            if (next != state) {
                level.setBlock(p, next, Block.UPDATE_CLIENTS);
            }
            level.invalidateCapabilities(p);
        }
        updateComparators(level, blocks);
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

}
