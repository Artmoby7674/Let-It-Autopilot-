package dev.letitwalkautopilot.ant;

import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

/** One Courier Ant and one dye, anywhere in the grid: the ant's back takes the dye's colour. */
public class CourierAntDyeRecipe extends CustomRecipe {
    public CourierAntDyeRecipe(CraftingBookCategory category) {
        super(category);
    }

    private static ItemStack[] find(CraftingInput input) {
        ItemStack ant = ItemStack.EMPTY;
        ItemStack dye = ItemStack.EMPTY;
        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (stack.is(CourierAnts.ITEM.get()) && ant.isEmpty()) {
                ant = stack;
            } else if (stack.getItem() instanceof DyeItem && dye.isEmpty()) {
                dye = stack;
            } else {
                return null;
            }
        }
        return ant.isEmpty() || dye.isEmpty() ? null : new ItemStack[]{ant, dye};
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return find(input) != null;
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
        ItemStack[] found = find(input);
        if (found == null) {
            return ItemStack.EMPTY;
        }
        return CourierAntItem.dyed(found[0], ((DyeItem) found[1].getItem()).getDyeColor().getId());
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return CourierAnts.DYE_RECIPE.get();
    }
}
