package dev.letitwalkautopilot.mixin;

import com.simibubi.create.content.contraptions.StructureTransform;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

/**
 * Copycats+ (3.0.11) crash guard. Whenever Create places a structure (a schematic, even unrotated, or a contraption),
 * a Copycat Board relabels its materials by face (up, down, north, ...). A board can carry a stray label left over
 * from another copycat shape, such as "top", and Copycats+ then throws and crashes the game. Unknown labels are now
 * kept as they are; the six faces are relabelled exactly as before. Inert without Copycats+.
 */
@Mixin(targets = "com.copycatsplus.copycats.content.copycat.board.CopycatBoardBlock", remap = false)
public abstract class CopycatBoardGuardMixin {
    @Unique
    private static final Set<String> letitwalkAutopilot$FACES = Set.of("up", "down", "north", "south", "east", "west");

    /** The per-label step of transformStorage (key -> new key). */
    @Inject(method = "lambda$transformStorage$2", at = @At("HEAD"), cancellable = true)
    private static void letitwalkAutopilot$keepUnknown(StructureTransform transform, String key,
                                                       CallbackInfoReturnable<String> cir) {
        if (!letitwalkAutopilot$FACES.contains(key)) {
            cir.setReturnValue(key);
        }
    }
}
