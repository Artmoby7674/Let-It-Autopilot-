package dev.letitwalkautopilot.ant;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

import static dev.letitwalkautopilot.LetItWalkAutopilot.MODID;

/** Registers the Courier Ant and its item. */
public final class CourierAnts {
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);
    public static final DeferredRegister<net.minecraft.world.inventory.MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, MODID);
    public static final Supplier<net.minecraft.world.inventory.MenuType<CourierAntMenu>> MENU =
            MENUS.register("courier_ant", () -> net.neoforged.neoforge.common.extensions.IMenuTypeExtension.create(
                    CourierAntMenu::new));
    public static final DeferredRegister<net.minecraft.world.item.crafting.RecipeSerializer<?>> RECIPES =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, MODID);

    public static final Supplier<net.minecraft.world.item.crafting.RecipeSerializer<CourierAntDyeRecipe>> DYE_RECIPE =
            RECIPES.register("courier_ant_dye", () ->
                    new net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer<>(CourierAntDyeRecipe::new));

    public static final Supplier<EntityType<CourierAnt>> ENTITY = ENTITY_TYPES.register("courier_ant",
            () -> EntityType.Builder.<CourierAnt>of(CourierAnt::new, MobCategory.MISC)
                    .sized(0.6f, 0.35f)
                    .clientTrackingRange(8)
                    .updateInterval(1)
                    .build(MODID + ":courier_ant"));

    public static final DeferredItem<CourierAntItem> ITEM = ITEMS.registerItem("courier_ant",
            CourierAntItem::new, new Item.Properties().stacksTo(16));

    private CourierAnts() {
    }

    public static void register(IEventBus modBus) {
        ENTITY_TYPES.register(modBus);
        ITEMS.register(modBus);
        RECIPES.register(modBus);
        MENUS.register(modBus);
        modBus.addListener(CourierAnts::attributes);
    }

    private static void attributes(EntityAttributeCreationEvent event) {
        event.put(ENTITY.get(), CourierAnt.createAttributes().build());
    }
}
