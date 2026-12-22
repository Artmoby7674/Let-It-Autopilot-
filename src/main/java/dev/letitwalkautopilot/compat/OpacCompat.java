package dev.letitwalkautopilot.compat;

import net.minecraft.server.MinecraftServer;
import xaero.pac.common.server.api.OpenPACServerAPI;
import xaero.pac.common.server.parties.party.api.IPartyManagerAPI;
import xaero.pac.common.server.parties.party.api.IServerPartyAPI;

import java.util.UUID;

/** Open Parties and Claims parties. Only loaded when that mod is installed (see WalkerOwners). */
final class OpacCompat {
    private OpacCompat() {
    }

    /** Who claimed the chunk at this world position, or null when nobody did. */
    @org.jetbrains.annotations.Nullable
    static UUID claimOwner(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        xaero.pac.common.claims.player.api.IPlayerChunkClaimAPI claim = OpenPACServerAPI.get(level.getServer())
                .getServerClaimsManager().get(level.dimension().location(), pos);
        return claim == null ? null : claim.getPlayerId();
    }

    /** Whether two players are in the same party, or their parties are allied (either way round). */
    static boolean friends(MinecraftServer server, UUID a, UUID b) {
        IPartyManagerAPI parties = OpenPACServerAPI.get(server).getPartyManager();
        IServerPartyAPI pa = parties.getPartyByMember(a);
        IServerPartyAPI pb = parties.getPartyByMember(b);
        if (pa == null || pb == null) {
            return false;
        }
        return pa.getId().equals(pb.getId()) || pa.isAlly(pb.getId()) || pb.isAlly(pa.getId());
    }
}
