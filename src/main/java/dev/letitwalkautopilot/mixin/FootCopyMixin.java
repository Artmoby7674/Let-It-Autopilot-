package dev.letitwalkautopilot.mixin;

import dev.letitwalk.walker.WalkerCopy;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;
import java.util.function.Function;

/**
 * When a walker is copied, Let it Walk moves the foot point along with the leg's last part. With toes that is a toe,
 * so make up for the difference between how far the toe and the palm move.
 */
@Mixin(value = WalkerCopy.class, remap = false)
public abstract class FootCopyMixin {
    @Inject(method = "remapCore", at = @At("HEAD"))
    private static void letitwalkAutopilot$footOnPalm(CompoundTag tag, Function<UUID, Vec3> shift,
                                                      Function<UUID, UUID> map, CallbackInfo ci) {
        for (Tag t : tag.getList("legs", Tag.TAG_COMPOUND)) {
            CompoundTag built = ((CompoundTag) t).getCompound("built");
            ListTag segments = built.getList("segments", Tag.TAG_COMPOUND);
            int joints = built.getList("joints", Tag.TAG_COMPOUND).size();
            if (joints == 0 || segments.size() <= joints) {
                continue;
            }
            Vec3 palm = shift.apply(segments.getCompound(joints - 1).getUUID("id"));
            Vec3 last = shift.apply(segments.getCompound(segments.size() - 1).getUUID("id"));
            if (palm != null && last != null) {
                built.putDouble("footPlotx", built.getDouble("footPlotx") + palm.x - last.x);
                built.putDouble("footPloty", built.getDouble("footPloty") + palm.y - last.y);
                built.putDouble("footPlotz", built.getDouble("footPlotz") + palm.z - last.z);
            }
        }
    }
}
