package dev.letitwalkautopilot.mixin;

import dev.letitwalk.walker.WalkerSnap;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Let it Walk puts leg parts back in place after the physics step; toes need the same. */
@Mixin(value = WalkerSnap.class, remap = false)
public interface WalkerSnapAccessor {
    @Invoker("posed")
    static void letitwalkAutopilot$posed(ServerSubLevel body, Vector3d position, Quaterniond turn, Vector3d velocity,
                                         Vector3d spin, double dt) {
        throw new AssertionError();
    }
}
