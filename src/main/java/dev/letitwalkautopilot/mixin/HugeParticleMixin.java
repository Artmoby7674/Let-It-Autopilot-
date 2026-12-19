package dev.letitwalkautopilot.mixin;

import dev.ryanhcode.sable.api.particle.ParticleSubLevelKickable;
import net.minecraft.client.particle.Particle;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Huge particles skip Sable's sub-level collision. For each particle touching a sub-level, Sable tests every block in
 * a cube as wide as the particle's largest side, every tick. WariumCE's smoke screen is 3x45 blocks (a 46-block cube,
 * about 97,000 block lookups per particle per tick, 60 particles per shell), so smoke drifting into a walker froze
 * the game. Particles over {@link #HUGE} blocks now pass through sub-levels like they would through air; everything
 * smaller is untouched. Particles that set their own rules (by implementing the interface themselves) keep them.
 */
@Mixin(Particle.class)
public abstract class HugeParticleMixin implements ParticleSubLevelKickable {
    @Unique
    private static final double HUGE = 2.0;

    @Shadow
    public abstract AABB getBoundingBox();

    @Unique
    private boolean letitwalkAutopilot$huge() {
        AABB box = getBoundingBox();
        return Math.max(box.getXsize(), Math.max(box.getYsize(), box.getZsize())) > HUGE;
    }

    @Override
    public boolean sable$shouldCareAboutIntersectingSubLevels() {
        return !letitwalkAutopilot$huge();
    }

    @Override
    public boolean sable$shouldCollideWithTrackingSubLevel() {
        return !letitwalkAutopilot$huge();
    }

    @Override
    public boolean sable$shouldKickFromTracking() {
        return true;
    }
}
