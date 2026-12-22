package dev.letitwalkautopilot.weapon;

import dev.letitwalk.content.LegJointBlock;
import dev.letitwalk.content.WalkerCoreBlock;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.letitwalkautopilot.util.GlueCarry;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Splits a gun swivel that sits on a Sable structure into a fixed base and a turning turret part. The turret part is
 * everything built on the swivel's top face, found by flood fill. If that fill reaches back into the structure (the
 * walker core, a leg joint, or the block the swivel stands on) the turret is tied to the body some other way, so the
 * swivel stays whole and rigid. When the block on the swivel's top face is glued (super glue or honey glue), the glue
 * decides instead: the turret is what that glue holds, so a turret boxed in by the hull still turns. Turrets on turrets work: the new part's own swivels split in turn.
 * Splitting moves blocks, so it is queued and done at the end of the server tick, not while blocks are ticking.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID)
public final class TurretAssembly {
    private record Pending(ResourceKey<Level> dimension, BlockPos pos) {
    }

    private static final List<Pending> QUEUE = new ArrayList<>();

    /** How a split went, for the player who asked for it. */
    enum Result {
        DONE, NOTHING, ATTACHED, FAILED;

        String key() {
            return "message.letitwalk_autopilot.swivel." + switch (this) {
                case DONE -> "assembled";
                case NOTHING -> "nothing";
                case ATTACHED -> "attached";
                case FAILED -> "failed";
            };
        }
    }

    /** How far a turret on the world may reach from its swivel. */
    private static final int WORLD_REACH = 64;

    private TurretAssembly() {
    }

    static void queue(ServerLevel level, BlockPos pos) {
        QUEUE.add(new Pending(level.dimension(), pos.immutable()));
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (QUEUE.isEmpty()) {
            return;
        }
        List<Pending> now = new ArrayList<>(QUEUE);
        QUEUE.clear();
        for (Pending p : now) {
            ServerLevel level = event.getServer().getLevel(p.dimension());
            if (level != null) {
                try {
                    split(level, p.pos(), false);
                } catch (RuntimeException e) {
                    LetItWalkAutopilot.LOGGER.warn("Could not split the gun swivel at {}", p.pos(), e);
                }
            }
        }
    }

    /**
     * Splits the swivel at {@code pos} into base and turret. On its own (not {@code manual}) only on a structure; by
     * hand also on the world, where the base stays in the world and the turret turns against it.
     */
    static Result split(ServerLevel level, BlockPos pos, boolean manual) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof GunSwivelBlock)
                || state.getValue(GunSwivelBlock.PART) != GunSwivelBlock.Part.WHOLE) {
            return Result.FAILED;
        }
        SubLevel structure = Sable.HELPER.getContaining(level, pos);
        if (structure != null ? !(structure instanceof ServerSubLevel) : !manual) {
            return Result.FAILED;
        }
        if (!manual && TurretFold.recentlyFolded(level)) {
            return Result.FAILED;   // a walker is being taken apart: its folded swivels must not split off again (retried later)
        }
        Direction up = state.getValue(GunSwivelBlock.FACING);
        if (level.getBlockState(pos.relative(up)).isAir()) {
            return Result.NOTHING;
        }
        BoundingBox3ic box = structure != null ? structure.getPlot().getBoundingBox()
                : new BoundingBox3i(pos.getX() - WORLD_REACH, pos.getY() - WORLD_REACH, pos.getZ() - WORLD_REACH,
                        pos.getX() + WORLD_REACH, pos.getY() + WORLD_REACH, pos.getZ() + WORLD_REACH);
        Set<BlockPos> turret = gather(level, box, pos, up);
        if (turret == null || turret.isEmpty()) {
            return Result.ATTACHED;   // the turret is part of the body (or touches the ground)
        }
        addRiders(level, box, pos, turret);
        if (manual) {
            // Assembled by hand: swivels riding on the turret may split on their own again.
            for (BlockPos p : turret) {
                if (level.getBlockEntity(p) instanceof GunSwivelBlockEntity rider && rider.held()) {
                    rider.setHeld(false);
                }
            }
        }

        GunSwivelBlockEntity was = level.getBlockEntity(pos) instanceof GunSwivelBlockEntity whole ? whole : null;
        int[] limits = was != null ? was.limits() : null;
        // The head goes with the turret; the base is put back in the structure afterwards.
        BlockState head = state.setValue(GunSwivelBlock.PART, GunSwivelBlock.Part.HEAD);
        level.setBlock(pos, head, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        Set<BlockPos> blocks = new LinkedHashSet<>();
        blocks.add(pos);
        blocks.addAll(turret);
        ServerSubLevel part = GlueCarry.assemble(level, pos, blocks, bounds(blocks));
        if (part == null) {
            level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            return Result.FAILED;
        }
        BlockPos headPos = part.getPlot().getCenterBlock();
        level.setBlock(pos, state.setValue(GunSwivelBlock.PART, GunSwivelBlock.Part.BASE), Block.UPDATE_ALL);
        if (level.getBlockEntity(pos) instanceof GunSwivelBlockEntity base) {
            base.linkTo(part, headPos);
            if (limits != null) {
                base.setLimits(limits);   // the base is a new block entity: keep the angle limits set before
            }
            if (was != null) {
                base.copyBinding(was);   // and the controller it follows, and its front
            }
        }
        LetItWalkAutopilot.LOGGER.info("Gun swivel at {} turns a turret of {} blocks", pos, turret.size());
        return Result.DONE;
    }

    /** Everything connected to the swivel's top face, or null when that reaches back into the structure. */
    private static Set<BlockPos> gather(ServerLevel level, BoundingBox3ic box, BlockPos swivel, Direction up) {
        int limit = AutopilotConfig.SPEC.isLoaded() ? AutopilotConfig.MAX_TURRET_BLOCKS.get() : 2048;
        BlockPos start = swivel.relative(up);
        BlockPos below = swivel.relative(up.getOpposite());
        if (level.getBlockState(start).isAir()) {
            return null;
        }
        Set<BlockPos> glued = glued(level, swivel, start, limit);
        if (glued != null) {
            // Glue on the turret says exactly what turns, even when the turret touches the hull around it.
            for (BlockPos p : glued) {
                BlockState s = level.getBlockState(p);
                if (p.equals(below) || s.getBlock() instanceof WalkerCoreBlock || s.getBlock() instanceof LegJointBlock) {
                    return null;   // the same glue holds it to the body
                }
            }
            return glued;
        }
        Set<BlockPos> seen = new HashSet<>();
        seen.add(swivel);
        seen.add(start);
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        queue.add(start);
        Set<BlockPos> out = new LinkedHashSet<>();
        while (!queue.isEmpty()) {
            BlockPos at = queue.poll();
            BlockState s = level.getBlockState(at);
            if (s.isAir()) {
                continue;
            }
            if (at.equals(below) || s.getBlock() instanceof WalkerCoreBlock || s.getBlock() instanceof LegJointBlock
                    || out.size() >= limit) {
                return null;
            }
            out.add(at);
            for (Direction d : Direction.values()) {
                BlockPos next = at.relative(d);
                if (inside(box, next) && seen.add(next)) {
                    queue.add(next);
                }
            }
        }
        return out;
    }

    /**
     * Swivels standing on the turret go with it, and so does what they carry, even when the turret's glue leaves them
     * out: a turret on a turret must turn with the one below it, not stay on the body.
     */
    private static void addRiders(ServerLevel level, BoundingBox3ic box, BlockPos swivel, Set<BlockPos> turret) {
        int limit = AutopilotConfig.SPEC.isLoaded() ? AutopilotConfig.MAX_TURRET_BLOCKS.get() : 2048;
        ArrayDeque<BlockPos> check = new ArrayDeque<>(turret);
        while (!check.isEmpty() && turret.size() < limit) {
            BlockPos at = check.poll();
            for (Direction d : Direction.values()) {
                BlockPos n = at.relative(d);
                if (n.equals(swivel) || turret.contains(n)) {
                    continue;
                }
                BlockState s = level.getBlockState(n);
                if (!(s.getBlock() instanceof GunSwivelBlock) || s.getValue(GunSwivelBlock.PART) != GunSwivelBlock.Part.WHOLE) {
                    continue;
                }
                Direction up = s.getValue(GunSwivelBlock.FACING);
                if (!n.relative(up.getOpposite()).equals(at)) {
                    continue;   // touching the turret, but not standing on it
                }
                turret.add(n);
                check.add(n);
                Set<BlockPos> carried = gather(level, box, n, up);
                if (carried != null) {
                    for (BlockPos c : carried) {
                        if (!c.equals(swivel) && turret.add(c)) {
                            check.add(c);
                        }
                    }
                }
            }
        }
    }

    /**
     * The blocks held by the glue on the swivel's top block, with glue boxes that overlap counted as one, or null
     * when that block is not glued. The swivel itself is left out.
     */
    private static Set<BlockPos> glued(ServerLevel level, BlockPos swivel, BlockPos start, int limit) {
        List<AABB> boxes = new ArrayList<>();
        for (Entity e : level.getEntities((Entity) null, new AABB(start).inflate(64), GlueCarry::isGlue)) {
            boxes.add(e.getBoundingBox().deflate(1.0e-3));
        }
        List<AABB> group = new ArrayList<>();
        for (AABB b : boxes) {
            if (b.contains(start.getCenter())) {
                group.add(b);
            }
        }
        if (group.isEmpty()) {
            return null;
        }
        boxes.removeAll(group);
        for (int i = 0; i < group.size(); i++) {
            AABB g = group.get(i);
            for (java.util.Iterator<AABB> it = boxes.iterator(); it.hasNext(); ) {
                AABB b = it.next();
                if (b.intersects(g)) {
                    group.add(b);
                    it.remove();
                }
            }
        }
        Set<BlockPos> out = new LinkedHashSet<>();
        for (AABB box : group) {
            for (BlockPos p : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ),
                    BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
                if (box.contains(p.getCenter()) && !p.equals(swivel) && !level.getBlockState(p).isAir()) {
                    out.add(p.immutable());
                    if (out.size() > limit) {
                        return Set.of();
                    }
                }
            }
        }
        return out;
    }

    private static boolean inside(BoundingBox3ic box, BlockPos p) {
        return p.getX() >= box.minX() && p.getX() <= box.maxX() && p.getY() >= box.minY() && p.getY() <= box.maxY()
                && p.getZ() >= box.minZ() && p.getZ() <= box.maxZ();
    }

    private static BoundingBox3i bounds(Set<BlockPos> blocks) {
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
        int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        for (BlockPos p : blocks) {
            x0 = Math.min(x0, p.getX()); y0 = Math.min(y0, p.getY()); z0 = Math.min(z0, p.getZ());
            x1 = Math.max(x1, p.getX()); y1 = Math.max(y1, p.getY()); z1 = Math.max(z1, p.getZ());
        }
        return new BoundingBox3i(x0, y0, z0, x1, y1, z1);
    }
}
