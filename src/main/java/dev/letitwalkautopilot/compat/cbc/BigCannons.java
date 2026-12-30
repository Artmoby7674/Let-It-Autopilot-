package dev.letitwalkautopilot.compat.cbc;

import com.simibubi.create.content.contraptions.AssemblyException;
import dev.letitwalkautopilot.util.PlotScan;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import rbasamoyai.createbigcannons.cannon_control.cannon_mount.CannonMountBlockEntity;
import rbasamoyai.createbigcannons.cannon_control.contraption.MountedBigCannonContraption;
import rbasamoyai.createbigcannons.cannon_control.contraption.PitchOrientedContraptionEntity;
import rbasamoyai.createbigcannons.cannon_control.fixed_cannon_mount.FixedCannonMountBlockEntity;
import rbasamoyai.createbigcannons.cannons.big_cannons.BigCannonBlock;
import rbasamoyai.createbigcannons.cannons.big_cannons.IBigCannonBlockEntity;
import rbasamoyai.createbigcannons.cannons.big_cannons.breeches.quickfiring_breech.CannonMountPoint;
import rbasamoyai.createbigcannons.compat.sable.SableCompat;
import rbasamoyai.createbigcannons.config.CBCConfigs;
import rbasamoyai.createbigcannons.munitions.big_cannon.AbstractBigCannonProjectile;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Create Big Cannons cannons on a structure, standing as blocks (no mount needed) or held by a cannon mount: what is in
 * them, loading one, and firing it. Touches CBC's classes: only use it
 * when CBC is installed.
 */
public final class BigCannons {
    public enum Load { EMPTY, AIO, OTHER }

    /**
     * A cannon as it is now. {@code pos}: one of its blocks, or its mount when mounted. {@code tooLong}: longer
     * than Create Big Cannons lets a cannon be (an AIO Shell never gets stuck, so nothing else limits it). Breech, muzzle and direction are in its structure's space.
     */
    public record Cannon(BlockPos pos, boolean mounted, Load load, boolean tooLong, Vec3 breech, Vec3 dir, Vec3 muzzle) {
    }

    /**
     * Where a cannon is, to look at it again later. For one standing as blocks, also its shape as it was found: its
     * blocks from the breech to the muzzle and the way it points (null when it is too long to be put together).
     */
    public record Spot(BlockPos pos, boolean mounted, @Nullable List<BlockPos> blocks, @Nullable Direction way) {
    }

    private record Built(MountedBigCannonContraption cannon, @Nullable PitchOrientedContraptionEntity entity) {
    }

    /** While a standing cannon fires: its shell is moved out of the muzzle as it appears. */
    private static boolean firing;
    @Nullable
    private static AbstractBigCannonProjectile fired;

    private BigCannons() {
    }

    /** Every cannon on a structure. */
    public static List<Spot> find(ServerLevel level, SubLevel part) {
        List<Spot> out = new ArrayList<>();
        List<BlockPos> blocks = new ArrayList<>();
        PlotScan.forEach(part, (p, state) -> {
            if (state.getBlock() instanceof BigCannonBlock) {
                blocks.add(p.immutable());
            }
        });
        Set<BlockPos> seen = new HashSet<>();
        for (BlockPos p : blocks) {
            if (seen.contains(p)) {
                continue;
            }
            MountedBigCannonContraption cannon = new MountedBigCannonContraption();
            try {
                if (cannon.assemble(level, p) && !cannon.isDropMortar()) {
                    Direction way = cannon.initialOrientation();
                    List<BlockPos> line = new ArrayList<>();
                    for (BlockPos at = cannon.getStartPos();
                            cannon.presentBlockEntities.get(at) instanceof IBigCannonBlockEntity; at = at.relative(way)) {
                        line.add(at.offset(p));
                    }
                    if (!line.isEmpty()) {
                        out.add(new Spot(p, false, List.copyOf(line), way));
                    }
                }
                for (BlockPos local : cannon.getBlocks().keySet()) {
                    seen.add(local.offset(p));
                }
            } catch (AssemblyException e) {
                if (tooLarge(e)) {
                    out.add(new Spot(p, false, null, null));
                    // The rest of its line is the same cannon.
                    Direction along = ((BigCannonBlock) level.getBlockState(p).getBlock()).getFacing(level.getBlockState(p));
                    for (Direction d : new Direction[]{along, along.getOpposite()}) {
                        for (BlockPos q = p.relative(d); level.getBlockState(q).getBlock() instanceof BigCannonBlock; q = q.relative(d)) {
                            seen.add(q);
                        }
                    }
                }
            }
        }
        for (CannonMountBlockEntity mount : PlotScan.all(part, CannonMountBlockEntity.class)) {
            if (mounted(mount) != null) {
                out.add(new Spot(mount.getBlockPos().immutable(), true, null, null));
            }
        }
        for (FixedCannonMountBlockEntity mount : PlotScan.all(part, FixedCannonMountBlockEntity.class)) {
            if (mounted(mount) != null) {
                out.add(new Spot(mount.getBlockPos().immutable(), true, null, null));
            }
        }
        return out;
    }

    private static boolean tooLarge(AssemblyException e) {
        return e.component != null && e.component.getContents() instanceof TranslatableContents t
                && t.getKey().toLowerCase(java.util.Locale.ROOT).contains("toolarge");
    }

    @Nullable
    private static Built mounted(@Nullable BlockEntity mount) {
        PitchOrientedContraptionEntity entity = mount instanceof CannonMountBlockEntity m ? m.getContraption()
                : mount instanceof FixedCannonMountBlockEntity f ? f.getContraption() : null;
        return entity != null && entity.isAlive() && entity.getContraption() instanceof MountedBigCannonContraption cannon
                && !cannon.isDropMortar() ? new Built(cannon, entity) : null;
    }

    /** The cannon at a spot as it is now, or null if it is gone (or not whole). */
    @Nullable
    public static Cannon look(ServerLevel level, Spot spot) {
        if (!level.isLoaded(spot.pos())) {
            return null;
        }
        if (!spot.mounted()) {
            return standing(level, spot);
        }
        Built built = mounted(level.getBlockEntity(spot.pos()));
        if (built == null) {
            return null;
        }
        MountedBigCannonContraption cannon = built.cannon();
        Direction way = cannon.initialOrientation();
        BlockPos start = cannon.getStartPos();
        List<IBigCannonBlockEntity> line = new ArrayList<>();
        BlockPos at = start;
        while (cannon.presentBlockEntities.get(at) instanceof IBigCannonBlockEntity be) {
            line.add(be);
            at = at.relative(way);
        }
        if (line.isEmpty()) {
            return null;
        }
        Vec3 breech = built.entity().toGlobalVector(Vec3.atCenterOf(start), 1f);
        Vec3 muzzle = built.entity().toGlobalVector(Vec3.atCenterOf(at.relative(way.getOpposite())), 1f);
        Vec3 beyond = built.entity().toGlobalVector(Vec3.atCenterOf(at), 1f);
        return new Cannon(spot.pos(), true, loaded(line), false, breech, beyond.subtract(muzzle).normalize(), muzzle);
    }

    /**
     * A cannon standing as blocks: its shape as last found, with what its blocks hold now. Putting it together again
     * for every look would copy each of its blocks. Null when one is gone (it is then looked for again soon).
     */
    @Nullable
    private static Cannon standing(ServerLevel level, Spot spot) {
        if (spot.blocks() == null || spot.way() == null) {
            return new Cannon(spot.pos(), false, Load.OTHER, true, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO);
        }
        List<IBigCannonBlockEntity> line = new ArrayList<>(spot.blocks().size());
        for (BlockPos p : spot.blocks()) {
            if (!(level.getBlockEntity(p) instanceof IBigCannonBlockEntity be)) {
                return null;
            }
            line.add(be);
        }
        return new Cannon(spot.pos(), false, loaded(line), false, Vec3.atCenterOf(spot.blocks().get(0)),
                Vec3.atLowerCornerOf(spot.way().getNormal()), Vec3.atCenterOf(spot.blocks().get(spot.blocks().size() - 1)));
    }

    /** What is in a cannon, from its blocks in order from the breech. */
    private static Load loaded(List<IBigCannonBlockEntity> line) {
        boolean aio = false;
        for (int i = 0; i < line.size(); i++) {
            StructureBlockInfo in = line.get(i).cannonBehavior().block();
            if (in.state().isAir()) {
                continue;
            }
            if (i > 0 || !in.state().is(AioShell.BLOCK.get())) {
                return Load.OTHER;
            }
            aio = true;
        }
        return aio ? Load.AIO : Load.EMPTY;
    }

    @Nullable
    private static Built build(ServerLevel level, Spot spot) throws AssemblyException {
        if (spot.mounted()) {
            return mounted(level.getBlockEntity(spot.pos()));
        }
        MountedBigCannonContraption cannon = new MountedBigCannonContraption();
        return cannon.assemble(level, spot.pos()) ? new Built(cannon, null) : null;
    }

    /** Puts one AIO Shell at the breech end of an empty cannon. */
    public static boolean load(ServerLevel level, Spot spot, ItemStack shell) {
        Built built;
        try {
            built = build(level, spot);
        } catch (AssemblyException e) {
            return false;
        }
        if (built == null) {
            return false;
        }
        if (built.entity() != null) {
            CannonMountPoint.loadProjectile(shell, AioShell.BLOCK.get(), built.entity(), built.cannon());
            return true;
        }
        BlockPos start = built.cannon().getStartPos();
        if (!(level.getBlockEntity(start.offset(spot.pos())) instanceof IBigCannonBlockEntity be)
                || !be.cannonBehavior().tryLoadingBlock(AioShell.BLOCK.get().getHandloadingInfo(shell, start,
                        built.cannon().initialOrientation(), level.registryAccess()))) {
            return false;
        }
        be.cannonBehavior().blockEntity.notifyUpdate();
        return true;
    }

    /** Fires the AIO Shell in a cannon the way a cannon mount does. False if it did not go off (breech open). */
    public static boolean fire(ServerLevel level, Spot spot) {
        Built built;
        try {
            built = build(level, spot);
        } catch (AssemblyException e) {
            return false;
        }
        if (built == null) {
            return false;
        }
        MountedBigCannonContraption cannon = built.cannon();
        BlockPos start = cannon.getStartPos();
        if (built.entity() != null) {
            cannon.fireShot(level, built.entity());
            return emptyAt(cannon, start);
        }
        // Standing as blocks: a copy of it fires, held where a mount would hold it, and never enters the world.
        Direction way = cannon.initialOrientation();
        PitchOrientedContraptionEntity entity = PitchOrientedContraptionEntity.create(level, cannon, way, true);
        entity.pitch = 0;
        entity.prevPitch = 0;
        entity.yaw = way.toYRot();
        entity.prevYaw = entity.yaw;
        entity.setPos(Vec3.atBottomCenterOf(spot.pos()));
        firing = true;
        fired = null;
        AbstractBigCannonProjectile shell;
        try {
            cannon.fireShot(level, entity);
        } finally {
            firing = false;
            shell = fired;
            fired = null;
        }
        if (!emptyAt(cannon, start)) {
            return false;
        }
        if (level.getBlockEntity(start.offset(spot.pos())) instanceof IBigCannonBlockEntity be) {
            be.cannonBehavior().removeBlock();
            be.cannonBehavior().blockEntity.notifyUpdate();
        }
        if (shell != null) {
            double kick = shell.addedRecoil() * CBCConfigs.server().cannons.bigCannonRecoilScale.getF();
            SableCompat.recoilCannon(level, Vec3.atCenterOf(spot.pos()), Vec3.atLowerCornerOf(way.getNormal()).scale(-kick));
        }
        return true;
    }

    private static boolean emptyAt(MountedBigCannonContraption cannon, BlockPos start) {
        return cannon.presentBlockEntities.get(start) instanceof IBigCannonBlockEntity be
                && be.cannonBehavior().block().state().isAir();
    }

    /**
     * CBC starts a shell inside the last barrel block, which is out of the world when a mount fires it. Fired from
     * standing blocks, it starts two blocks further on instead, or it would hit its own muzzle.
     */
    public static void onShellAppears(Entity entity) {
        if (firing && entity instanceof AbstractBigCannonProjectile shell) {
            fired = shell;
            shell.setPos(shell.position().add(shell.getDeltaMovement().normalize().scale(2)));
        }
    }
}
