package dev.letitwalkautopilot.util;

import dev.letitwalk.content.LegJointBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Honey-glued legs. Let it Walk builds each leg piece from every block touching the block its joint faces, so legs
 * (and the body) that touch merge into one. Here a honey glue box that holds the block a leg joint faces marks a leg
 * piece exactly: that piece is only the glued blocks, and the body and the other legs leave those blocks alone.
 * Legs without glue assemble as before. Only first assembly (and its preview) uses this, as Let it Walk's later
 * re-scans already keep assembled legs apart.
 */
public final class LegGlue {
    /** How far from the core glue is looked for. */
    private static final double REACH = 96;
    /** At most this many glued blocks are considered (a guard against huge glue boxes). */
    private static final int MAX_BLOCKS = 65536;

    /** The assembly running on this thread (Let it Walk's first assembly or its preview), or null. */
    private static final ThreadLocal<Context> CURRENT = new ThreadLocal<>();

    private LegGlue() {
    }

    private static final class Context {
        final ServerLevel level;
        final BlockPos core;
        /** Each glued block of a leg, mapped to its glue group (found at the body's fill). */
        Map<BlockPos, Integer> group = Map.of();

        Context(ServerLevel level, BlockPos core) {
            this.level = level;
            this.core = core;
        }
    }

    /** A first assembly (or its preview) starts on this thread. */
    public static void begin(ServerLevel level, BlockPos core) {
        CURRENT.set(new Context(level, core.immutable()));
    }

    /** It ended (or a re-scan, which this leaves alone, starts). */
    public static void end() {
        CURRENT.remove();
    }

    /** The exclude set for the body's flood fill from the core: the body leaves glued leg blocks alone. */
    public static Set<BlockPos> hullExclude(Set<BlockPos> exclude) {
        Context ctx = CURRENT.get();
        if (ctx == null) {
            return exclude;
        }
        ctx.group = groups(ctx.level, ctx.core);
        if (ctx.group.isEmpty()) {
            return exclude;
        }
        Map<BlockPos, Integer> group = ctx.group;
        // A hip joint stays reachable, so a glue box that also covers it does not cut the leg off. A joint that
        // another joint points into is inside a leg (a hinge below a swivel, say), so the body leaves it alone even
        // when it is set into body blocks.
        return new Excluding(exclude, origin -> p -> group.containsKey(p)
                && (!(ctx.level.getBlockState(p).getBlock() instanceof LegJointBlock) || facedByJoint(ctx.level, p)));
    }

    /** Whether a leg joint next to this block faces into it (the block starts or is part of a leg piece). */
    private static boolean facedByJoint(ServerLevel level, BlockPos p) {
        for (Direction d : Direction.values()) {
            BlockState s = level.getBlockState(p.relative(d));
            if (s.getBlock() instanceof LegJointBlock && s.getValue(LegJointBlock.FACING) == d.getOpposite()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The exclude set for a leg piece's flood fill. Let it Walk's fill first asks the set about its starting block
     * (the block the joint faces), so that first question tells which glue, if any, this piece is.
     */
    public static Set<BlockPos> segmentExclude(Set<BlockPos> used) {
        Context ctx = CURRENT.get();
        if (ctx == null || ctx.group.isEmpty()) {
            return used;
        }
        Map<BlockPos, Integer> group = ctx.group;
        return new Excluding(used, origin -> {
            Integer mine = group.get(origin);
            if (mine == null) {
                // An unglued leg piece: it may not take blocks glued to another leg.
                return group::containsKey;
            }
            // A glued leg piece: only the blocks of its own glue.
            return p -> !mine.equals(group.get(p));
        });
    }

    /** Glued blocks of legs near the core, grouped by overlapping glue boxes. */
    private static Map<BlockPos, Integer> groups(ServerLevel level, BlockPos core) {
        List<AABB> boxes = new ArrayList<>();
        AABB area = new AABB(core).inflate(REACH);
        for (Entity e : level.getEntities((Entity) null, area, GlueCarry::isHoney)) {
            boxes.add(e.getBoundingBox().deflate(1.0e-3));
        }
        if (boxes.isEmpty()) {
            return Map.of();
        }
        // Group boxes that overlap (boxes that only touch stay apart, so two legs glued side by side stay apart).
        int[] parent = new int[boxes.size()];
        for (int i = 0; i < parent.length; i++) {
            parent[i] = i;
        }
        for (int i = 0; i < boxes.size(); i++) {
            for (int j = i + 1; j < boxes.size(); j++) {
                if (boxes.get(i).intersects(boxes.get(j))) {
                    parent[find(parent, i)] = find(parent, j);
                }
            }
        }
        Map<BlockPos, Integer> all = new HashMap<>();
        for (int i = 0; i < boxes.size() && all.size() < MAX_BLOCKS; i++) {
            AABB box = boxes.get(i);
            int g = find(parent, i);
            for (BlockPos p : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ),
                    BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
                if (box.contains(p.getCenter()) && !level.getBlockState(p).isAir()) {
                    all.putIfAbsent(p.immutable(), g);
                }
            }
        }
        // Only glue that holds the block a leg joint faces marks a leg; other honey glue is left as it was.
        Set<Integer> legs = new java.util.HashSet<>();
        for (Map.Entry<BlockPos, Integer> e : all.entrySet()) {
            for (Direction d : Direction.values()) {
                BlockState s = level.getBlockState(e.getKey().relative(d));
                if (s.getBlock() instanceof LegJointBlock && s.getValue(LegJointBlock.FACING) == d.getOpposite()) {
                    legs.add(e.getValue());
                    break;
                }
            }
        }
        all.values().removeIf(g -> !legs.contains(g));
        return all;
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    /**
     * A set that also counts as containing whatever a test accepts; the test is picked from the first block asked
     * about (the fill's starting block). Only contains() is used by the fill.
     */
    private static final class Excluding extends AbstractSet<BlockPos> {
        private final Set<BlockPos> base;
        private final Function<BlockPos, Predicate<BlockPos>> pick;
        private Predicate<BlockPos> extra;

        Excluding(Set<BlockPos> base, Function<BlockPos, Predicate<BlockPos>> pick) {
            this.base = base;
            this.pick = pick;
        }

        @Override
        public boolean contains(Object o) {
            if (!(o instanceof BlockPos p)) {
                return false;
            }
            if (extra == null) {
                extra = pick.apply(p.immutable());
            }
            return base.contains(p) || extra.test(p);
        }

        @Override
        public Iterator<BlockPos> iterator() {
            return base.iterator();
        }

        @Override
        public int size() {
            return base.size();
        }
    }
}
