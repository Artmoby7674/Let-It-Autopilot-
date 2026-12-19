package dev.letitwalkautopilot.util;

import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jetbrains.annotations.Nullable;

import java.util.function.Predicate;

/** Looks through every block entity of a Sable sub-level (all of its loaded plot chunks). */
public final class PlotScan {
    private PlotScan() {
    }

    /** The first block entity of that class on the sub-level that passes the test, or null. */
    @Nullable
    public static <T extends BlockEntity> T find(SubLevel sub, Class<T> type, Predicate<T> test) {
        for (PlotChunkHolder holder : sub.getPlot().getLoadedChunks()) {
            LevelChunk chunk = holder.getChunk();
            if (chunk == null) {
                continue;
            }
            for (BlockEntity be : chunk.getBlockEntities().values()) {
                if (type.isInstance(be) && !be.isRemoved()) {
                    T t = type.cast(be);
                    if (test.test(t)) {
                        return t;
                    }
                }
            }
        }
        return null;
    }
}
