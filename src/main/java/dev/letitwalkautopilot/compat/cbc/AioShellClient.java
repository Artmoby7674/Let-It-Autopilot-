package dev.letitwalkautopilot.compat.cbc;

import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import rbasamoyai.createbigcannons.munitions.big_cannon.BigCannonProjectileRenderer;

/** Draws the AIO Shell in flight the way CBC draws its own shells. */
public final class AioShellClient {
    private AioShellClient() {
    }

    public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(AioShell.ENTITY.get(), BigCannonProjectileRenderer::new);
    }
}
