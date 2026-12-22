package dev.letitwalkautopilot.compat.cbc;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.block.AutopilotBlocks;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

/**
 * The AIO Shell: a Create Big Cannons solid shot with its propellant built in, as strong as 8 powder charges. Loaded
 * like any CBC munition (by hand, cannon loaders or Create's mechanical arms), on its own in the cannon. It is the one
 * CBC munition the sights predict, from its fixed muzzle speed, without a shot first. Only registered when Create Big
 * Cannons is installed: this class and the others in this package touch CBC's classes.
 */
public final class AioShell {
    /** As fast as 8 CBC powder charges (strength 2 each): blocks a tick. */
    public static final float SPEED = 16f;
    /** CBC's solid shot in flight: share of speed kept a tick, and fall a tick. */
    public static final float DRAG = 0.99f;
    public static final float GRAVITY = 0.05f;

    private static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(Registries.ENTITY_TYPE, LetItWalkAutopilot.MODID);

    public static DeferredBlock<AioShellBlock> BLOCK;
    public static DeferredItem<BlockItem> ITEM;
    public static Supplier<EntityType<AioShellProjectile>> ENTITY;

    private AioShell() {
    }

    public static void register(IEventBus modBus) {
        BLOCK = AutopilotBlocks.BLOCKS.register("aio_shell", () -> new AioShellBlock(BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL).strength(1.5f).sound(SoundType.METAL).noOcclusion()));
        ITEM = AutopilotBlocks.ITEMS.register("aio_shell", () -> new BlockItem(BLOCK.get(), new Item.Properties().stacksTo(16)));
        ENTITY = ENTITIES.register("aio_shell", () -> EntityType.Builder
                .<AioShellProjectile>of(AioShellProjectile::new, MobCategory.MISC)
                .sized(0.8f, 0.8f).fireImmune().clientTrackingRange(16).updateInterval(1)
                .setShouldReceiveVelocityUpdates(false).build("aio_shell"));   // as CBC's own shells
        ENTITIES.register(modBus);
        // CBC only reads a shell's munition properties (its built-in charge, its damage) for shell types registered
        // with a handler: without this the AIO Shell fired with no charge and hit with no force.
        modBus.addListener((net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent e) -> e.enqueueWork(() ->
                rbasamoyai.createbigcannons.munitions.config.MunitionPropertiesHandler.registerProjectileHandler(
                        ENTITY.get(),
                        rbasamoyai.createbigcannons.index.CBCMunitionPropertiesHandlers.INERT_BIG_CANNON_PROJECTILE)));
    }
}
