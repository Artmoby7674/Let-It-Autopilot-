package dev.letitwalkautopilot.mixin;

import dev.letitwalkautopilot.weapon.MissileWarnings;
import dev.letitwalkautopilot.weapon.PilotLock;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * WariumCE's radar and strike spear missiles steer by what the hardpoint they were fired from holds: a radar target
 * (TargetX/Y/Z and its motion MX/MY/MZ) or a laser beam (LaserStart, LaserEnd). For a missile fired from a walker,
 * this fills those in each tick with the walker's target lock (or its autopilot's target), so the missile flies to
 * it: the radar spear to the target itself, the strike spear along a beam from its hardpoint to the target.
 * Inert without WariumCE.
 */
@Mixin(targets = {
        "com.wariumce.procedures.RadarSpearFlightProcedure",
        "com.wariumce.procedures.StrikeSpearFlightProcedure"
}, remap = false)
public abstract class WariumSpearGuidanceMixin {
    private static final double BEAM = 600;

    @Inject(method = "execute", at = @At("HEAD"))
    private static void letitwalkAutopilot$guide(LevelAccessor world, double x, double y, double z, Entity missile,
                                                 CallbackInfo ci) {
        if (missile == null || !(world instanceof ServerLevel level)) {
            return;
        }
        letitwalkAutopilot$fill(level, missile);
        MissileWarnings.jamBegin(level, missile);   // last: it bends the target just filled in
    }

    @Inject(method = "execute", at = @At("TAIL"))
    private static void letitwalkAutopilot$unjam(LevelAccessor world, double x, double y, double z, Entity missile,
                                                 CallbackInfo ci) {
        MissileWarnings.jamEnd();
    }

    @Unique
    private static void letitwalkAutopilot$fill(ServerLevel level, Entity missile) {
        CompoundTag data = missile.getPersistentData();
        BlockPos hardpoint = BlockPos.containing(data.getDouble("LX"), data.getDouble("LY"), data.getDouble("LZ"));
        Vec3[] guide = PilotLock.guidance(level, hardpoint);
        BlockEntity be = guide == null ? null : level.getBlockEntity(hardpoint);
        if (be == null) {
            return;
        }
        Vec3 target = guide[0];
        Vec3 motion = guide[1];
        CompoundTag hp = be.getPersistentData();
        hp.putDouble("TargetX", target.x);
        hp.putDouble("TargetY", target.y);
        hp.putDouble("TargetZ", target.z);
        hp.putDouble("MX", motion.x);
        hp.putDouble("MY", motion.y);
        hp.putDouble("MZ", motion.z);
        SubLevel sub = Sable.HELPER.getContaining(level, hardpoint);
        Vec3 start = sub == null ? Vec3.atCenterOf(hardpoint) : sub.logicalPose().transformPosition(Vec3.atCenterOf(hardpoint));
        Vec3 dir = target.subtract(start);
        if (dir.lengthSqr() > 1.0e-6) {
            Vec3 end = start.add(dir.normalize().scale(BEAM));
            hp.putDouble("LaserStartX", start.x);
            hp.putDouble("LaserStartY", start.y);
            hp.putDouble("LaserStartZ", start.z);
            hp.putDouble("LaserEndX", end.x);
            hp.putDouble("LaserEndY", end.y);
            hp.putDouble("LaserEndZ", end.z);
        }
    }
}
