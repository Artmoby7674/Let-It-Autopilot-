package dev.letitwalkautopilot.util;

import net.minecraft.world.phys.Vec3;

/**
 * The walker's main sight only moves the ways its gun swivels let its guns turn, taken together: no swivels keeps it
 * straight ahead, swivels all on one axis let it move only around that axis, swivels on two or more axes leave it
 * free to follow the pilot's look. Shared by the server (turret aim) and the client (the marker).
 */
public final class SightMath {
    public static final int FIXED = 0;
    public static final int ONE_AXIS = 1;
    public static final int FREE = 2;

    private SightMath() {
    }

    /** The sight's direction for a look direction; all vectors in the same (world) space. */
    public static Vec3 constrain(Vec3 look, Vec3 forward, Vec3 axis, int freedom) {
        if (freedom == FREE) {
            return look.normalize();
        }
        if (freedom == ONE_AXIS && axis.lengthSqr() > 1.0e-6) {
            Vec3 a = axis.normalize();
            Vec3 flat = look.subtract(a.scale(look.dot(a)));
            if (flat.lengthSqr() > 1.0e-6) {
                return flat.normalize();
            }
        }
        return forward.normalize();
    }
}
