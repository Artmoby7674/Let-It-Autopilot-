package dev.letitwalkautopilot.path;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/** A* path planner over an integer (x, z) grid with height-aware movement costs. */
public final class AStarPlanner {

    /** Read-only view of the world that the planner queries for each column. */
    public interface Terrain {
        /** Returns the walkable surface height at this column, or Integer.MIN_VALUE if there is none. */
        int groundY(int x, int z);

        /** The ground height where the walker stands now, whatever is around it. */
        default int startY(int x, int z) {
            return groundY(x, z);
        }

        /** Whether nothing stands between two neighbouring columns that are free themselves. */
        default boolean canStep(int fromX, int fromZ, int x, int z) {
            return true;
        }

        /** How many times dearer than open ground a step into this column is (a tight squeeze). */
        default double dearness(int x, int z) {
            return 1;
        }

        /** Returns true if this column contains water. */
        boolean isWater(int x, int z);

        /** Returns true if this column holds a solid obstacle the walker cannot pass at its height. */
        boolean isBlocked(int x, int z);
    }

    /** Outcome of a planning call: the path as turn points from start to end, and whether the goal was reached. */
    public record Result(List<int[]> path, boolean reached) {
    }

    private static final double SQRT2 = Math.sqrt(2.0);
    private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] DZ = {0, 0, 1, -1, 1, -1, 1, -1};

    private final int maxRadius;
    private final double waterCost;
    private final int maxStep;
    private final int nodeLimit;

    /** Creates a planner with a 128 block radius, no water hovering, a step of 1, and a 20000 node limit. */
    public AStarPlanner() {
        this(128, Double.POSITIVE_INFINITY, 1, 20000);
    }

    /**
     * Creates a planner with the given settings.
     *
     * @param maxRadius the furthest Euclidean distance in blocks the search may reach from the start
     * @param waterCost cost of one step through water (as against 1 for flat ground); infinity forbids water
     * @param maxStep the largest height change between neighbouring cells the walker can climb
     * @param nodeLimit the maximum number of nodes the search may expand before giving up
     */
    public AStarPlanner(int maxRadius, double waterCost, int maxStep, int nodeLimit) {
        this.maxRadius = maxRadius;
        this.waterCost = waterCost;
        this.maxStep = maxStep;
        this.nodeLimit = nodeLimit;
    }

    /**
     * Plans a path from the start column to the goal column.
     * If the goal cannot be reached, returns the partial path to the expanded node closest to the goal.
     *
     * @param terrain the world to plan over
     * @param startX the start x coordinate
     * @param startZ the start z coordinate
     * @param goalX the goal x coordinate
     * @param goalZ the goal z coordinate
     * @return the smoothed path (turn points only, start first) and whether the goal was reached
     */
    public Result plan(Terrain terrain, int startX, int startZ, int goalX, int goalZ) {
        Long2ObjectOpenHashMap<Node> best = new Long2ObjectOpenHashMap<>();
        LongOpenHashSet closed = new LongOpenHashSet();
        PriorityQueue<Node> open = new PriorityQueue<>(
                Comparator.comparingDouble((Node n) -> n.f).thenComparingDouble(n -> n.h));

        Node start = new Node(startX, startZ, terrain.startY(startX, startZ), 0.0,
                octile(startX - goalX, startZ - goalZ), null);
        best.put(key(startX, startZ), start);
        open.add(start);
        Node closest = start;
        int expanded = 0;

        while (!open.isEmpty()) {
            Node cur = open.poll();
            long curKey = key(cur.x, cur.z);
            if (closed.contains(curKey) || best.get(curKey) != cur) {
                continue;
            }
            if (cur.x == goalX && cur.z == goalZ) {
                return new Result(smooth(trace(cur)), true);
            }
            if (cur.h < closest.h || (cur.h == closest.h && cur.g < closest.g)) {
                closest = cur;
            }
            if (expanded >= nodeLimit) {
                break;
            }
            expanded++;
            closed.add(curKey);

            for (int d = 0; d < DX.length; d++) {
                int nx = cur.x + DX[d];
                int nz = cur.z + DZ[d];
                long dxr = nx - startX;
                long dzr = nz - startZ;
                if (dxr * dxr + dzr * dzr > (long) maxRadius * maxRadius) {
                    continue;
                }
                long nk = key(nx, nz);
                if (closed.contains(nk)) {
                    continue;
                }
                double stepLen = d < 4 ? 1.0 : SQRT2;
                if (d >= 4 && (!passable(terrain, cur.x + DX[d], cur.z) || !passable(terrain, cur.x, cur.z + DZ[d]))) {
                    continue;   // a diagonal step may not cut the corner of a blocked cell
                }
                double stepCost = moveCost(terrain, cur, nx, nz, stepLen);
                if (Double.isInfinite(stepCost)) {
                    continue;
                }
                double g = cur.g + stepCost;
                Node old = best.get(nk);
                if (old != null && old.g <= g) {
                    continue;
                }
                Node next = new Node(nx, nz, terrain.groundY(nx, nz), g,
                        octile(nx - goalX, nz - goalZ), cur);
                best.put(nk, next);
                open.add(next);
            }
        }
        return new Result(smooth(trace(closest)), false);
    }

    /** Returns the cost of stepping from a node into (nx, nz), or positive infinity if the step is impassable. */
    private double moveCost(Terrain terrain, Node from, int nx, int nz, double stepLen) {
        if (terrain.isBlocked(nx, nz)) {
            return Double.POSITIVE_INFINITY;
        }
        int ny = terrain.groundY(nx, nz);
        if (ny == Integer.MIN_VALUE || !terrain.canStep(from.x, from.z, nx, nz)) {
            return Double.POSITIVE_INFINITY;
        }
        long dy = Math.abs((long) ny - from.y);
        if (dy > maxStep) {
            return Double.POSITIVE_INFINITY;
        }
        if (terrain.isWater(nx, nz)) {
            return waterCost * stepLen * terrain.dearness(nx, nz);
        }
        return (1.0 + 2.0 * dy) * stepLen * terrain.dearness(nx, nz);
    }

    /** True if a cell can be stood on at all (ignores height and water). */
    private static boolean passable(Terrain terrain, int x, int z) {
        return !terrain.isBlocked(x, z) && terrain.groundY(x, z) != Integer.MIN_VALUE;
    }

    /** Returns the octile distance for the given offsets, which is admissible for this cost model. */
    private static double octile(int dx, int dz) {
        int ax = Math.abs(dx);
        int az = Math.abs(dz);
        return Math.max(ax, az) + (SQRT2 - 1.0) * Math.min(ax, az);
    }

    /** Packs an (x, z) pair into a single map key. */
    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    /** Walks parent links from the end node back to the start, returning points in start-to-end order. */
    private static List<int[]> trace(Node end) {
        List<int[]> pts = new ArrayList<>();
        for (Node n = end; n != null; n = n.parent) {
            pts.add(new int[] {n.x, n.z});
        }
        Collections.reverse(pts);
        return pts;
    }

    /** Removes intermediate points that continue in the same direction as the step before them. */
    private static List<int[]> smooth(List<int[]> raw) {
        if (raw.size() < 3) {
            return raw;
        }
        List<int[]> out = new ArrayList<>();
        out.add(raw.get(0));
        for (int i = 1; i < raw.size() - 1; i++) {
            int[] a = raw.get(i - 1);
            int[] b = raw.get(i);
            int[] c = raw.get(i + 1);
            int d1x = b[0] - a[0];
            int d1z = b[1] - a[1];
            int d2x = c[0] - b[0];
            int d2z = c[1] - b[1];
            boolean collinear = d1x * d2z - d1z * d2x == 0 && d1x * d2x + d1z * d2z > 0;
            if (!collinear) {
                out.add(b);
            }
        }
        out.add(raw.get(raw.size() - 1));
        return out;
    }

    /** Immutable search node holding the cost so far, the heuristic, and the parent link. */
    private static final class Node {
        final int x;
        final int z;
        final int y;
        final double g;
        final double h;
        final double f;
        final Node parent;

        Node(int x, int z, int y, double g, double h, Node parent) {
            this.x = x;
            this.z = z;
            this.y = y;
            this.g = g;
            this.h = h;
            this.f = g + h;
            this.parent = parent;
        }
    }
}
