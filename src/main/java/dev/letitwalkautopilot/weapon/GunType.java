package dev.letitwalkautopilot.weapon;

/**
 * What a gun swivel's gun is for, set in its third value box; only the swivel the gun itself sits on counts.
 * <ul>
 * <li>Default: turns to a locked target and aims at the target itself.</li>
 * <li>Anti-Air: turns to a locked target and aims ahead of it, where its shells meet it.</li>
 * <li>Artillery: never follows a lock; the barrel points along the aimer's look, and the sights show the
 * bearing and elevation bubble.</li>
 * </ul>
 */
public enum GunType {
    DEFAULT("Default", "Std"),
    ANTI_AIR("Anti-Air", "AA"),
    ARTILLERY("Artillery", "Art");

    public final String title;
    /** Short enough for the value box on the swivel. */
    public final String shortName;

    GunType(String title, String shortName) {
        this.title = title;
        this.shortName = shortName;
    }

    public static GunType of(int ordinal) {
        GunType[] all = values();
        return ordinal >= 0 && ordinal < all.length ? all[ordinal] : DEFAULT;
    }
}
