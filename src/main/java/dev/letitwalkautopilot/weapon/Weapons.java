package dev.letitwalkautopilot.weapon;

import dev.letitwalkautopilot.block.AutopilotBlocks;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;

import java.util.function.Supplier;

/** Walker weapons: the gun swivel, the walker round and the ammo container so far. Registered on the same registers as the other blocks. */
@net.neoforged.fml.common.EventBusSubscriber(modid = "letitwalk_autopilot", bus = net.neoforged.fml.common.EventBusSubscriber.Bus.MOD)
public final class Weapons {
    public static final DeferredBlock<GunSwivelBlock> GUN_SWIVEL = AutopilotBlocks.BLOCKS.register("gun_swivel",
            () -> new GunSwivelBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(3.0f)
                    .sound(SoundType.NETHERITE_BLOCK).requiresCorrectToolForDrops().noOcclusion()));

    public static final DeferredItem<BlockItem> GUN_SWIVEL_ITEM =
            AutopilotBlocks.ITEMS.register("gun_swivel",
                    () -> new GunSwivelItem(GUN_SWIVEL.get(), new Item.Properties()));

    public static final Supplier<BlockEntityType<GunSwivelBlockEntity>> GUN_SWIVEL_BE =
            AutopilotBlocks.BLOCK_ENTITIES.register("gun_swivel", () -> BlockEntityType.Builder.of(
                    GunSwivelBlockEntity::new, GUN_SWIVEL.get()).build(null));

    /** Everything an ammo container takes and turrets fire. */
    public static final TagKey<Item> WALKER_AMMO =
            TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("letitwalk_autopilot", "walker_ammo"));

    public static final DeferredBlock<AmmoContainerBlock> AMMO_CONTAINER = AutopilotBlocks.BLOCKS.register("ammo_container",
            () -> new AmmoContainerBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(3.0f)
                    .sound(SoundType.NETHERITE_BLOCK).requiresCorrectToolForDrops()));

    public static final DeferredItem<BlockItem> AMMO_CONTAINER_ITEM = AutopilotBlocks.ITEMS.register("ammo_container",
            () -> new AmmoContainerItem(AMMO_CONTAINER.get(), new Item.Properties()));

    public static final Supplier<BlockEntityType<AmmoContainerBlockEntity>> AMMO_CONTAINER_BE =
            AutopilotBlocks.BLOCK_ENTITIES.register("ammo_container", () -> BlockEntityType.Builder.of(
                    AmmoContainerBlockEntity::new, AMMO_CONTAINER.get()).build(null));

    private static final net.neoforged.neoforge.registries.DeferredRegister<com.simibubi.create.api.contraption.storage.item.MountedItemStorageType<?>>
            STORAGE_TYPES = net.neoforged.neoforge.registries.DeferredRegister.create(
                    com.simibubi.create.api.registry.CreateRegistries.MOUNTED_ITEM_STORAGE_TYPE, "letitwalk_autopilot");

    /** An ammo container's slots on a moving Create contraption. */
    public static final Supplier<AmmoContainerMountedStorage.Type> AMMO_CONTAINER_STORAGE =
            STORAGE_TYPES.register("ammo_container", AmmoContainerMountedStorage.Type::new);

    private Weapons() {
    }

    public static void register(net.neoforged.bus.api.IEventBus modBus) {
        STORAGE_TYPES.register(modBus);
    }

    /** Create's own lists of blocks: storage that works on contraptions, and inventories spread over many blocks. */
    @net.neoforged.bus.api.SubscribeEvent
    public static void onCommonSetup(net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            com.simibubi.create.api.contraption.storage.item.MountedItemStorageType.REGISTRY.register(
                    AMMO_CONTAINER.get(), AMMO_CONTAINER_STORAGE.get());
            com.simibubi.create.api.packager.InventoryIdentifier.REGISTRY.register(AMMO_CONTAINER.get(),
                    (level, state, face) -> AmmoContainerBlock.identify(level, face.getPos()));
        });
    }

    /** Touching this class registers its entries; call before the registers are added to the mod bus. */
    public static void init() {
    }

    /** Hoppers, funnels and chutes see the whole merged container through any of its blocks. */
    @net.neoforged.bus.api.SubscribeEvent
    public static void registerCapabilities(net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
                AMMO_CONTAINER_BE.get(), (be, side) -> AmmoContainerBlock.inventory(be.getLevel(), be.getBlockPos()));
    }
}
