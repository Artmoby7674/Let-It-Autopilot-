package dev.letitwalkautopilot.weapon;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.rew1nd.sableschematicapi.api.blueprint.BlueprintBlockPlaceContext;
import dev.rew1nd.sableschematicapi.api.blueprint.BlueprintBlockSaveContext;
import dev.rew1nd.sableschematicapi.api.blueprint.SableBlueprintBlockMapper;
import dev.rew1nd.sableschematicapi.api.blueprint.SableBlueprintMapperRegistry;
import dev.rew1nd.sableschematicapi.api.blueprint.SubLevelSaveFrame;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;

import java.util.UUID;

/**
 * Sable Photomancy blueprints (copy and paste): a pasted swivel points at the pasted copy of its turret, with its head
 * spot moved as far as that turret's blocks were. Only loaded when Photomancy is installed.
 */
public final class SwivelPhotomancy {
    private static final String FRAME = "letitwalk_autopilot:turret_frame";
    private static final String CONTROLLER_FRAME = "letitwalk_autopilot:controller_frame";

    /** Notes under {@code key} which copied structure {@code id} is, and where its blocks started. */
    private static void frame(BlueprintBlockSaveContext ctx, CompoundTag tag, String key, UUID id) {
        for (SubLevelSaveFrame f : ctx.session().frames()) {
            if (f.sourceUuid().equals(id)) {
                CompoundTag frame = new CompoundTag();
                frame.putInt("id", f.blueprintId());
                frame.putLong("origin", f.blocksOrigin().asLong());
                tag.put(key, frame);
                return;
            }
        }
    }

    /** Where a block of a copied structure is in the pasted copy, or null. */
    private static BlockPos pasted(BlueprintBlockPlaceContext ctx, CompoundTag frame, BlockPos was) {
        BlockPos now = frame.contains("id") ? ctx.session().placedBlockOrigin(frame.getInt("id")) : null;
        return was == null || now == null ? null : was.offset(now.subtract(BlockPos.of(frame.getLong("origin"))));
    }

    private SwivelPhotomancy() {
    }

    public static void register() {
        SableBlueprintMapperRegistry.register(Weapons.GUN_SWIVEL_BE.get(), new SableBlueprintBlockMapper() {
            @Override
            public CompoundTag save(BlueprintBlockSaveContext ctx, CompoundTag tag) {
                if (tag.hasUUID(SwivelCopy.TURRET)) {
                    frame(ctx, tag, FRAME, tag.getUUID(SwivelCopy.TURRET));
                }
                if (tag.hasUUID(SwivelCopy.CONTROLLER_ON)) {
                    frame(ctx, tag, CONTROLLER_FRAME, tag.getUUID(SwivelCopy.CONTROLLER_ON));
                }
                return tag;
            }

            @Override
            public void beforeLoadBlockEntity(BlueprintBlockPlaceContext ctx, CompoundTag tag) {
                CompoundTag frame = tag.getCompound(FRAME);
                tag.remove(FRAME);
                if (tag.contains(GunSwivelItem.CONTROLLER)) {
                    BlockPos controller = pasted(ctx, tag.getCompound(CONTROLLER_FRAME),
                            NbtUtils.readBlockPos(tag, GunSwivelItem.CONTROLLER).orElse(null));
                    if (controller != null) {
                        SwivelCopy.moveController(tag, controller);
                    } else {
                        tag.putBoolean(SwivelCopy.BOUND_COPY, true);   // not copied with it: never the original's
                    }
                }
                tag.remove(CONTROLLER_FRAME);
                if (!tag.hasUUID(SwivelCopy.TURRET)) {
                    return;
                }
                UUID mapped = ctx.mapSubLevel(tag.getUUID(SwivelCopy.TURRET));
                if (mapped == null) {
                    SwivelCopy.forget(tag);   // its turret was not copied
                    return;
                }
                tag.putUUID(SwivelCopy.TURRET, mapped);
                BlockPos head = pasted(ctx, frame, NbtUtils.readBlockPos(tag, SwivelCopy.HEAD).orElse(null));
                if (head != null) {
                    tag.put(SwivelCopy.HEAD, NbtUtils.writeBlockPos(head));
                } else {
                    // Saved before turret frames were kept: the base finds its head block on the turret itself.
                    tag.remove(SwivelCopy.HEAD);
                }
            }
        });
        LetItWalkAutopilot.LOGGER.info("Sable Photomancy found: pasted gun swivels keep their own turrets");
    }
}
