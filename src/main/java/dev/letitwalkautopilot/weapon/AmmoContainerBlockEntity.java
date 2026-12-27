package dev.letitwalkautopilot.weapon;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.ItemStackHandler;

/** One block's share of an ammo container: a few slots that only take walker ammo. */
public class AmmoContainerBlockEntity extends BlockEntity {
    public static final int SLOTS = 8;

    /** A block's worth of slots that only take walker ammo. */
    static class Slots extends ItemStackHandler {
        Slots() {
            super(SLOTS);
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return stack.is(Weapons.WALKER_AMMO);
        }
    }

    private final ItemStackHandler items = new Slots() {
        @Override
        protected void onContentsChanged(int slot) {
            setChanged();
            // Comparators on any block of the container read all of it.
            if (level != null && !level.isClientSide) {
                AmmoContainerBlock.updateComparators(level, AmmoContainerBlock.structure(level, worldPosition));
            }
        }
    };

    public AmmoContainerBlockEntity(BlockPos pos, BlockState state) {
        super(Weapons.AMMO_CONTAINER_BE.get(), pos, state);
    }

    /** Loaded containers on the server, for the weapons that draw from them. */
    static final java.util.Set<AmmoContainerBlockEntity> LOADED =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && !level.isClientSide) {
            LOADED.add(this);
        }
    }

    @Override
    public void setRemoved() {
        LOADED.remove(this);
        super.setRemoved();
    }

    public ItemStackHandler items() {
        return items;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.put("Items", items.serializeNBT(registries));
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("Items")) {
            items.deserializeNBT(registries, tag.getCompound("Items"));
        }
    }
}
