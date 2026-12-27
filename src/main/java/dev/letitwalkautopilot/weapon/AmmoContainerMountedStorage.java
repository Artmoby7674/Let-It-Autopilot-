package dev.letitwalkautopilot.weapon;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.api.contraption.storage.item.MountedItemStorageType;
import com.simibubi.create.api.contraption.storage.item.WrapperMountedItemStorage;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.foundation.codec.CreateCodecs;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.Nullable;

/**
 * One ammo container block's slots while it rides a Create contraption (train, piston, bearing): still only walker
 * ammo, reachable by the contraption's interfaces, funnels and actors, and put back in the block when it stops.
 */
public class AmmoContainerMountedStorage extends WrapperMountedItemStorage<ItemStackHandler> {
    public static final MapCodec<AmmoContainerMountedStorage> CODEC = CreateCodecs.ITEM_STACK_HANDLER
            .xmap(AmmoContainerMountedStorage::new, storage -> storage.wrapped).fieldOf("value");

    /** Takes a copy of {@code from}: the block's own slots are left alone. */
    AmmoContainerMountedStorage(ItemStackHandler from) {
        super(Weapons.AMMO_CONTAINER_STORAGE.get(), new AmmoContainerBlockEntity.Slots());
        copy(from, wrapped);
    }

    private static void copy(ItemStackHandler from, ItemStackHandler to) {
        for (int i = 0; i < Math.min(from.getSlots(), to.getSlots()); i++) {
            to.setStackInSlot(i, from.getStackInSlot(i).copy());
        }
    }

    @Override
    public void unmount(Level level, BlockState state, BlockPos pos, @Nullable BlockEntity be) {
        if (be instanceof AmmoContainerBlockEntity container) {
            copy(wrapped, container.items());
        }
    }

    /** No menu, like the block itself. */
    @Override
    public boolean handleInteraction(ServerPlayer player, Contraption contraption, StructureBlockInfo info) {
        return false;
    }

    public static class Type extends MountedItemStorageType<AmmoContainerMountedStorage> {
        public Type() {
            super(AmmoContainerMountedStorage.CODEC);
        }

        @Nullable
        @Override
        public AmmoContainerMountedStorage mount(Level level, BlockState state, BlockPos pos, @Nullable BlockEntity be) {
            return be instanceof AmmoContainerBlockEntity container ? new AmmoContainerMountedStorage(container.items()) : null;
        }
    }
}
