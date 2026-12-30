package dev.letitwalkautopilot.compat;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.data.IDhApiTerrainDataCache;
import com.seibel.distanthorizons.api.interfaces.data.IDhApiTerrainDataRepo;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiWorldProxy;
import com.seibel.distanthorizons.api.objects.DhApiResult;
import com.seibel.distanthorizons.api.objects.data.DhApiRaycastResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** The calls into Distant Horizons' API; only loaded when Distant Horizons is installed. */
final class DhRaycast {
    @Nullable
    private static IDhApiLevelWrapper cachedLevel;
    @Nullable
    private static IDhApiTerrainDataCache cache;

    private DhRaycast() {
    }

    @Nullable
    static Vec3 raycast(Vec3 from, Vec3 dir, double length) {
        IDhApiWorldProxy world = DhApi.Delayed.worldProxy;
        IDhApiTerrainDataRepo terrain = DhApi.Delayed.terrainRepo;
        if (world == null || terrain == null || !world.worldLoaded()) {
            return null;
        }
        IDhApiLevelWrapper level;
        try {
            level = world.getSinglePlayerLevel();   // the level this client is in
        } catch (IllegalStateException e) {
            return null;   // leaving the world just now
        }
        if (level == null) {
            return null;
        }
        if (level != cachedLevel || cache == null) {
            cachedLevel = level;
            cache = terrain.createSoftCache();
        }
        DhApiResult<DhApiRaycastResult> result = terrain.raycast(level, from.x, from.y, from.z,
                (float) dir.x, (float) dir.y, (float) dir.z, (int) Math.ceil(length), cache);
        if (result == null || !result.success || result.payload == null || result.payload.pos == null) {
            return null;
        }
        // The far terrain is coarse: take the spot on the ray nearest the middle of the block it hit.
        Vec3 block = new Vec3(result.payload.pos.x + 0.5, result.payload.pos.y + 0.5, result.payload.pos.z + 0.5);
        double along = block.subtract(from).dot(dir);
        if (along < 0 || along > length + 2) {
            return null;
        }
        return from.add(dir.scale(along));
    }
}
