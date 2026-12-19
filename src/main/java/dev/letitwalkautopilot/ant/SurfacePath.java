package dev.letitwalkautopilot.ant;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.Predicate;

/**
 * Path finding over block surfaces, for a mob that climbs walls and ceilings.
 * <p>
 * A node is one face of a solid block that the mob can stand on: {@code pos} is the block, {@code face} points away
 * from it into the open cell the mob is in. From a node the mob can go four ways (the four directions along the face):
 * onto the next block's same face (flat), up onto a wall in front of it (inner corner), or around the edge of its own
 * block onto the side face (outer corner).
 */
public final class SurfacePath {
    public record Node(BlockPos pos, Direction face) {
        /** The point on the face where the mob stands. */
        public Vec3 point() {
            return Vec3.atCenterOf(pos).add(Vec3.atLowerCornerOf(face.getNormal()).scale(0.5));
        }
    }

    /** A point to walk through and the surface normal there (the mob's "up"). */
    public record Waypoint(Vec3 pos, Vec3 up) {
    }

    private SurfacePath() {
    }

    /**
     * A cell the mob can be in: no water, lava or harmful block, and nothing solid except something very thin lying
     * on its floor (a carpet, a snow layer).
     */
    public static boolean open(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!state.getFluidState().isEmpty() || dangerous(state)) {
            return false;
        }
        VoxelShape shape = state.getCollisionShape(level, pos);
        return shape.isEmpty() || (shape.min(Direction.Axis.Y) <= 0.0 && shape.max(Direction.Axis.Y) <= 0.2);
    }

    /**
     * A face of a block the mob can stand on: a full face, or the top of an almost full-height block (a dirt path,
     * farmland, soul sand, a chest), with an open cell in front of it. Harmful blocks are never stood on.
     */
    public static boolean standable(Level level, BlockPos pos, Direction face) {
        if (!level.isLoaded(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        if (dangerous(state) || !open(level, pos.relative(face))) {
            return false;
        }
        if (state.isFaceSturdy(level, pos, face)) {
            return true;
        }
        return face == Direction.UP && state.getCollisionShape(level, pos).max(Direction.Axis.Y) >= 0.8;
    }

    /** Blocks that hurt to touch or stand in. */
    public static boolean dangerous(BlockState state) {
        return state.is(BlockTags.FIRE) || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CACTUS)
                || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.WITHER_ROSE) || state.is(Blocks.POWDER_SNOW)
                || state.is(Blocks.LAVA_CAULDRON) || state.is(Blocks.POINTED_DRIPSTONE)
                || (state.is(BlockTags.CAMPFIRES) && state.getValue(CampfireBlock.LIT));
    }

    /** The node the mob is standing on, looking around its position for the closest standable face. */
    public static Node nearest(Level level, Vec3 at, Direction preferred) {
        BlockPos cell = BlockPos.containing(at.add(Vec3.atLowerCornerOf(preferred.getNormal()).scale(0.1)));
        Node best = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockPos c : BlockPos.betweenClosed(cell.offset(-1, -1, -1), cell.offset(1, 1, 1))) {
            for (Direction face : Direction.values()) {
                BlockPos block = c.relative(face.getOpposite());
                if (!standable(level, block, face)) {
                    continue;
                }
                Node n = new Node(block.immutable(), face);
                double d = n.point().distanceToSqr(at) - (face == preferred ? 0.05 : 0);
                if (d < bestDist) {
                    bestDist = d;
                    best = n;
                }
            }
        }
        return best;
    }

    private static List<Node> neighbours(Level level, Node n) {
        List<Node> out = new ArrayList<>(4);
        for (Direction t : Direction.values()) {
            if (t.getAxis() == n.face.getAxis()) {
                continue;
            }
            BlockPos above = n.pos.relative(n.face);
            BlockPos inner = above.relative(t);
            if (!open(level, inner)) {
                // A wall in front: climb onto it (its face looking back at us).
                if (standable(level, inner, t.getOpposite())) {
                    out.add(new Node(inner.immutable(), t.getOpposite()));
                }
                continue;
            }
            BlockPos flat = n.pos.relative(t);
            if (standable(level, flat, n.face)) {
                out.add(new Node(flat.immutable(), n.face));
            } else if (open(level, flat) && standable(level, n.pos, t)) {
                // Nothing to step on ahead: wrap around the edge of our own block.
                out.add(new Node(n.pos, t));
            }
        }
        return out;
    }

    /**
     * A* from {@code start} to the first node that {@code goal} accepts, within {@code maxNodes} expansions and
     * {@code range} blocks of the start. Returns the waypoints to walk, or null when there is no way. With
     * {@code closest}, a failed search returns the way to the node that got closest to the target instead.
     */
    public static List<Waypoint> find(Level level, Node start, Vec3 target, Predicate<Node> goal, int maxNodes,
                                      double range, boolean closest) {
        if (start == null) {
            return null;
        }
        record Entry(Node node, double f) {
        }
        Map<Node, Node> parent = new HashMap<>();
        Map<Node, Double> cost = new HashMap<>();
        PriorityQueue<Entry> open = new PriorityQueue<>((a, b) -> Double.compare(a.f, b.f));
        Vec3 origin = start.point();
        double rangeSq = range * range;
        cost.put(start, 0.0);
        open.add(new Entry(start, start.point().distanceTo(target)));
        int expanded = 0;
        Node best = start;
        double bestH = start.point().distanceToSqr(target);
        while (!open.isEmpty() && expanded++ < maxNodes) {
            Node n = open.poll().node;
            if (goal.test(n)) {
                return build(parent, n);
            }
            double h = n.point().distanceToSqr(target);
            if (h < bestH) {
                bestH = h;
                best = n;
            }
            double g = cost.get(n);
            for (Node m : neighbours(level, n)) {
                if (m.point().distanceToSqr(origin) > rangeSq) {
                    continue;
                }
                // Changing surface costs a little more, so it keeps to floors when it can.
                double step = m.face == n.face ? 1.0 : 1.4;
                double ng = g + step;
                Double old = cost.get(m);
                if (old == null || ng < old) {
                    cost.put(m, ng);
                    parent.put(m, n);
                    open.add(new Entry(m, ng + m.point().distanceTo(target)));
                }
            }
        }
        return closest && best != start ? build(parent, best) : null;
    }

    private static List<Waypoint> build(Map<Node, Node> parent, Node end) {
        List<Node> nodes = new ArrayList<>();
        for (Node n = end; n != null; n = parent.get(n)) {
            nodes.add(0, n);
        }
        List<Waypoint> out = new ArrayList<>();
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            Vec3 up = Vec3.atLowerCornerOf(n.face.getNormal());
            if (i > 0) {
                Node p = nodes.get(i - 1);
                if (p.face != n.face) {
                    // Go through the shared edge so the body follows the corner instead of cutting through it.
                    Vec3 pUp = Vec3.atLowerCornerOf(p.face.getNormal());
                    Vec3 t = travel(p, n);
                    Vec3 edge = Vec3.atCenterOf(p.pos).add(pUp.scale(0.5)).add(t.scale(0.5));
                    out.add(new Waypoint(edge, pUp.add(up).normalize()));
                }
            }
            out.add(new Waypoint(n.point(), up));
        }
        return out;
    }

    /** The direction along the first face that leads to the second node. */
    private static Vec3 travel(Node from, Node to) {
        if (to.pos.equals(from.pos)) {
            return Vec3.atLowerCornerOf(to.face.getNormal());          // around the outer edge
        }
        return Vec3.atLowerCornerOf(to.face.getOpposite().getNormal()); // up the inner wall
    }
}
