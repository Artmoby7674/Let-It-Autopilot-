package dev.letitwalkautopilot.weapon;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

import java.util.UUID;

/**
 * Drops what the weapons remember. A player who leaves takes their selection and trigger with them (their client starts
 * over with None), and a world that closes leaves nothing behind for the next one opened in the same game.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID)
public final class Forget {
    private Forget() {
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID player = event.getEntity().getUUID();
        PilotWeapons.forget(player);
        PilotBindings.forget(player);
        AimPoints.forget(player);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        PilotWeapons.forgetAll();
        PilotBindings.forgetAll();
        AimPoints.forgetAll();
        PilotLock.forgetAll();
        SwivelControl.forgetAll();
        WalkerGuns.forgetAll();
        WariumCompat.forgetAll();
        WariumTicks.forgetAll();
        BigCannonGuns.forgetAll();
        CannonBallistics.forgetAll();
        TurretAim.forgetAll();
        MissileGuidance.forgetAll();
        dev.letitwalkautopilot.blockentity.AutopilotBlockEntity.forgetAll();
    }
}
