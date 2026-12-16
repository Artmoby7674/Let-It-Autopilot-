package dev.letitwalkautopilot.path;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;

import java.util.HashMap;
import java.util.Map;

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
    private record Cell(int height, boolean blocked, boolean water) {
    }

    private static final Cell UNKNOWN = new Cell(Integer.MIN_VALUE, true, false);

    private final ServerLevel level;
    private final double originX;
    private final double originZ;
    private final int cellSize;
    private final int maxStep;
    private final int area;
    private final int stride;
    private final Map<Long, Cell> cells = new HashMap<>();
    private final Map<Long, int[]> columns = new HashMap<>();   // {height, fluid: 0 none, 1 water, 2 lava}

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
        return c.blocked() ? Integer.MIN_VALUE : c.height();
    }

    @Override
    public boolean isWater(int x, int z) {
        return cell(x, z).water();
    }

    @Override
    public boolean isBlocked(int x, int z) {
        return cell(x, z).blocked();
    }

    private Cell cell(int cx, int cz) {
        return cells.computeIfAbsent(((long) cx << 32) | (cz & 0xFFFFFFFFL), k -> sample(cx, cz));
    }

    private Cell sample(int cx, int cz) {
        double half = area / 2.0;
        int minX = Mth.floor(centreOf(cx, true) - half) - stride;
        int minZ = Mth.floor(centreOf(cz, false) - half) - stride;
        int count = (int) Math.ceil((area + 2.0 * stride) / stride);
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
                    return new Cell(top, true, water);
                }
            }
        }
        return new Cell(top, false, water);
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
