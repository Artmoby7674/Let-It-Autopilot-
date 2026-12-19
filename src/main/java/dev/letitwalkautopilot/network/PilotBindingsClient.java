package dev.letitwalkautopilot.network;

/** The redstone keys the server says are bound on the controller this client pilots with (see PilotBindings). */
public final class PilotBindingsClient {
    private static volatile int mask;

    private PilotBindingsClient() {
    }

    static void receive(AutopilotNetwork.PilotBindingsPayload payload) {
        mask = payload.mask();
    }

    /** Whether redstone key {@code index} (0 right click, 1 left click) has a frequency on it. */
    public static boolean bound(int index) {
        return index >= 0 && index < 31 && (mask & (1 << index)) != 0;
    }
}
