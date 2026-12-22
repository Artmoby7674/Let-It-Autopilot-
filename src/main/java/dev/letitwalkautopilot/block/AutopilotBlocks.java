package dev.letitwalkautopilot.block;

import dev.letitwalkautopilot.blockentity.AutopilotBlockEntity;
import dev.letitwalkautopilot.item.WalkerPlanItem;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

import static dev.letitwalkautopilot.LetItWalkAutopilot.MODID;

public final class AutopilotBlocks {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MODID);

    /** The autopilot: a single 1x1x1 block. */
    public static final DeferredBlock<AutopilotBlock> AUTOPILOT =
            BLOCKS.register("autopilot", () -> new AutopilotBlock(
                    BlockBehaviour.Properties.of().strength(3.0f).requiresCorrectToolForDrops()));

    public static final DeferredItem<BlockItem> AUTOPILOT_ITEM = ITEMS.registerSimpleBlockItem("autopilot", AUTOPILOT);

    /** The Walker Plan: holds patrol nodes or an attack target for a mech. */
    public static final DeferredItem<WalkerPlanItem> WALKER_PLAN = ITEMS.registerItem("walker_plan",
            WalkerPlanItem::new, new Item.Properties().stacksTo(1));

    /** The Player ID: bound to a player, then put in an autopilot to make it follow only them. */
    public static final DeferredItem<dev.letitwalkautopilot.item.PlayerIdItem> PLAYER_ID = ITEMS.registerItem(
            "player_id", dev.letitwalkautopilot.item.PlayerIdItem::new, new Item.Properties().stacksTo(1));

    public static final Supplier<BlockEntityType<AutopilotBlockEntity>> BLOCK_ENTITY =
            BLOCK_ENTITIES.register("autopilot", () -> BlockEntityType.Builder.of(
                    AutopilotBlockEntity::new, AUTOPILOT.get()).build(null));

    public static final net.minecraft.resources.ResourceKey<net.minecraft.world.item.CreativeModeTab> LIW_TAB =
            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.CREATIVE_MODE_TAB,
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("let_it_walk", "main"));

    private AutopilotBlocks() {
    }

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
    }

    public static void addToCreativeTab(BuildCreativeModeTabContentsEvent event) {
        // In Let it Walk's own tab, after its items, under the addon's banner (see client.CreativeBanner).
        if (event.getTabKey() == LIW_TAB) {
            event.accept(AUTOPILOT_ITEM);
            event.accept(WALKER_PLAN);
            event.accept(PLAYER_ID);
            event.accept(dev.letitwalkautopilot.ant.CourierAnts.ITEM);
            event.accept(dev.letitwalkautopilot.weapon.Weapons.GUN_SWIVEL_ITEM);
            if (net.neoforged.fml.ModList.get().isLoaded("createbigcannons")) {
                event.accept(dev.letitwalkautopilot.compat.cbc.AioShell.ITEM);
            }
            event.accept(dev.letitwalkautopilot.weapon.Weapons.AMMO_CONTAINER_ITEM);
        }
    }
}
