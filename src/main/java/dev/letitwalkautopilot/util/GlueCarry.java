package dev.letitwalkautopilot.util;

import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Keeps Create's super glue and Create Simulated's honey glue on a walker when Let it Walk assembles it. Let it Walk
 * moves the blocks into a Sable sub-level itself and leaves glue behind in the world, so here (as Simulated does for
 * its own assembly) each glue touching the moved blocks is removed and made again at the same spot in the sub-level.
 * Honey glue is optional: it is only handled when Simulated is installed.
 */
public final class GlueCarry {
    private static final String HONEY_GLUE = "dev.simulated_team.simulated.content.entities.honey_glue.HoneyGlueEntity";
    private static Class<?> honeyClass;
    private static Constructor<?> honeyNew;
    private static Method honeySetBounds;
    private static boolean honeyLooked;

    private GlueCarry() {
    }

    /** Sable's assembly, plus moving the glue on those blocks along with them. */
    public static ServerSubLevel assemble(ServerLevel level, BlockPos anchor, Iterable<BlockPos> blocks,
                                          BoundingBox3ic bounds) {
        List<BlockPos> list = new ArrayList<>();
        // Plain water (or any other fluid block) is never part of a walker. When it sits on a walker, Let it Walk's
        // rescan counts it as a loose piece and splits it off into its own sub-level, where it vanishes. Leave it be.
        blocks.forEach(p -> {
            if (!(level.getBlockState(p).getBlock() instanceof LiquidBlock)) list.add(p.immutable());
        });
        if (list.isEmpty()) {
            return null;
        }
        if (!list.contains(anchor)) {
            anchor = list.get(0);
        }
        List<Entity> glues = List.of();
        try {
            glues = collect(level, list, bounds);
        } catch (RuntimeException | LinkageError e) {
            LetItWalkAutopilot.LOGGER.warn("Could not look for glue on a walker", e);
        }
        ServerSubLevel sub = SubLevelAssemblyHelper.assembleBlocks(level, anchor, list, bounds);
        if (sub != null && !glues.isEmpty()) {
            try {
                Vec3 shift = Vec3.atLowerCornerOf(sub.getPlot().getCenterBlock().subtract(anchor));
                move(level, glues, box -> box.move(shift));
            } catch (RuntimeException | LinkageError e) {
                LetItWalkAutopilot.LOGGER.warn("Could not move glue onto a walker", e);
            }
        }
        return sub;
    }

    /**
     * Sable's moveBlocks, plus moving the glue on those blocks along with them. Let it Walk moves each leg's blocks
     * back into the body this way when a walker is taken apart; without this the legs' glue stayed in the leg parts,
     * which are then deleted. (The body's own glue is taken back to the world by Create Simulated.)
     */
    public static void moveBlocks(ServerLevel level, SubLevelAssemblyHelper.AssemblyTransform transform,
                                  Iterable<BlockPos> blocks, Runnable original) {
        List<BlockPos> list = new ArrayList<>();
        blocks.forEach(p -> list.add(p.immutable()));
        List<Entity> glues = List.of();
        if (!list.isEmpty()) {
            try {
                AABB area = new AABB(list.get(0));
                for (BlockPos p : list) {
                    area = area.minmax(new AABB(p));
                }
                glues = collect(level, list, area);
            } catch (RuntimeException | LinkageError e) {
                LetItWalkAutopilot.LOGGER.warn("Could not look for glue on a walker leg", e);
            }
        }
        original.run();
        if (!glues.isEmpty()) {
            try {
                move(level, glues, box -> {
                    Vec3 a = transform.apply(new Vec3(box.minX, box.minY, box.minZ));
                    Vec3 b = transform.apply(new Vec3(box.maxX, box.maxY, box.maxZ));
                    return new AABB(a, b);
                });
            } catch (RuntimeException | LinkageError e) {
                LetItWalkAutopilot.LOGGER.warn("Could not move glue off a walker leg", e);
            }
        }
    }

    /** Glue entities that cover at least one of the blocks being assembled. */
    private static List<Entity> collect(ServerLevel level, List<BlockPos> blocks, BoundingBox3ic bounds) {
        return collect(level, blocks, bounds.toAABB());
    }

    private static List<Entity> collect(ServerLevel level, List<BlockPos> blocks, AABB bounds) {
        Set<BlockPos> set = new HashSet<>(blocks);
        AABB area = bounds.inflate(1);
        List<Entity> out = new ArrayList<>();
        for (Entity e : level.getEntities((Entity) null, area, GlueCarry::isGlue)) {
            AABB box = e.getBoundingBox().deflate(1.0e-3);
            for (BlockPos p : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ),
                    BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
                if (set.contains(p)) {
                    out.add(e);
                    break;
                }
            }
        }
        return out;
    }

    private static void move(ServerLevel level, List<Entity> glues, java.util.function.UnaryOperator<AABB> place) {
        int moved = 0;
        for (Entity old : glues) {
            if (old.isRemoved()) {
                continue;
            }
            AABB box = place.apply(old.getBoundingBox());
            Entity fresh = old instanceof SuperGlueEntity ? new SuperGlueEntity(level, box) : newHoney(level, box);
            if (fresh == null) {
                continue;
            }
            old.remove(Entity.RemovalReason.KILLED);
            level.addFreshEntity(fresh);
            if (!(fresh instanceof SuperGlueEntity) && honeySetBounds != null) {
                try {
                    honeySetBounds.invoke(fresh, box);
                } catch (ReflectiveOperationException e) {
                    LetItWalkAutopilot.LOGGER.warn("Could not size moved honey glue", e);
                }
            }
            moved++;
        }
        LetItWalkAutopilot.LOGGER.debug("Moved {} glue onto a walker", moved);
    }

    /** Whether this is Create Simulated's honey glue (false when Simulated is not installed). */
    public static boolean isHoney(Entity e) {
        return honey() != null && honey().isInstance(e);
    }

    private static boolean isGlue(Entity e) {
        return e instanceof SuperGlueEntity || (honey() != null && honey().isInstance(e));
    }

    private static Entity newHoney(Level level, AABB box) {
        if (honey() == null || honeyNew == null) {
            return null;
        }
        try {
            return (Entity) honeyNew.newInstance(level, box);
        } catch (ReflectiveOperationException e) {
            LetItWalkAutopilot.LOGGER.warn("Could not make honey glue on a walker", e);
            return null;
        }
    }

    /** Simulated's honey glue class, or null when Simulated is not installed. */
    private static Class<?> honey() {
        if (!honeyLooked) {
            honeyLooked = true;
            try {
                honeyClass = Class.forName(HONEY_GLUE);
                honeyNew = honeyClass.getConstructor(Level.class, AABB.class);
                honeySetBounds = honeyClass.getMethod("setBoundsAndSync", AABB.class);
            } catch (ReflectiveOperationException | LinkageError e) {
                honeyClass = null;
            }
        }
        return honeyClass;
    }
}
