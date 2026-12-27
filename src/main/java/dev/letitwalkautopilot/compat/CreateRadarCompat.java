package dev.letitwalkautopilot.compat;

import com.happysg.radar.api.jamming.DirectionalJammingApi;
import com.happysg.radar.api.radar.rwr.RadarRwrApi;
import com.happysg.radar.api.radar.rwr.RadarRwrTypes;
import com.happysg.radar.api.radar.rwr.RadarVirtualRwrEmitter;
import com.happysg.radar.api.tracking.BasicRadarContact;
import com.happysg.radar.api.tracking.RadarContact;
import com.happysg.radar.api.tracking.RadarContactCategory;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** Create: Radars' warning receivers and jammers. Only loaded when that mod is installed (see MissileWarnings). */
public final class CreateRadarCompat {
    /** Ticks a warning lasts after it was last given. */
    private static final int WARNING_TTL = 8;

    private CreateRadarCompat() {
    }

    /** What a radar sees of its target: where, and its velocity per tick. {@code lost}: it does not see it at all. */
    public record Seen(Vec3 position, Vec3 velocity, boolean lost) {
    }

    /**
     * Shows the attacker {@code id}, at {@code from}, on the warning receivers of the vehicle {@code target} is part
     * of: as locked on, or as firing at it when {@code engaged}. It can be picked there for a jammer.
     */
    public static void warn(ServerLevel level, String id, Vec3 from, UUID target, Vec3 at, boolean engaged) {
        Vec3 toward = at.subtract(from);
        if (toward.lengthSqr() < 1.0e-4) {
            return;
        }
        // Meant for one vehicle, so seen from all around it.
        RadarRwrApi.heartbeatVirtual(level, new RadarVirtualRwrEmitter(id, from, toward.normalize(), range(from, at), 180,
                target, engaged ? RadarVirtualRwrEmitter.ThreatStage.ENGAGED : RadarVirtualRwrEmitter.ThreatStage.LOCKED,
                RadarRwrTypes.GROUND, false, new RadarVirtualRwrEmitter.SelectionMetadata(emitterId(id), 0, 0)), WARNING_TTL);
    }

    /** How the attacker {@code id}'s radar sees its target through the jammers aimed at it; null when not jammed. */
    @org.jetbrains.annotations.Nullable
    public static Seen jammed(ServerLevel level, String id, Vec3 from, UUID target, Vec3 at, Vec3 velocity) {
        Vec3 toward = at.subtract(from);
        if (toward.lengthSqr() < 1.0e-4) {
            return null;
        }
        String contactId = target.toString();
        var reported = DirectionalJammingApi.reportedTracks(level,
                new DirectionalJammingApi.EmitterContext(id, emitterId(id), from, toward.normalize(), range(from, at), 180),
                List.of(new BasicRadarContact(contactId, at, velocity, RadarContactCategory.SABLE)));
        for (RadarContact contact : reported) {
            if (contactId.equals(contact.getId())) {
                var seen = DirectionalJammingApi.resolveGuidance(contact, at, velocity);
                return seen == null || !seen.jammed() ? null : new Seen(seen.position(), seen.velocity(), false);
            }
        }
        return new Seen(at, velocity, true);
    }

    private static double range(Vec3 from, Vec3 at) {
        return Math.max(512, from.distanceTo(at) * 1.25);
    }

    private static UUID emitterId(String id) {
        return UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8));
    }
}
