package dev.letitwalkautopilot.weapon;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BehaviourType;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsBoard;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsFormatter;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * One of a gun swivel's two angle limits, set like a Create motor's speed: a value box on the swivel's sides. A swivel
 * turning about a vertical axis has a Left and a Right limit; one turning about a horizontal axis has an Up and a Down
 * limit. Each is how far the turret may turn that way from how it was built, 0 to 359 degrees (360: no limit).
 */
public class SwivelLimit extends ScrollValueBehaviour {
    public static final int MAX = 360;
    /** Before 1.0.11 the most was 180, which meant no limit. */
    private static final int OLD_MAX = 180;
    public static final BehaviourType<SwivelLimit> FIRST = new BehaviourType<>("swivel_limit_first");
    public static final BehaviourType<SwivelLimit> SECOND = new BehaviourType<>("swivel_limit_second");

    private final boolean first;

    public SwivelLimit(SmartBlockEntity be, boolean first) {
        super(Component.empty(), be, new Slot(first));
        this.first = first;
        between(0, MAX);
        value = MAX;
        withFormatter(v -> v >= MAX ? "Free" : v + "°");
    }

    /** Left (first) or Right (second) on a swivel turning about a vertical axis; Up or Down otherwise. */
    public static Component label(BlockState state, boolean first) {
        boolean vertical = state.hasProperty(GunSwivelBlock.FACING)
                && state.getValue(GunSwivelBlock.FACING).getAxis() == Direction.Axis.Y;
        String side = vertical ? (first ? "Left" : "Right") : (first ? "Up" : "Down");
        return Component.literal(side + " limit");
    }

    @Override
    public BehaviourType<?> getType() {
        return first ? FIRST : SECOND;
    }

    /**
     * Create's value-box packet finds the box to change by this id; the default is 0 for every box, so without it
     * both limits share one id and the server always changes the first.
     */
    @Override
    public int netId() {
        return first ? 1 : 2;
    }

    /** The limit in radians, or infinity when free. */
    public double radians() {
        return value >= MAX ? Double.POSITIVE_INFINITY : Math.toRadians(value);
    }

    @Override
    public ValueSettingsBoard createBoard(Player player, BlockHitResult hitResult) {
        setLabel(label(blockEntity.getBlockState(), first));
        return new ValueSettingsBoard(label, MAX, 15, List.of(Component.literal("Degrees")),
                new ValueSettingsFormatter(s -> Component.literal(s.value() >= MAX ? "Free" : s.value() + "°")));
    }

    @Override
    public void write(CompoundTag nbt, HolderLookup.Provider registries, boolean clientPacket) {
        nbt.putInt(first ? "LimitFirst" : "LimitSecond", value);
        nbt.putBoolean("LimitsTo360", true);
    }

    @Override
    public void read(CompoundTag nbt, HolderLookup.Provider registries, boolean clientPacket) {
        String key = first ? "LimitFirst" : "LimitSecond";
        value = nbt.contains(key) ? nbt.getInt(key) : MAX;
        if (!nbt.getBoolean("LimitsTo360") && value >= OLD_MAX) {
            value = MAX;   // saved when 180 meant free: keep it free
        }
        setLabel(label(blockEntity.getBlockState(), first));
    }

    @Override
    public void initialize() {
        super.initialize();
        setLabel(label(blockEntity.getBlockState(), first));
    }

    /**
     * Where the box sits: on each side of the swivel's base (the sides around its axis), the two limits next to each
     * other. On a swivel turning about a vertical axis, Left is on the left as you face the side; on one turning about
     * a horizontal axis, Up is above Down.
     */
    static class Slot extends ValueBoxTransform.Sided {
        private final boolean first;

        Slot(boolean first) {
            this.first = first;
        }

        @Override
        protected Vec3 getSouthLocation() {
            return Vec3.ZERO;   // not used: getLocalOffset is worked out directly
        }

        @Override
        public float getScale() {
            return 0.35f;
        }

        @Override
        public Vec3 getLocalOffset(LevelAccessor level, BlockPos pos, BlockState state) {
            if (!state.hasProperty(GunSwivelBlock.FACING)
                    || state.getValue(GunSwivelBlock.PART) == GunSwivelBlock.Part.HEAD) {
                return null;   // the limits live on the base; the head turns with the turret
            }
            Direction facing = state.getValue(GunSwivelBlock.FACING);
            Direction side = getSide();
            if (side.getAxis() == facing.getAxis()) {
                return null;
            }
            Vec3 out = Vec3.atLowerCornerOf(side.getNormal());
            Vec3 up = Vec3.atLowerCornerOf(facing.getNormal());
            // Across the face: for a vertical axis, the viewer's left; for a horizontal one, world up when it can be.
            Vec3 across;
            if (facing.getAxis() == Direction.Axis.Y) {
                across = new Vec3(0, 1, 0).cross(out).scale(-1);   // left as you look at this side
            } else if (side.getAxis() != Direction.Axis.Y) {
                across = new Vec3(0, 1, 0);
            } else {
                across = up.cross(out);
            }
            double shift = (first ? 3.5 : -3.5) / 16.0;
            return new Vec3(0.5, 0.5, 0.5)
                    .add(out.scale(OUT))                   // in front of the base's slanted struts
                    .add(up.scale(-3.5 / 16))              // level with the base's upper slab
                    .add(across.scale(shift));
        }

        /** How far out from the block's middle the boxes float: past the struts, which reach about 17 pixels. */
        private static final double OUT = 9.6 / 16;

        /** Clicks land on the swivel's side, a little behind the box: compare them across the face only. */
        @Override
        public boolean testHit(LevelAccessor level, BlockPos pos, BlockState state, Vec3 localHit) {
            Vec3 offset = getLocalOffset(level, pos, state);
            if (offset == null || !isSideActive(state, getSide())) {
                return false;
            }
            Vec3 normal = Vec3.atLowerCornerOf(getSide().getNormal());
            Vec3 diff = localHit.subtract(offset);
            diff = diff.subtract(normal.scale(diff.dot(normal)));
            return diff.length() < getScale() * 0.6;
        }

        @Override
        protected boolean isSideActive(BlockState state, Direction direction) {
            return state.hasProperty(GunSwivelBlock.FACING)
                    && state.getValue(GunSwivelBlock.PART) != GunSwivelBlock.Part.HEAD
                    && direction.getAxis() != state.getValue(GunSwivelBlock.FACING).getAxis();
        }
    }
}
