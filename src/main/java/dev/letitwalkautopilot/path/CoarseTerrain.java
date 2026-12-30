package dev.letitwalkautopilot.path;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;
import net.minecraft.world.level.material.FluidState;


/**
 * The world simplified into square cells as wide as the mech, for the A* planner. Cell (0, 0) is centred on the
 * mech, so the route's points are cell centres a mech-width apart. Big mechs get big cells and plan coarsely; small
 * mechs get 1-block cells and plan precisely.
 *
 * <p>Each cell is sampled on a small grid that reaches one sample past its edges. A cell is blocked when any two
 * neighbouring samples differ by more than the legs can step over that distance (a wall, a cube, a cliff), when it
 * has lava, or when it is in an unloaded chunk. Gentle slopes stay walkable. Chunks are never loaded.
 */
public final class CoarseTerrain implements AStarPlanner.Terrain {
    /** {@code tight}: something stands within the mech's width, but not under its middle half. */
    private record Cell(int height, boolean blocked, boolean water, boolean tight) {
    }

    private static final Cell UNKNOWN = new Cell(Integer.MIN_VALUE, true, false, false);

    private final ServerLevel level;
    private final double originX;
    private final double originZ;
    private final int cellSize;
    private final int maxStep;
    private final int area;
    private final int stride;
    private final Long2ObjectOpenHashMap<Cell> cells = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<int[]> columns = new Long2ObjectOpenHashMap<>();   // {height, fluid: 0 none, 1 water, 2 lava}

    /**
     * @param cellSize grid spacing in blocks (the mech's width far away, finer near the goal)
     * @param area     width of the square each cell checks (the mech's width), so the route always fits the mech
     * @param maxStep  the tallest step the legs take in one block
     */
    public CoarseTerrain(ServerLevel level, double originX, double originZ, int cellSize, int area, int maxStep) {
        this.level = level;
        this.originX = originX;
        this.originZ = originZ;
        this.cellSize = Math.max(1, cellSize);
        this.area = Math.max(this.cellSize, area);
        this.maxStep = Math.max(1, maxStep);
        this.stride = Math.max(1, this.area / 6);
    }

    public int cellSize() {
        return cellSize;
    }

    /** Cell coordinate of a world position. */
    public int cellOf(double world, boolean xAxis) {
        double origin = xAxis ? originX : originZ;
        return (int) Math.round((world - origin) / cellSize);
    }

    /** World coordinate of a cell's centre. */
    public double centreOf(int cell, boolean xAxis) {
        return (xAxis ? originX : originZ) + (double) cell * cellSize;
    }

    @Override
    public int groundY(int x, int z) {
        Cell c = cell(x, z);
        return isBlocked(x, z) ? Integer.MIN_VALUE : c.height();
    }

    @Override
    public int startY(int x, int z) {
        int[] col = column(Mth.floor(centreOf(x, true)), Mth.floor(centreOf(z, false)));
        return col == null ? level.getSeaLevel() : col[0];
    }

    @Override
    public boolean isWater(int x, int z) {
        return cell(x, z).water();
    }

    /**
     * A mech standing right beside a tree or wall is inside cells that count as blocked for its width: close around
     * where it stands, those it can still squeeze through (nothing under its middle half) are only dear, so it can
     * walk away from what it stands against.
     */
    @Override
    public boolean isBlocked(int x, int z) {
        Cell c = cell(x, z);
        return c.blocked() && !(c.tight() && nearStart(x, z));
    }

    @Override
    public double dearness(int x, int z) {
        return cell(x, z).blocked() ? SQUEEZE_COST : 1;
    }

    /**
     * Squares checked at their whole width overlap, so nothing fits between two free ones. Tight ones are only checked
     * under their middle half: there, the strip between them is looked at too (a thin wall could stand in it).
     */
    @Override
    public boolean canStep(int fromX, int fromZ, int x, int z) {
        if (!cell(fromX, fromZ).blocked() && !cell(x, z).blocked()) {
            return true;
        }
        double x0 = centreOf(fromX, true);
        double z0 = centreOf(fromZ, false);
        double dx = centreOf(x, true) - x0;
        double dz = centreOf(z, false) - z0;
        double length = Math.hypot(dx, dz);
        int steps = (int) Math.ceil(length);
        int side = Math.max(1, area / 4);
        for (int s = -side; s <= side; s++) {
            int before = 0;
            for (int i = 0; i <= steps; i++) {
                double t = (double) i / steps;
                int[] col = column(Mth.floor(x0 + dx * t - dz / length * s), Mth.floor(z0 + dz * t + dx / length * s));
                if (col == null || col[1] == 2 || i > 0 && Math.abs(col[0] - before) > maxStep) {
                    return false;
                }
                before = col[0];
            }
        }
        return true;
    }

    private static final double SQUEEZE_COST = 6;

    private boolean nearStart(int x, int z) {
        return Math.max(Math.abs(x), Math.abs(z)) * cellSize <= area + 2 * stride;
    }

    /** The free cell nearest this one (itself if it is free), within {@code reach} cells, or null. */
    @Nullable
    public int[] freeNear(int x, int z, int reach) {
        int[] best = null;
        double bestSq = Double.MAX_VALUE;
        for (int r = 0; r <= reach && best == null; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r || isBlocked(x + dx, z + dz)) {
                        continue;
                    }
                    double sq = dx * dx + dz * dz;
                    if (sq < bestSq) {
                        bestSq = sq;
                        best = new int[]{x + dx, z + dz};
                    }
                }
            }
        }
        return best;
    }

    private Cell cell(int cx, int cz) {
        long key = ((long) cx << 32) | (cz & 0xFFFFFFFFL);
        Cell cell = cells.get(key);
        if (cell == null) {
            cell = sample(cx, cz, area, stride);
            if (cell.blocked() && cell != UNKNOWN && nearStart(cx, cz)) {
                Cell inner = sample(cx, cz, Math.max(1, area / 2), 0);
                if (!inner.blocked()) {
                    cell = new Cell(inner.height(), true, cell.water(), true);
                }
            }
            cells.put(key, cell);
        }
        return cell;
    }

    /** {@code margin}: how far past the edges of the square to look as well. */
    private Cell sample(int cx, int cz, int area, int margin) {
        double half = area / 2.0;
        int minX = Mth.floor(centreOf(cx, true) - half) - margin;
        int minZ = Mth.floor(centreOf(cz, false) - half) - margin;
        int count = (int) Math.ceil((area + 2.0 * margin) / stride);
        int[][] h = new int[count + 1][count + 1];
        int top = Integer.MIN_VALUE;
        boolean water = false;
        for (int i = 0; i <= count; i++) {
            for (int j = 0; j <= count; j++) {
                int x = minX + i * stride;
                int z = minZ + j * stride;
                int[] col = column(x, z);
                if (col == null || col[1] == 2) {
                    return UNKNOWN;   // unloaded or lava
                }
                int y = col[0];
                water |= col[1] == 1;
                h[i][j] = y;
                top = Math.max(top, y);
                // A sudden step between neighbouring samples that the legs cannot take: a wall, cube or cliff.
                int limit = maxStep * stride;
                if ((i > 0 && Math.abs(y - h[i - 1][j]) > limit) || (j > 0 && Math.abs(y - h[i][j - 1]) > limit)) {
                    return new Cell(top, true, water, false);
                }
            }
        }
        return new Cell(top, false, water, false);
    }

    /** Ground height and fluid of one column, cached because neighbouring cells overlap. Null if not loaded. */
    private int[] column(int x, int z) {
        long key = ((long) x << 32) | (z & 0xFFFFFFFFL);
        int[] col = columns.get(key);
        if (col == null && !columns.containsKey(key)) {
            if (level.hasChunk(x >> 4, z >> 4)) {
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                FluidState fluid = level.getFluidState(new BlockPos(x, y - 1, z));
                col = new int[]{y, fluid.is(FluidTags.LAVA) ? 2 : fluid.is(FluidTags.WATER) ? 1 : 0};
            }
            columns.put(key, col);
        }
        return col;
    }
}
