package dev.letitwalkautopilot.weapon;

import dev.letitwalk.content.PilotControlsBlockEntity;
import dev.letitwalk.content.RemoteControllerItem;
import dev.letitwalk.network.WalkerControlPayload;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Which of a pilot's redstone keys (bit 0 right click, bit 1 left click, then drop and inventory) have a frequency on
 * the controller they pilot with, read on the server from the Pilot Controls or the remote in hand. A bound click only
 * sends its signal: the server refuses to break or use the block it hits, and the pilot's client is told which keys
 * are bound so it swallows those clicks too. A Dashpanels panel never counts (its clicks are how it is used).
 */
@EventBusSubscriber(modid = "letitwalk_autopilot")
public final class PilotBindings {
    /** A pilot counts as gone after this many ticks without a control packet (they come at least every 5). */
    private static final long TIMEOUT = 15;

    private record Bound(int mask, long time) {
    }

    private static final Map<UUID, Bound> BOUND = new HashMap<>();

    private PilotBindings() {
    }

    static void forget(UUID player) {
        BOUND.remove(player);
    }

    static void forgetAll() {
        BOUND.clear();
    }

    /** Called for every control packet that drives a walker. */
    public static void heard(WalkerControlPayload msg, ServerPlayer player) {
        int mask = mask(msg, player);
        Bound before = BOUND.put(player.getUUID(), new Bound(mask, player.level().getGameTime()));
        if (before == null || before.mask() != mask) {
            PacketDistributor.sendToPlayer(player, new AutopilotNetwork.PilotBindingsPayload(mask));
        }
    }

    private static int mask(WalkerControlPayload msg, ServerPlayer player) {
        ItemStackHandler frequencies = null;
        if (msg.source() == WalkerControlPayload.BLOCK
                && player.level().getBlockEntity(msg.controls()) instanceof PilotControlsBlockEntity controls) {
            frequencies = controls.frequencies;
        } else if (msg.source() == WalkerControlPayload.MAIN_HAND || msg.source() == WalkerControlPayload.OFF_HAND) {
            ItemStack remote = player.getItemInHand(msg.source() == WalkerControlPayload.MAIN_HAND
                    ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND);
            if (remote.getItem() instanceof RemoteControllerItem) {
                frequencies = RemoteControllerItem.frequencies(remote);
            }
        }
        int mask = 0;
        if (frequencies != null) {
            for (int i = 0; 2 * i + 1 < frequencies.getSlots() && i < 8; i++) {
                if (!frequencies.getStackInSlot(2 * i).isEmpty() || !frequencies.getStackInSlot(2 * i + 1).isEmpty()) {
                    mask |= 1 << i;
                }
            }
        }
        return mask;
    }

    private static boolean bound(ServerPlayer player, int key) {
        Bound b = BOUND.get(player.getUUID());
        if (b == null) {
            return false;
        }
        long age = player.level().getGameTime() - b.time();
        if (age > TIMEOUT || age < 0) {
            BOUND.remove(player.getUUID());
            return false;
        }
        return (b.mask() & (1 << key)) != 0;
    }

    @SubscribeEvent
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer player && bound(player, 1)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer player && bound(player, 0)) {
            event.setCanceled(true);
        }
    }
}
