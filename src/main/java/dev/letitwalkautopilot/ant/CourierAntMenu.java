package dev.letitwalkautopilot.ant;

import com.simibubi.create.content.logistics.box.PackageItem;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * The Courier Ant's menu: the package it carries (one slot) and the player's inventory, so a package can be taken
 * off its back or given to it. Its name (the address) is edited in the screen's title bar.
 * <p>
 * Layout, in screen pixels: package slot at 79,28 in the main panel (184 x 88 at 0,0); below it the inventory panel
 * (176 x 108 at 4,96, shaped like Create's), slots from 12,114 and the hotbar at 12,172.
 */
public class CourierAntMenu extends AbstractContainerMenu {
    public static final int PACKAGE_X = 79;
    public static final int PACKAGE_Y = 28;
    public static final int INVENTORY_PANEL_X = 4;
    public static final int INVENTORY_PANEL_Y = 96;
    public static final int INVENTORY_X = INVENTORY_PANEL_X + 8;
    /** Slot positions of the vanilla inventory part (generic_54.png): items 14 below its top edge, hotbar 72. */
    public static final int INVENTORY_Y = INVENTORY_PANEL_Y + 14;
    public static final int HOTBAR_Y = INVENTORY_Y + 58;

    public final CourierAnt ant;

    /** Client side: the ant comes from the entity id the server sent. */
    public CourierAntMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        this(id, inventory, inventory.player.level().getEntity(buf.readVarInt()) instanceof CourierAnt a ? a : null);
    }

    public CourierAntMenu(int id, Inventory inventory, CourierAnt ant) {
        super(CourierAnts.MENU.get(), id);
        this.ant = ant;
        addSlot(new Slot(new Cargo(ant), 0, PACKAGE_X, PACKAGE_Y) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return PackageItem.isPackage(stack);
            }

            @Override
            public int getMaxStackSize() {
                return 1;
            }
        });
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(inventory, col + row * 9 + 9, INVENTORY_X + col * 18, INVENTORY_Y + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(inventory, col, INVENTORY_X + col * 18, HOTBAR_Y));
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return ant != null && ant.isAlive() && player.distanceToSqr(ant) < 8 * 8;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        if (index == 0) {
            if (!moveItemStackTo(stack, 1, slots.size(), true)) {
                return ItemStack.EMPTY;
            }
        } else if (!PackageItem.isPackage(stack) || !moveItemStackTo(stack, 0, 1, false)) {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        return copy;
    }

    /** One-slot container backed by what the ant carries. */
    private record Cargo(CourierAnt ant) implements Container {
        @Override
        public int getContainerSize() {
            return 1;
        }

        @Override
        public boolean isEmpty() {
            return ant == null || ant.getCarried().isEmpty();
        }

        @Override
        public ItemStack getItem(int slot) {
            return ant == null ? ItemStack.EMPTY : ant.getCarried();
        }

        @Override
        public ItemStack removeItem(int slot, int amount) {
            ItemStack carried = getItem(slot);
            if (carried.isEmpty() || amount <= 0) {
                return ItemStack.EMPTY;
            }
            ItemStack taken = carried.copyWithCount(Math.min(amount, carried.getCount()));
            ItemStack rest = carried.copyWithCount(carried.getCount() - taken.getCount());
            ant.setCarried(rest);
            return taken;
        }

        @Override
        public ItemStack removeItemNoUpdate(int slot) {
            ItemStack carried = getItem(slot);
            if (ant != null) {
                ant.setCarried(ItemStack.EMPTY);
            }
            return carried;
        }

        @Override
        public void setItem(int slot, ItemStack stack) {
            if (ant != null) {
                ant.setCarried(stack.copy());
            }
        }

        @Override
        public int getMaxStackSize() {
            return 1;
        }

        @Override
        public void setChanged() {
        }

        @Override
        public boolean stillValid(Player player) {
            return ant != null && ant.isAlive();
        }

        @Override
        public void clearContent() {
            setItem(0, ItemStack.EMPTY);
        }
    }
}
