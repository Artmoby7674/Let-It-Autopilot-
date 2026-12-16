package dev.letitwalkautopilot.util;

import com.mojang.serialization.Codec;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.ticket.SubLevelLoadingTicketType;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Unit;

/**
 * Keeps a mech's sub-level loaded while it is on a trip, using Sable's own force-load tickets. This is what
 * {@code /sable forceload} does, but with a ticket type of our own so a player removing a command ticket does not
 * stop a mech mid-trip.
 */
public final class ForceLoad {
    /** Our ticket type. It must exist before worlds load, so Sable can read saved tickets back. */
    public static final SubLevelLoadingTicketType<Unit> TRIP = SubLevelLoadingTicketType.create(
            ResourceLocation.fromNamespaceAndPath(LetItWalkAutopilot.MODID, "trip"), Codec.unit(Unit.INSTANCE));

    private ForceLoad() {
    }

    /** Loads this class so the ticket type is registered. Call once from the mod constructor. */
    public static void init() {
    }

    /** Starts keeping the sub-level loaded. Returns true if a new ticket was added. */
    public static boolean start(ServerLevel level, SubLevel sub) {
        if (!(sub instanceof ServerSubLevel serverSub)) {
            return false;
        }
        return SubLevelContainer.getContainer(level).addForceLoadTicket(serverSub, TRIP, Unit.INSTANCE);
    }

    /** Stops keeping the sub-level loaded. Returns true if our ticket was removed. */
    public static boolean stop(ServerLevel level, SubLevel sub) {
        if (!(sub instanceof ServerSubLevel serverSub)) {
            return false;
        }
        return SubLevelContainer.getContainer(level).removeForceLoadTicket(serverSub, TRIP, Unit.INSTANCE);
    }
}
