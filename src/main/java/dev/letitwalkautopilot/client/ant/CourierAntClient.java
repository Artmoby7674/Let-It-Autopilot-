package dev.letitwalkautopilot.client.ant;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.ant.CourierAnts;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;

/** Client registration for the Courier Ant: model layer, renderer and the item's model. */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class CourierAntClient {
    private CourierAntClient() {
    }

    @SubscribeEvent
    public static void screens(net.neoforged.neoforge.client.event.RegisterMenuScreensEvent event) {
        event.register(CourierAnts.MENU.get(), dev.letitwalkautopilot.client.CourierAntScreen::new);
    }

    @SubscribeEvent
    public static void layers(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(CourierAntModel.LAYER, CourierAntModel::createLayer);
    }

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(CourierAnts.ENTITY.get(), CourierAntRenderer::new);
    }

    @SubscribeEvent
    public static void itemExtensions(RegisterClientExtensionsEvent event) {
        event.registerItem(new IClientItemExtensions() {
            private BlockEntityWithoutLevelRenderer renderer;

            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) {
                    renderer = new CourierAntItemRenderer();
                }
                return renderer;
            }
        }, CourierAnts.ITEM.get());
    }
}
