package dev.letitwalkautopilot.weapon;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Guns the autopilot is firing: each one sees a redstone signal (without any wiring) until its hold runs out.
 * Read by the WariumCE fire mixins, which ask whether a gun is powered.
 */
public final class GunTrigger {
    private static final Map<Level, Map<BlockPos, Long>> HELD = new WeakHashMap<>();

    private GunTrigger() {
    }

    /** Powers the gun at {@code pos} until game time {@code until}. */
    static void hold(Level level, BlockPos pos, long until) {
        HELD.computeIfAbsent(level, l -> new HashMap<>()).put(pos.immutable(), until);
    }

    static void release(Level level, BlockPos pos) {
        Map<BlockPos, Long> held = HELD.get(level);
        if (held != null) {
            held.remove(pos);
        }
    }

    /** Whether the autopilot is firing the gun at {@code pos} right now. */
    public static boolean powered(Level level, BlockPos pos) {
        Map<BlockPos, Long> held = HELD.get(level);
        if (held == null || held.isEmpty()) {
            return false;
        }
        Long until = held.get(pos);
        if (until == null) {
            return false;
        }
        if (until < level.getGameTime()) {
            held.remove(pos);
            return false;
        }
        return true;
    }
}
