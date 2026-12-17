package dev.letitwalkautopilot.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;

/** A key bound to nothing and never pressed: lets Let it Walk's input code run without eating real clicks. */
public final class UnusedKey {
    public static final KeyMapping KEY = new KeyMapping("key.letitwalk_autopilot.unused",
            InputConstants.UNKNOWN.getValue(), "key.categories.letitwalk_autopilot");

    private UnusedKey() {
    }
}
