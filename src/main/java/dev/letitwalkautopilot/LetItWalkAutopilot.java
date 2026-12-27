package dev.letitwalkautopilot;

import com.mojang.logging.LogUtils;
import dev.letitwalkautopilot.block.AutopilotBlocks;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import dev.letitwalkautopilot.spawn.MechSpawner;
import dev.letitwalkautopilot.util.ForceLoad;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

@Mod(LetItWalkAutopilot.MODID)
public final class LetItWalkAutopilot {
    public static final String MODID = "letitwalk_autopilot";
    public static final Logger LOGGER = LogUtils.getLogger();

    public LetItWalkAutopilot(IEventBus modBus, ModContainer container) {
        dev.letitwalkautopilot.weapon.Weapons.init();
        dev.letitwalkautopilot.weapon.Weapons.register(modBus);
        if (net.neoforged.fml.ModList.get().isLoaded("createbigcannons")) {
            dev.letitwalkautopilot.compat.cbc.AioShell.register(modBus);
            if (net.neoforged.fml.loading.FMLEnvironment.dist.isClient()) {
                modBus.addListener(dev.letitwalkautopilot.compat.cbc.AioShellClient::renderers);
            }
            // The AIO Shell was the Walker Round: old ones in worlds and inventories become AIO Shells.
            modBus.addListener((net.neoforged.neoforge.registries.RegisterEvent e) -> {
                if (e.getRegistryKey().equals(net.minecraft.core.registries.Registries.BLOCK)
                        || e.getRegistryKey().equals(net.minecraft.core.registries.Registries.ITEM)) {
                    e.getRegistry().addAlias(
                            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(MODID, "walker_round"),
                            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(MODID, "aio_shell"));
                }
            });
        }
        AutopilotBlocks.register(modBus);
        dev.letitwalkautopilot.ant.CourierAnts.register(modBus);
        modBus.addListener(AutopilotNetwork::register);
        modBus.addListener(AutopilotBlocks::addToCreativeTab);
        modBus.addListener((net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent e) -> e.enqueueWork(() -> {
            if (net.neoforged.fml.ModList.get().isLoaded("sable_schematic_api")) {
                dev.letitwalkautopilot.weapon.SwivelPhotomancy.register();
            }
        }));
        container.registerConfig(ModConfig.Type.COMMON, AutopilotConfig.SPEC);
        container.registerConfig(ModConfig.Type.CLIENT, dev.letitwalkautopilot.config.AutopilotClientConfig.SPEC);
        NeoForge.EVENT_BUS.register(new MechSpawner());
        ForceLoad.init();
        NeoForge.EVENT_BUS.register(new dev.letitwalkautopilot.item.WalkerPlanEvents());
    }
}
