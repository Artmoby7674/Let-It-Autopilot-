package dev.letitwalkautopilot.weapon;

import dev.ryanhcode.sable.api.schematic.SubLevelSchematicSerializationContext;
import dev.ryanhcode.sable.api.schematic.SubLevelSchematicSerializationContext.SchematicMapping;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;

/**
 * Keeps a copied gun swivel tied to its own turret. A swivel's base remembers its turret part by id (and the head
 * block's spot in that part); a copy of the walker gets new parts with new ids, so without this the copy's swivels
 * would grab the original's turrets. Sable schematics are handled here; Sable Photomancy blueprints in
 * {@link SwivelPhotomancy}.
 */
final class SwivelCopy {
    static final String TURRET = "Turret";
    static final String HEAD = "Head";
    /** The structure the controller is on (absent: on the world). */
    static final String CONTROLLER_ON = "ControllerOn";
    /** Where the swivel stood when its controller's place was written down. */
    static final String BOUND_FROM = "BoundFrom";
    /** Set in copies whose controller could not be followed to its copy. */
    static final String BOUND_COPY = "BoundCopy";

    private SwivelCopy() {
    }

    /** While a Sable schematic is saved or placed: the turret's new id, and the head moved with its part. */
    static void schematic(CompoundTag tag, SubLevelSchematicSerializationContext.Type when) {
        SubLevelSchematicSerializationContext ctx = SubLevelSchematicSerializationContext.getCurrentContext();
        if (ctx == null || ctx.getType() != when) {
            return;
        }
        controller(ctx, tag);
        if (!tag.hasUUID(TURRET)) {
            return;
        }
        SchematicMapping m = ctx.getMapping(tag.getUUID(TURRET));
        if (m == null) {
            return;
        }
        tag.putUUID(TURRET, m.newUUID());
        BlockPos head = NbtUtils.readBlockPos(tag, HEAD).orElse(null);
        if (head != null) {
            BlockPos moved = m.transform().apply(head);
            if (moved != null) {
                tag.put(HEAD, NbtUtils.writeBlockPos(moved));
            }
        }
    }

    /** The controller, moved with the structure it is on; when that is not copied, the swivel looks for it itself. */
    private static void controller(SubLevelSchematicSerializationContext ctx, CompoundTag tag) {
        BlockPos at = NbtUtils.readBlockPos(tag, GunSwivelItem.CONTROLLER).orElse(null);
        if (at == null) {
            return;
        }
        SchematicMapping m = tag.hasUUID(CONTROLLER_ON) ? ctx.getMapping(tag.getUUID(CONTROLLER_ON)) : null;
        BlockPos moved = m == null ? null : m.transform().apply(at);
        if (moved == null) {
            tag.putBoolean(BOUND_COPY, true);
            return;
        }
        tag.putUUID(CONTROLLER_ON, m.newUUID());
        moveController(tag, moved);
    }

    /** Writes down where the copy's controller is; nothing is left to look for. */
    static void moveController(CompoundTag tag, BlockPos to) {
        tag.put(GunSwivelItem.CONTROLLER, NbtUtils.writeBlockPos(to));
        tag.remove(BOUND_FROM);
        tag.remove(BOUND_COPY);
    }

    /** Forgets the turret: the swivel becomes whole again and makes a new turret from what is built on it. */
    static void forget(CompoundTag tag) {
        tag.remove(TURRET);
        tag.remove(HEAD);
    }
}
