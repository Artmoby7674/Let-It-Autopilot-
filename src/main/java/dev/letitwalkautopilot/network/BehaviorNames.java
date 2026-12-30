package dev.letitwalkautopilot.network;

import dev.letitwalkautopilot.data.WalkerBehaviors;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.Locale;

/**
 * The behaviors the autopilot HUD offers: the server's list (its datapacks included), sent on joining and after
 * /reload. No client-only classes here, so it is safe on both sides.
 */
@EventBusSubscriber(modid = "letitwalk_autopilot")
public final class BehaviorNames {
    private static volatile List<String> names = WalkerBehaviors.BUILT_IN;

    private BehaviorNames() {
    }

    static void receive(List<String> received) {
        names = received.isEmpty() ? WalkerBehaviors.BUILT_IN : List.copyOf(received);
    }

    /** The behavior names, built-in ones first. */
    public static List<String> names() {
        return names;
    }

    /** A name as shown: "fast_raider" as "Fast raider". */
    public static String display(String name) {
        String s = name.replace('_', ' ');
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }

    @SubscribeEvent
    public static void onDatapackSync(OnDatapackSyncEvent event) {
        AutopilotNetwork.BehaviorListPayload payload = new AutopilotNetwork.BehaviorListPayload(
                WalkerBehaviors.names().stream().filter(n -> n.length() <= 64).limit(256).toList());
        event.getRelevantPlayers().forEach(p -> PacketDistributor.sendToPlayer(p, payload));
    }
}
