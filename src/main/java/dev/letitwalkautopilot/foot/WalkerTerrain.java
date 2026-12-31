package dev.letitwalkautopilot.foot;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.walker.LegRuntime;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.compat.WalkerOwners;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.letitwalkautopilot.util.WalkerTweaks;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * What heavy walkers do to the world: logs in the way of a heavy or fast one break, and its feet leave prints. Only
 * players' walkers do this, never wild mechs, and never in a claim of someone who is not a friend of the owner.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID)
public final class WalkerTerrain {
    /** Logs one walker breaks per tick at most; the rest follow in the next ticks. */
    private static final int MOST_PER_TICK = 48;
    /** How close to a part a log breaks, so the walker does not bump into it first. */
    private static final double MARGIN = 0.15;

    private static final Map<WalkerCoreBlockEntity, State> STATES = new WeakHashMap<>();
    /** True while Let it Walk plans the steps of a walker that breaks logs: they are no obstacle to its legs. */
    private static boolean ignoreLogs;

    private static final class State {
        Vec3 last;
        double speed;
        boolean breaks;
        long checked = Long.MIN_VALUE;
        boolean wild;
        @Nullable
        UUID owner;
    }

    private WalkerTerrain() {
    }

    private static State state(WalkerCoreBlockEntity be, ServerLevel level) {
        State s = STATES.computeIfAbsent(be, k -> new State());
        long now = level.getGameTime();
        if (s.checked == Long.MIN_VALUE || now - s.checked >= 40 || now < s.checked) {
            s.checked = now;
            s.wild = WalkerOwners.isWild(level, be);
            s.owner = WalkerOwners.ownerOf(level, be);
        }
        return s;
    }

    private static boolean allowed(State s, ServerLevel level, BlockPos pos) {
        return !s.wild && WalkerOwners.mayBreak(level, pos, s.owner);
    }

    // ---- Logs --------------------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (!AutopilotConfig.SPEC.isLoaded() || !AutopilotConfig.BREAK_LOGS.get()) {
            return;
        }
        for (WalkerCoreBlockEntity be : WalkerTweaks.walkers()) {
            if (be.isRemoved() || !(be.getLevel() instanceof ServerLevel level) || !level.isLoaded(be.getBlockPos())
                    || !(Sable.HELPER.getContaining(level, be.getBlockPos()) instanceof ServerSubLevel hull)
                    || hull.isRemoved()) {
                continue;
            }
            State s = state(be, level);
            Vector3d p = new Vector3d(hull.logicalPose().position());
            Vec3 at = new Vec3(p.x, p.y, p.z);
            double moved = s.last == null ? 0 : at.distanceTo(s.last);
            s.last = at;
            s.speed = moved > 8 ? 0 : moved;   // further than that in a tick is a teleport
            double fast = s.speed * 20;
            s.breaks = !s.wild && (be.totalMass >= AutopilotConfig.LOG_BREAK_MASS.get()
                    || 0.5 * be.totalMass * fast * fast >= AutopilotConfig.LOG_BREAK_ENERGY.get());
            if (s.breaks && (s.speed > 0.01 || stepping(be))) {
                breakLogs(be, level, hull, s);
            }
        }
    }

    private static boolean stepping(WalkerCoreBlockEntity be) {
        for (LegRuntime leg : be.legs) {
            if (leg.state == LegRuntime.State.SWING) {
                return true;
            }
        }
        return false;
    }

    private static void breakLogs(WalkerCoreBlockEntity be, ServerLevel level, ServerSubLevel hull, State s) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) {
            return;
        }
        double margin = MARGIN + Math.min(0.6, s.speed);
        int left = MOST_PER_TICK - breakAround(level, hull, margin, s, MOST_PER_TICK);
        for (LegRuntime leg : be.legs) {
            for (UUID id : leg.built.segments) {
                if (left <= 0) {
                    return;
                }
                if (container.getSubLevel(id) instanceof ServerSubLevel part && !part.isRemoved()) {
                    left -= breakAround(level, part, margin, s, left);
                }
            }
        }
    }

    private static int breakAround(ServerLevel level, ServerSubLevel part, double margin, State s, int most) {
        BoundingBox3dc box = part.boundingBox();
        int x0 = (int) Math.floor(box.minX() - margin), x1 = (int) Math.floor(box.maxX() + margin);
        int y0 = Math.max(level.getMinBuildHeight(), (int) Math.floor(box.minY() - margin));
        int y1 = Math.min(level.getMaxBuildHeight() - 1, (int) Math.floor(box.maxY() + margin));
        int z0 = (int) Math.floor(box.minZ() - margin), z1 = (int) Math.floor(box.maxZ() + margin);
        if (x1 - x0 > 512 || z1 - z0 > 512) {
            return 0;   // not a real place (a body being moved or removed)
        }
        int broken = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
            for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    continue;
                }
                for (int sy = y0 >> 4; sy <= y1 >> 4; sy++) {
                    LevelChunkSection section = chunk.getSection(chunk.getSectionIndexFromSectionY(sy));
                    if (section.hasOnlyAir() || !section.maybeHas(b -> b.is(BlockTags.LOGS))) {
                        continue;
                    }
                    int by = SectionPos.sectionToBlockCoord(sy);
                    for (int y = Math.max(y0, by); y <= Math.min(y1, by + 15); y++) {
                        for (int z = Math.max(z0, cz << 4); z <= Math.min(z1, (cz << 4) + 15); z++) {
                            for (int x = Math.max(x0, cx << 4); x <= Math.min(x1, (cx << 4) + 15); x++) {
                                if (section.getBlockState(x & 15, y & 15, z & 15).is(BlockTags.LOGS)
                                        && touches(level, part, x, y, z, margin)
                                        && allowed(s, level, pos.set(x, y, z))) {
                                    level.destroyBlock(pos.immutable(), false);
                                    if (++broken >= most) {
                                        return broken;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return broken;
    }

    /** Whether a solid block of the part reaches into the log's space. Logs it stands on or passes over are spared. */
    private static boolean touches(ServerLevel level, ServerSubLevel part, int x, int y, int z, double margin) {
        Pose3dc pose = part.logicalPose();
        double r = 0.5 + margin;
        BlockPos last = null;
        for (int i = 0; i < 27; i++) {
            Vec3 point = new Vec3(x + 0.5 + (i % 3 - 1) * r, y + 0.5 + (i / 3 % 3 - 1) * r, z + 0.5 + (i / 9 - 1) * r);
            BlockPos on = BlockPos.containing(pose.transformPositionInverse(point));
            if (on.equals(last)) {
                continue;
            }
            last = on;
            BlockState state = level.getBlockState(on);
            if (!state.isAir() && !state.getCollisionShape(level, on).isEmpty()
                    && y + 1 > pose.transformPosition(Vec3.atCenterOf(on)).y - 0.5 + 0.3) {
                return true;
            }
        }
        return false;
    }

    /** Around Let it Walk's step planning for one walker. */
    public static void planning(@Nullable WalkerCoreBlockEntity be) {
        State s = be == null ? null : STATES.get(be);
        ignoreLogs = s != null && s.breaks && AutopilotConfig.BREAK_LOGS.get();
    }

    public static boolean noObstacle(BlockState state) {
        return ignoreLogs && state.is(BlockTags.LOGS);
    }

    // ---- Footprints --------------------------------------------------------------------------------------------

    /** Leaves the print of a foot that just came down: whatever its palm and toes rest on. */
    static void footprint(WalkerCoreBlockEntity be, ServerLevel level, ServerSubLevel body, FootRig rig, Vec3 up) {
        if (!AutopilotConfig.SPEC.isLoaded() || !AutopilotConfig.FOOTPRINTS.get() || up.y < 0.7) {
            return;
        }
        boolean grass = be.totalMass >= AutopilotConfig.GRASS_FOOTPRINT_MASS.get();
        boolean stone = be.totalMass >= AutopilotConfig.STONE_FOOTPRINT_MASS.get();
        if (!grass && !stone) {
            return;
        }
        State s = state(be, level);
        if (s.wild) {
            return;
        }
        Map<BlockPos, Boolean> done = new HashMap<>();
        for (FootRig.Pad pad : rig.pads(level)) {
            Pose3dc pose = rig.pose(level, pad.part());
            if (pose == null) {
                continue;
            }
            for (int i = 0; i < 4; i++) {   // four points per block, so a turned foot leaves no gaps
                Vec3 p = pose.transformPosition(pad.plot().add(i % 2 * 0.6 - 0.3, 0, i / 2 * 0.6 - 0.3));
                BlockPos pos = BlockPos.containing(p.x, p.y - 0.4, p.z);
                if (done.putIfAbsent(pos, true) == null) {
                    press(level, pos, grass, stone, s);
                }
            }
        }
    }

    private static void press(ServerLevel level, BlockPos pos, boolean grass, boolean stone, State s) {
        if (!level.isLoaded(pos)) {
            return;
        }
        BlockState state = level.getBlockState(pos);
        if (state.getCollisionShape(level, pos).isEmpty() || state.is(Blocks.SNOW)) {
            pos = pos.below();   // through plants and thin snow
            state = level.getBlockState(pos);
        }
        Block to = grass && state.is(Blocks.GRASS_BLOCK) ? Blocks.COARSE_DIRT
                : stone && state.is(Blocks.STONE) ? Blocks.COBBLESTONE : null;
        BlockPos above = pos.above();
        if (to != null && !level.getBlockState(above).isCollisionShapeFullBlock(level, above)
                && allowed(s, level, pos)) {
            level.setBlock(pos, to.defaultBlockState(), Block.UPDATE_ALL);
        }
    }

    /** A foot came down (Let it Walk plays its step sound). */
    public static void footfall(LegRuntime leg) {
        if (!leg.arm) {
            FootRig.of(leg.built).print = 2;
        }
    }
}
