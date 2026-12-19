package dev.letitwalkautopilot.weapon;

import dev.letitwalkautopilot.network.AutopilotNetwork;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Tells each pilot where their walker's guns point, so their reticle can show it. */
@EventBusSubscriber(modid = "letitwalk_autopilot")
public final class GunSightSender {
    private static final int INTERVAL = 5;

    private GunSightSender() {
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % INTERVAL != 0) {
            return;
        }
        WalkerPilots.forEachPiloted((core, pilot) -> {
            AutopilotNetwork.GunSightPayload sight = TurretAim.sight((ServerLevel) core.getLevel(), core);
            if (sight != null) {
                PacketDistributor.sendToPlayer(pilot, sight);
            }
        });
    }
}
