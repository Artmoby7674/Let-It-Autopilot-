package dev.letitwalkautopilot.weapon;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.SubLevel;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * WariumCE guns, rocket pods, loaders and machines run on a block tick that schedules the next one: it counts down
 * their cooldown, so a gun whose tick chain is lost fires what it holds and then never fires again. On walkers and
 * ships (Sable sub-levels) that chain can be lost, for example over a world reload: saved walkers were found with no
 * pending tick at all. This notes when each such block last ticked and restarts the ones that went quiet.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID)
public final class WariumTicks {
    private static final String MOD = "wariumce";
    private static final int CHECK_INTERVAL = 20;
    private static final int SCAN_INTERVAL = 200;
    /** A block that has not ticked for this long (in ticks) has lost its tick. */
    private static final int STALE = 200;

    private static final Map<Block, Boolean> SELF_TICKING = new HashMap<>();
    private static final Map<ServerLevel, Long2LongOpenHashMap> LAST_TICK = new WeakHashMap<>();
    private static final Map<UUID, List<BlockPos>> BLOCKS = new HashMap<>();
    private static final Map<UUID, Long> SCANNED = new HashMap<>();

    private WariumTicks() {
    }

    static void forgetAll() {
        LAST_TICK.clear();
        BLOCKS.clear();
        SCANNED.clear();
    }

    /** Called when any block's scheduled tick runs. */
    public static void ticked(ServerLevel level, BlockPos pos, Block block) {
        if (selfTicking(block)) {
            LAST_TICK.computeIfAbsent(level, l -> new Long2LongOpenHashMap()).put(pos.asLong(), level.getGameTime());
        }
    }

    /** A WariumCE block that overrides the scheduled tick (and so keeps rescheduling it). */
    private static boolean selfTicking(Block block) {
        return SELF_TICKING.computeIfAbsent(block, b -> {
            if (!MOD.equals(BuiltInRegistries.BLOCK.getKey(b).getNamespace())) {
                return false;
            }
            for (Class<?> c = b.getClass(); c != null && c != Block.class; c = c.getSuperclass()) {
                try {
                    c.getDeclaredMethod("tick", BlockState.class, ServerLevel.class, BlockPos.class, RandomSource.class);
                    return true;
                } catch (NoSuchMethodException ignored) {
                    // keep looking up the class tree
                }
            }
            return false;
        });
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (!WariumCompat.present() || event.getServer().getTickCount() % CHECK_INTERVAL != 0) {
            return;
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            SubLevelContainer container = SubLevelContainer.getContainer(level);
            if (container == null) {
                continue;
            }
            Long2LongOpenHashMap last = LAST_TICK.computeIfAbsent(level, l -> new Long2LongOpenHashMap());
            long now = level.getGameTime();
            int restarted = 0;
            for (SubLevel sub : List.copyOf(container.getAllSubLevels())) {
                for (BlockPos pos : blocks(level, sub, now)) {
                    long seen = last.getOrDefault(pos.asLong(), Long.MIN_VALUE);
                    if (seen == Long.MIN_VALUE || seen > now) {
                        last.put(pos.asLong(), now);   // just found (or the clock went back): give it time to tick
                        continue;
                    }
                    if (now - seen < STALE) {
                        continue;
                    }
                    BlockState state = level.getBlockState(pos);
                    if (!selfTicking(state.getBlock())) {
                        continue;
                    }
                    // Clear any stale entry first: a leftover one would make the new schedule a no-op.
                    level.getBlockTicks().clearArea(new BoundingBox(pos));
                    level.scheduleTick(pos, state.getBlock(), 1);
                    last.put(pos.asLong(), now);
                    restarted++;
                }
            }
            if (restarted > 0) {
                LetItWalkAutopilot.LOGGER.info("Restarted {} WariumCE blocks on walkers or ships that had stopped ticking", restarted);
            }
        }
    }

    /** The self-ticking WariumCE blocks in a sub-level, found from its block entities every few seconds. */
    private static List<BlockPos> blocks(ServerLevel level, SubLevel sub, long now) {
        UUID id = sub.getUniqueId();
        Long scanned = SCANNED.get(id);
        if (scanned != null && now - scanned >= 0 && now - scanned < SCAN_INTERVAL && BLOCKS.containsKey(id)) {
            return BLOCKS.get(id);
        }
        List<BlockPos> found = new ArrayList<>();
        BoundingBox3ic box = sub.getPlot().getBoundingBox();
        for (int cx = box.minX() >> 4; cx <= box.maxX() >> 4; cx++) {
            for (int cz = box.minZ() >> 4; cz <= box.maxZ() >> 4; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    continue;
                }
                for (BlockPos pos : chunk.getBlockEntities().keySet()) {
                    if (selfTicking(chunk.getBlockState(pos).getBlock())) {
                        found.add(pos.immutable());
                    }
                }
            }
        }
        BLOCKS.put(id, found);
        SCANNED.put(id, now);
        return found;
    }
}
