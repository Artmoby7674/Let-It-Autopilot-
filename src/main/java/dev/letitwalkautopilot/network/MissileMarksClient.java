package dev.letitwalkautopilot.network;

import java.util.List;

/** The missiles the server last told this player to mark (see MissileGuidance). */
public final class MissileMarksClient {
    private static volatile List<AutopilotNetwork.MissileMark> marks = List.of();
    private static volatile long receivedAt;

    private MissileMarksClient() {
    }

    static void receive(AutopilotNetwork.MissilesPayload payload) {
        marks = List.copyOf(payload.missiles());
        receivedAt = System.currentTimeMillis();
    }

    /** The marks, or none when no word came for a second (the server stopped sending: nothing to mark). */
    public static List<AutopilotNetwork.MissileMark> marks() {
        return System.currentTimeMillis() - receivedAt > 1000 ? List.of() : marks;
    }
}
