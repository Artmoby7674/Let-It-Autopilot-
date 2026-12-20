package dev.letitwalkautopilot.weapon;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.walker.LegRuntime;
import dev.letitwalk.walker.WalkerTracker;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.util.GlueCarry;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Puts turrets back onto their swivels as built when the structure they sit on is taken apart, the way Let it Walk
 * folds legs back into the body. Turrets on turrets are folded first, so everything ends up in the structure and comes
 * back as blocks with it instead of falling off as loose parts.
 */
public final class TurretFold {
    private TurretFold() {
    }

    public static void foldAll(ServerSubLevel structure) {
        try {
            ServerLevel level = structure.getLevel();
            ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
            if (container == null) {
                return;
            }
            Set<UUID> inside = new HashSet<>();
            for (SubLevel sub : bodies(level, container, structure)) {
                for (SubLevel p : WariumCompat.parts(level, sub)) {
                    inside.add(p.getUniqueId());
                }
            }
            int folded = 0;
            for (int guard = 0; guard < 256; guard++) {
                GunSwivelBlockEntity next = nextToFold(level, container, inside);
                if (next == null) {
                    break;
                }
                if (fold(level, container, next)) {
                    folded++;
                } else {
                    next.unlink();   // could not fold it: at least stop holding a loose part
                }
            }
            if (folded > 0) {
                LetItWalkAutopilot.LOGGER.info("Folded {} turrets back onto their swivels before disassembly", folded);
            }
        } catch (RuntimeException | LinkageError e) {
            LetItWalkAutopilot.LOGGER.warn("Could not fold turrets back before disassembly", e);
        }
    }

    /** The structure, plus its walker legs (Let it Walk folds those into it right after this). */
    private static List<SubLevel> bodies(ServerLevel level, ServerSubLevelContainer container, ServerSubLevel structure) {
        List<SubLevel> out = new ArrayList<>();
        out.add(structure);
        BlockPos core = WalkerTracker.coreOf(structure);
        if (core != null && level.getBlockEntity(core) instanceof WalkerCoreBlockEntity be) {
            for (LegRuntime leg : be.legs) {
                for (UUID id : leg.built.segments) {
                    SubLevel seg = container.getSubLevel(id);
                    if (seg != null && seg != structure) {
                        out.add(seg);
                    }
                }
            }
        }
        return out;
    }

    /** A linked swivel in the structure whose turret carries no linked swivel of its own (innermost first). */
    private static GunSwivelBlockEntity nextToFold(ServerLevel level, ServerSubLevelContainer container, Set<UUID> inside) {
        List<GunSwivelBlockEntity> linked = new ArrayList<>();
        for (GunSwivelBlockEntity s : GunSwivelBlockEntity.LOADED) {
            if (s.getLevel() != level || s.isRemoved() || s.turret() == null || !inside.contains(s.turret())
                    || s.getBlockState().getValue(GunSwivelBlock.PART) != GunSwivelBlock.Part.BASE) {
                continue;
            }
            SubLevel on = Sable.HELPER.getContaining(level, s.getBlockPos());
            if (on != null && inside.contains(on.getUniqueId())) {
                linked.add(s);
            }
        }
        for (GunSwivelBlockEntity s : linked) {
            boolean carries = false;
            for (GunSwivelBlockEntity o : linked) {
                SubLevel on = Sable.HELPER.getContaining(level, o.getBlockPos());
                if (o != s && on != null && on.getUniqueId().equals(s.turret())) {
                    carries = true;
                    break;
                }
            }
            if (!carries) {
                return s;
            }
        }
        return null;
    }

    private static boolean fold(ServerLevel level, ServerSubLevelContainer container, GunSwivelBlockEntity base) {
        SubLevel sub = container.getSubLevel(base.turret());
        if (!(sub instanceof ServerSubLevel part) || part.isRemoved()) {
            return false;
        }
        BlockPos basePos = base.getBlockPos();
        Direction facing = base.getBlockState().getValue(GunSwivelBlock.FACING);
        BlockPos head = base.head();
        BlockState headState = head == null ? null : level.getBlockState(head);
        if (head == null || !(headState.getBlock() instanceof GunSwivelBlock)
                || headState.getValue(GunSwivelBlock.PART) != GunSwivelBlock.Part.HEAD) {
            head = GunSwivelBlockEntity.findHeadOn(part, facing);
            if (head == null) {
                return false;
            }
        }
        // The head block sits where the swivel was built, so the turret goes back by base - head.
        BlockPos off = basePos.subtract(head);
        Set<BlockPos> blocks = new LinkedHashSet<>();
        BoundingBox3ic box = part.getPlot().getBoundingBox();
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int y = box.minY(); y <= box.maxY(); y++) {
                for (int z = box.minZ(); z <= box.maxZ(); z++) {
                    BlockPos p = new BlockPos(x, y, z);
                    if (!p.equals(head) && !level.getBlockState(p).isAir() && level.getBlockState(p.offset(off)).isAir()) {
                        blocks.add(p);
                    }
                }
            }
        }
        base.release();
        if (!blocks.isEmpty()) {
            BlockPos anchor = blocks.iterator().next();
            SubLevelAssemblyHelper.AssemblyTransform transform =
                    new SubLevelAssemblyHelper.AssemblyTransform(anchor, anchor.offset(off), 0, Rotation.NONE, level);
            GlueCarry.moveBlocks(level, transform, blocks, () -> SubLevelAssemblyHelper.moveBlocks(level, transform, blocks));
        }
        level.setBlock(head, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(basePos, base.getBlockState().setValue(GunSwivelBlock.PART, GunSwivelBlock.Part.WHOLE), Block.UPDATE_ALL);
        if (level.getBlockEntity(basePos) instanceof GunSwivelBlockEntity whole) {
            whole.unlink();
        }
        return true;
    }
}
