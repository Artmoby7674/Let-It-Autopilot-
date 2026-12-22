package dev.letitwalkautopilot.weapon;

import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.walker.LegRuntime;
import dev.letitwalk.walker.WalkerTracker;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.util.GlueCarry;
import dev.letitwalkautopilot.util.PlotScan;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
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
 * folds legs back into the body. Every swivel remembers its turret part and where that part came from when it was
 * split off; on disassembly the swivels are found by reading the structure's own plots (and the turrets' plots, and
 * theirs), then folded deepest first, so a turret on a turret is back on its own turret before that one goes home.
 */
public final class TurretFold {
    private TurretFold() {
    }

    /** A linked swivel and how many turrets down from the walker it sits. */
    private record Linked(GunSwivelBlockEntity swivel, SubLevel on, SubLevel turret, int depth) {
    }

    /** Per dimension, when turrets were last folded for a disassembly. */
    private static final java.util.Map<net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level>, Long>
            LAST_FOLD = new java.util.HashMap<>();
    /** How long after a fold no swivel may split again (the disassembly finishes over the next few ticks). */
    private static final long QUIET_TICKS = 60;

    /** True right after a walker in this dimension had its turrets folded for disassembly. */
    static boolean recentlyFolded(ServerLevel level) {
        Long at = LAST_FOLD.get(level.dimension());
        long now = level.getGameTime();
        return at != null && now >= at && now - at < QUIET_TICKS;
    }

    public static void foldAll(ServerSubLevel structure) {
        try {
            ServerLevel level = structure.getLevel();
            LAST_FOLD.put(level.dimension(), level.getGameTime());
            ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
            if (container == null) {
                return;
            }
            List<Linked> linked = collect(level, container, bodies(level, container, structure));
            // Deepest first: a turret's own turrets are folded onto it before it is folded onto what it sits on.
            linked.sort((a, b) -> Integer.compare(b.depth(), a.depth()));
            int folded = 0;
            for (Linked l : linked) {
                if (fold(level, container, l)) {
                    folded++;
                } else {
                    l.swivel().unlink();   // could not fold it: at least stop holding a loose part
                }
            }
            LetItWalkAutopilot.LOGGER.info("Turret fold before disassembly: {} linked gun swivels, {} turrets folded",
                    linked.size(), folded);
        } catch (RuntimeException | LinkageError e) {
            LetItWalkAutopilot.LOGGER.warn("Could not fold turrets back before disassembly", e);
        }
    }

    /**
     * Folds one swivel's turret back by hand, turrets standing on it first, and leaves every swivel it folds whole
     * until it is right-clicked again (so a swivel on a structure does not split off again by itself).
     */
    static boolean foldOne(ServerLevel level, GunSwivelBlockEntity base) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null || base.turret() == null) {
            return false;
        }
        SubLevel turret = container.getSubLevel(base.turret());
        if (turret == null || turret.isRemoved()) {
            return false;
        }
        List<Linked> linked = collect(level, container, List.of(turret));
        linked.sort((a, b) -> Integer.compare(b.depth(), a.depth()));
        linked.add(new Linked(base, Sable.HELPER.getContaining(level, base.getBlockPos()), turret, -1));
        boolean all = true;
        for (Linked l : linked) {
            if (fold(level, container, l)) {
                l.swivel().setHeld(true);
            } else {
                l.swivel().unlink();
                all = false;
            }
        }
        return all;
    }

    /** The structure, plus its walker legs (Let it Walk folds those into it right after this). */
    private static List<SubLevel> bodies(ServerLevel level, ServerSubLevelContainer container, ServerSubLevel structure) {
        List<SubLevel> out = new ArrayList<>();
        out.add(structure);
        BlockPos core = WalkerTracker.coreOf(structure);
        if (core != null && level.getBlockEntity(core) instanceof WalkerCoreBlockEntity be) {
            for (LegRuntime leg : be.legs) {
                if (leg == null || leg.built == null) {
                    continue;
                }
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

    /** Every linked base swivel on the bodies and, through their turrets, on turrets: breadth first, with depth. */
    private static List<Linked> collect(ServerLevel level, ServerSubLevelContainer container, List<SubLevel> bodies) {
        List<Linked> out = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        List<SubLevel> layer = new ArrayList<>();
        for (SubLevel b : bodies) {
            if (seen.add(b.getUniqueId())) {
                layer.add(b);
            }
        }
        for (int depth = 0; !layer.isEmpty() && depth < 32; depth++) {
            List<SubLevel> next = new ArrayList<>();
            for (SubLevel on : layer) {
                for (GunSwivelBlockEntity s : PlotScan.all(on, GunSwivelBlockEntity.class)) {
                    if (s.turret() == null
                            || s.getBlockState().getValue(GunSwivelBlock.PART) != GunSwivelBlock.Part.BASE) {
                        continue;
                    }
                    SubLevel turret = container.getSubLevel(s.turret());
                    if (turret == null || turret.isRemoved() || !seen.add(turret.getUniqueId())) {
                        continue;
                    }
                    out.add(new Linked(s, on, turret, depth));
                    next.add(turret);
                }
            }
            layer = next;
        }
        return out;
    }

    /** Moves a turret back where it was built (in the plot its swivel is in) and makes the swivel whole again. */
    private static boolean fold(ServerLevel level, ServerSubLevelContainer container, Linked l) {
        GunSwivelBlockEntity base = l.swivel();
        SubLevel part = l.turret();
        BlockPos basePos = base.getBlockPos();
        Direction facing = base.getBlockState().getValue(GunSwivelBlock.FACING);
        List<BlockPos> all = PlotScan.blocks(part);   // reads the chunks: includes turrets folded onto it just now
        BlockPos head = base.head();
        if (head == null || !isHead(level, head) || !all.contains(head)) {
            head = GunSwivelBlockEntity.findHeadOn(part, facing);
        }
        if (head == null) {
            for (BlockPos p : all) {
                if (isHead(level, p)) {
                    head = p;
                    break;
                }
            }
        }
        BlockPos off = head != null ? basePos.subtract(head) : base.foldOffset();
        if (off == null) {
            LetItWalkAutopilot.LOGGER.warn("Could not fold the turret of the gun swivel at {}: no head block and no "
                    + "recorded position", basePos);
            return false;
        }
        base.release();
        Set<BlockPos> blocks = new LinkedHashSet<>();
        int blocked = 0;
        for (BlockPos p : all) {
            if (p.equals(head)) {
                continue;
            }
            if (level.getBlockState(p.offset(off)).isAir()) {
                blocks.add(p);
            } else {
                blocked++;
            }
        }
        if (!blocks.isEmpty()) {
            BlockPos anchor = blocks.iterator().next();
            SubLevelAssemblyHelper.AssemblyTransform transform =
                    new SubLevelAssemblyHelper.AssemblyTransform(anchor, anchor.offset(off), 0, Rotation.NONE, level);
            GlueCarry.moveBlocks(level, transform, blocks,
                    () -> SubLevelAssemblyHelper.moveBlocks(level, transform, blocks));
        }
        if (head != null) {
            level.setBlock(head, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
        level.setBlock(basePos, base.getBlockState().setValue(GunSwivelBlock.PART, GunSwivelBlock.Part.WHOLE),
                Block.UPDATE_ALL);
        if (level.getBlockEntity(basePos) instanceof GunSwivelBlockEntity whole) {
            whole.unlink();
        }
        if (blocked > 0) {
            LetItWalkAutopilot.LOGGER.warn("Turret of the gun swivel at {}: {} blocks had no room to fold back and "
                    + "stay on the turret part", basePos, blocked);
        } else if (PlotScan.blocks(part).isEmpty()) {
            container.removeSubLevel(part, SubLevelRemovalReason.REMOVED);   // emptied: no ghost part left behind
        }
        return true;
    }

    private static boolean isHead(ServerLevel level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        return s.getBlock() instanceof GunSwivelBlock && s.getValue(GunSwivelBlock.PART) == GunSwivelBlock.Part.HEAD;
    }
}
