package dev.letitwalkautopilot.network;

/** The pilot's target lock, as the server last sent it. */
public final class LockClient {
    private static volatile AutopilotNetwork.LockPayload lock = AutopilotNetwork.LockPayload.NONE;

    private LockClient() {
    }

    static void receive(AutopilotNetwork.LockPayload payload) {
        lock = payload;
    }

    public static AutopilotNetwork.LockPayload lock() {
        return lock;
    }

    public static void clear() {
        lock = AutopilotNetwork.LockPayload.NONE;
    }
}
