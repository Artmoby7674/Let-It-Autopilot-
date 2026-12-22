package dev.letitwalkautopilot.weapon;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BehaviourType;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsBoard;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsFormatter;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** The gun swivel's third value box: the {@link GunType} of the gun sitting on its turret. */
public class GunTypeSetting extends ScrollValueBehaviour {
    public static final BehaviourType<GunTypeSetting> TYPE = new BehaviourType<>("swivel_gun_type");

    public GunTypeSetting(SmartBlockEntity be) {
        super(Component.literal("Gun type"), be, new Slot());
        between(0, GunType.values().length - 1);
        value = 0;
        withFormatter(v -> GunType.of(v).shortName);
    }

    public GunType gunType() {
        return GunType.of(value);
    }

    @Override
    public BehaviourType<?> getType() {
        return TYPE;
    }

    /** Its own id for Create's value-box packet (the limits are 1 and 2). */
    @Override
    public int netId() {
        return 3;
    }

    @Override
    public ValueSettingsBoard createBoard(Player player, BlockHitResult hitResult) {
        return new ValueSettingsBoard(label, GunType.values().length - 1, 1, List.of(Component.literal("Type")),
                new ValueSettingsFormatter(s -> Component.literal(GunType.of(s.value()).title)));
    }

    @Override
    public void write(CompoundTag nbt, HolderLookup.Provider registries, boolean clientPacket) {
        nbt.putInt("GunType", value);
    }

    @Override
    public void read(CompoundTag nbt, HolderLookup.Provider registries, boolean clientPacket) {
        value = GunType.of(nbt.getInt("GunType")).ordinal();
    }

    /** On the same sides as the limits, centred between them and a little toward the head. */
    static class Slot extends SwivelLimit.Slot {
        Slot() {
            super(true);
        }

        @Override
        public Vec3 getLocalOffset(LevelAccessor level, BlockPos pos, BlockState state) {
            if (!state.hasProperty(GunSwivelBlock.FACING)
                    || state.getValue(GunSwivelBlock.PART) == GunSwivelBlock.Part.HEAD) {
                return null;
            }
            Direction facing = state.getValue(GunSwivelBlock.FACING);
            Direction side = getSide();
            if (side.getAxis() == facing.getAxis()) {
                return null;
            }
            Vec3 out = Vec3.atLowerCornerOf(side.getNormal());
            Vec3 up = Vec3.atLowerCornerOf(facing.getNormal());
            return new Vec3(0.5, 0.5, 0.5)
                    .add(out.scale(SwivelLimit.Slot.OUT))
                    .add(up.scale(2.3 / 16));   // above the two limits, which sit level with the base's slab
        }
    }
}
