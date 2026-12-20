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

    private SwivelPhotomancy() {
    }

    public static void register() {
        SableBlueprintMapperRegistry.register(Weapons.GUN_SWIVEL_BE.get(), new SableBlueprintBlockMapper() {
            @Override
            public CompoundTag save(BlueprintBlockSaveContext ctx, CompoundTag tag) {
                if (tag.hasUUID(SwivelCopy.TURRET)) {
                    UUID turret = tag.getUUID(SwivelCopy.TURRET);
                    for (SubLevelSaveFrame f : ctx.session().frames()) {
                        if (f.sourceUuid().equals(turret)) {
                            CompoundTag frame = new CompoundTag();
                            frame.putInt("id", f.blueprintId());
                            frame.putLong("origin", f.blocksOrigin().asLong());
                            tag.put(FRAME, frame);
                            break;
                        }
                    }
                }
                return tag;
            }

            @Override
            public void beforeLoadBlockEntity(BlueprintBlockPlaceContext ctx, CompoundTag tag) {
                CompoundTag frame = tag.getCompound(FRAME);
                tag.remove(FRAME);
                if (!tag.hasUUID(SwivelCopy.TURRET)) {
                    return;
                }
                UUID mapped = ctx.mapSubLevel(tag.getUUID(SwivelCopy.TURRET));
                if (mapped == null) {
                    SwivelCopy.forget(tag);   // its turret was not copied
                    return;
                }
                tag.putUUID(SwivelCopy.TURRET, mapped);
                BlockPos head = NbtUtils.readBlockPos(tag, SwivelCopy.HEAD).orElse(null);
                BlockPos now = frame.contains("id") ? ctx.session().placedBlockOrigin(frame.getInt("id")) : null;
                if (head != null && now != null) {
                    BlockPos was = BlockPos.of(frame.getLong("origin"));
                    tag.put(SwivelCopy.HEAD, NbtUtils.writeBlockPos(head.offset(now.subtract(was))));
                } else {
                    // Saved before turret frames were kept: the base finds its head block on the turret itself.
                    tag.remove(SwivelCopy.HEAD);
                }
            }
        });
        LetItWalkAutopilot.LOGGER.info("Sable Photomancy found: pasted gun swivels keep their own turrets");
    }
}
