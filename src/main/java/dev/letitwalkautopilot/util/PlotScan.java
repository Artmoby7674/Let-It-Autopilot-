package dev.letitwalkautopilot.util;

import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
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

    /**
     * Every non-air block in the sub-level's loaded plot chunks. Reads the chunks themselves, so it also finds blocks
     * just moved in that the plot's bounding box does not cover yet.
     */
    public static List<net.minecraft.core.BlockPos> blocks(SubLevel sub) {
        List<net.minecraft.core.BlockPos> out = new ArrayList<>();
        for (PlotChunkHolder holder : sub.getPlot().getLoadedChunks()) {
            LevelChunk chunk = holder.getChunk();
            if (chunk == null) {
                continue;
            }
            var sections = chunk.getSections();
            int x0 = chunk.getPos().getMinBlockX();
            int z0 = chunk.getPos().getMinBlockZ();
            for (int i = 0; i < sections.length; i++) {
                var section = sections[i];
                if (section == null || section.hasOnlyAir()) {
                    continue;
                }
                int y0 = net.minecraft.core.SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(i));
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            if (!section.getBlockState(x, y, z).isAir()) {
                                out.add(new net.minecraft.core.BlockPos(x0 + x, y0 + y, z0 + z));
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    /**
     * Every non-air block in the sub-level's loaded plot chunks with its state, skipping empty chunk sections: much
     * cheaper than walking the whole bounding box of a big, mostly hollow structure.
     */
    public static void forEach(SubLevel sub,
                               java.util.function.BiConsumer<net.minecraft.core.BlockPos, net.minecraft.world.level.block.state.BlockState> action) {
        net.minecraft.core.BlockPos.MutableBlockPos pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (PlotChunkHolder holder : sub.getPlot().getLoadedChunks()) {
            LevelChunk chunk = holder.getChunk();
            if (chunk == null) {
                continue;
            }
            var sections = chunk.getSections();
            int x0 = chunk.getPos().getMinBlockX();
            int z0 = chunk.getPos().getMinBlockZ();
            for (int i = 0; i < sections.length; i++) {
                var section = sections[i];
                if (section == null || section.hasOnlyAir()) {
                    continue;
                }
                int y0 = net.minecraft.core.SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(i));
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            var state = section.getBlockState(x, y, z);
                            if (!state.isAir()) {
                                action.accept(pos.set(x0 + x, y0 + y, z0 + z), state);
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Every block whose state passes {@code test}, on the sub-level's loaded plot chunks. Asks each chunk section's
     * own list of block kinds first, so sections without any are skipped whole.
     */
    public static void matching(SubLevel sub, Predicate<net.minecraft.world.level.block.state.BlockState> test,
                                java.util.function.BiConsumer<net.minecraft.core.BlockPos, net.minecraft.world.level.block.state.BlockState> action) {
        java.util.Map<net.minecraft.world.level.block.state.BlockState, Boolean> known = new java.util.IdentityHashMap<>();
        Predicate<net.minecraft.world.level.block.state.BlockState> once =
                state -> !state.isAir() && known.computeIfAbsent(state, test::test);
        net.minecraft.core.BlockPos.MutableBlockPos pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (PlotChunkHolder holder : sub.getPlot().getLoadedChunks()) {
            LevelChunk chunk = holder.getChunk();
            if (chunk == null) {
                continue;
            }
            var sections = chunk.getSections();
            int x0 = chunk.getPos().getMinBlockX();
            int z0 = chunk.getPos().getMinBlockZ();
            for (int i = 0; i < sections.length; i++) {
                var section = sections[i];
                if (section == null || section.hasOnlyAir() || !section.maybeHas(once)) {
                    continue;
                }
                int y0 = net.minecraft.core.SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(i));
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            var state = section.getBlockState(x, y, z);
                            if (once.test(state)) {
                                action.accept(pos.set(x0 + x, y0 + y, z0 + z), state);
                            }
                        }
                    }
                }
            }
        }
    }

    /** All block entities of that class on the sub-level. */
    public static <T extends BlockEntity> List<T> all(SubLevel sub, Class<T> type) {
        List<T> out = new ArrayList<>();
        for (PlotChunkHolder holder : sub.getPlot().getLoadedChunks()) {
            LevelChunk chunk = holder.getChunk();
            if (chunk == null) {
                continue;
            }
            for (BlockEntity be : chunk.getBlockEntities().values()) {
                if (type.isInstance(be) && !be.isRemoved()) {
                    out.add(type.cast(be));
                }
            }
        }
        return out;
    }
}
