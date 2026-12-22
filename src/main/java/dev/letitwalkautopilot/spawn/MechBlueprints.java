package dev.letitwalkautopilot.spawn;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalkautopilot.block.AutopilotBlocks;
import dev.letitwalkautopilot.blockentity.AutopilotBlockEntity;
import dev.letitwalkautopilot.util.PlotScan;
import dev.rew1nd.sableschematicapi.blueprint.SableBlueprint;
import dev.rew1nd.sableschematicapi.blueprint.SableBlueprintPlacer;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Wild mechs from Sable Photomancy blueprints: a walker saved already assembled, every part in place. Photomancy
 * places all its parts and Let it Walk links the legs back up; this then finds the autopilot (or adds one next to the
 * Walker Core) and makes it a wild mech. Only touched when Sable Photomancy is installed.
 */
final class MechBlueprints {
    private static final Direction[] AROUND = {Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.EAST,
            Direction.WEST, Direction.DOWN};

    private MechBlueprints() {
    }

    static boolean available() {
        return ModList.get().isLoaded("sable_schematic_api");
    }

    /** The air spot nearest the core that touches a block of the core's body, within 12 blocks of it. */
    @Nullable
    private static BlockPos freeSpotOnBody(ServerLevel level, BlockPos core) {
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        int r = 12;
        for (BlockPos p : BlockPos.betweenClosed(core.offset(-r, -r, -r), core.offset(r, r, r))) {
            double dist = p.distSqr(core);
            if (dist >= bestDist || !level.getBlockState(p).isAir()) {
                continue;
            }
            for (Direction d : AROUND) {
                if (!level.getBlockState(p.relative(d)).isAir()) {
                    best = p.immutable();
                    bestDist = dist;
                    break;
                }
            }
        }
        return best;
    }

    private static BoundingBox3d bounds(SableBlueprint blueprint) {
        return blueprint.hasCanonicalBounds() ? blueprint.canonicalBounds() : blueprint.rootBounds();
    }

    /** The space the blueprint takes, rounded up to whole blocks. */
    static Vec3i size(CompoundTag tag) {
        BoundingBox3d b = bounds(SableBlueprint.load(tag));
        return new Vec3i((int) Math.ceil(b.maxX - b.minX), (int) Math.ceil(b.maxY - b.minY), (int) Math.ceil(b.maxZ - b.minZ));
    }

    /**
     * Places the blueprint centred on {@code x, z} with its bottom at {@code bottom}, then makes it wild. Returns an
     * error to show, or null.
     */
    @Nullable
    static String spawn(ServerLevel level, CompoundTag tag, double x, double bottom, double z, MechProfile profile,
                        MechWorldData world) {
        SableBlueprint blueprint = SableBlueprint.load(tag);
        if (blueprint.isEmpty()) {
            return profile.fileName() + " is an empty blueprint";
        }
        BoundingBox3d b = bounds(blueprint);
        Vec3 origin = new Vec3(x - (b.minX + b.maxX) / 2, bottom - b.minY, z - (b.minZ + b.maxZ) / 2);
        SableBlueprintPlacer.Result result = SableBlueprintPlacer.place(level, blueprint, origin);

        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        AutopilotBlockEntity autopilot = null;
        WalkerCoreBlockEntity core = null;
        for (UUID id : result.subLevelUuidMap().values()) {
            SubLevel sub = container == null ? null : container.getSubLevel(id);
            if (sub == null) {
                continue;
            }
            if (autopilot == null) {
                autopilot = PlotScan.find(sub, AutopilotBlockEntity.class, be -> true);
            }
            if (core == null) {
                core = PlotScan.find(sub, WalkerCoreBlockEntity.class, be -> true);
            }
        }
        if (core == null) {
            return profile.fileName() + " was placed, but it has no Walker Core";
        }
        if (autopilot == null) {
            // Like schematics, a blueprint need not include an autopilot: add one on the core's body, as close to the
            // core as there is room (it works from anywhere on that body).
            BlockPos spot = freeSpotOnBody(level, core.getBlockPos());
            if (spot != null) {
                level.setBlock(spot, AutopilotBlocks.AUTOPILOT.get().defaultBlockState(), Block.UPDATE_ALL);
                if (level.getBlockEntity(spot) instanceof AutopilotBlockEntity be) {
                    autopilot = be;
                }
            }
        }
        if (autopilot == null) {
            return profile.fileName() + " was placed, but there is no room on its body for an autopilot";
        }
        MechSpawner.makeWild(level, autopilot, profile, world, x, z);
        return null;
    }
}
