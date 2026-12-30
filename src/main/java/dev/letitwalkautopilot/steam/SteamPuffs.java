package dev.letitwalkautopilot.steam;

import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.content.kinetics.steamEngine.SteamJetParticleData;
import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.walker.BuiltLeg;
import dev.letitwalk.walker.LegRuntime;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Steam at a boosted walker's joints: walking in gear 6, a leg's hinges and swivels puff as it lifts, with a steam
 * engine's sound. The walk builds up steam, and when the walker comes to a stop every joint lets it out in one long
 * hiss, like a Create train.
 */
public final class SteamPuffs {
    /** How far away players see the steam. */
    private static final double SEEN = 128;
    /** Slower than this (blocks a tick) the walker is standing. */
    private static final double STANDING = 0.04;
    /** Ticks of boosted walking for a full hiss. */
    private static final float FULL = 60;
    private static final float LEAST = 0.15f;

    private static final class Walk {
        @Nullable
        Vec3 last;
        /** Smoothed speed, so the sway of a step does not count as stopping. */
        double speed;
        float steam;
        int hiss;
        LegRuntime.State[] legs = new LegRuntime.State[0];
        long sounded;
    }

    private static final Map<WalkerCoreBlockEntity, Walk> WALKS = new WeakHashMap<>();

    private SteamPuffs() {
    }

    /** Every tick of a walker on its structure. */
    public static void tick(WalkerCoreBlockEntity core) {
        if (!(core.getLevel() instanceof ServerLevel level)) {
            return;
        }
        if (!core.isAssembled() || !AutopilotConfig.STEAM_EFFECTS.get()) {
            WALKS.remove(core);
            return;
        }
        boolean boosted = core.gear == SteamBoost.GEAR;
        Walk walk = WALKS.get(core);
        if (walk == null) {
            if (!boosted) {
                return;
            }
            WALKS.put(core, walk = new Walk());
        }
        SubLevel body = Sable.HELPER.getContaining(level, core.getBlockPos());
        if (body == null) {
            return;
        }
        Vec3 at = body.logicalPose().transformPosition(Vec3.atCenterOf(core.getBlockPos()));
        if (walk.last != null) {
            walk.speed += (Math.hypot(at.x - walk.last.x, at.z - walk.last.z) - walk.speed) * 0.2;
        }
        walk.last = at;
        boolean driven = Math.abs(core.throttle) > 0.05 || Math.abs(core.strafe) > 0.05;
        boolean walking = walk.speed > STANDING;

        if (boosted && driven && walking && !core.flying && !core.swimming) {
            walk.hiss = 0;
            walk.steam = Math.min(1, walk.steam + 1 / FULL);
            steps(level, core, walk);
        } else if (!walking && walk.steam > 0) {
            if (walk.steam >= LEAST) {
                walk.hiss = 8 + Math.round(16 * walk.steam);
                level.playSound(null, at.x, at.y, at.z, SoundEvents.LAVA_EXTINGUISH, SoundSource.NEUTRAL,
                        0.4f + 1.1f * walk.steam, 0.78f);
                sound(level, at, 0.5f + walk.steam, 0.8f);
            }
            walk.steam = 0;
        }
        if (walk.hiss > 0) {
            walk.hiss--;
            for (LegRuntime leg : core.legs) {
                joints(level, leg, true);
            }
        }
        remember(core, walk);
        if (!boosted && walk.steam <= 0 && walk.hiss <= 0) {
            WALKS.remove(core);
        }
    }

    /** A puff from every joint of each leg that lifted this tick. */
    private static void steps(ServerLevel level, WalkerCoreBlockEntity core, Walk walk) {
        if (walk.legs.length != core.legs.size()) {
            return;
        }
        for (int i = 0; i < walk.legs.length; i++) {
            LegRuntime leg = core.legs.get(i);
            if (leg == null || leg.state != LegRuntime.State.SWING || walk.legs[i] == LegRuntime.State.SWING) {
                continue;
            }
            Vec3 hip = joints(level, leg, false);
            long now = level.getGameTime();
            if (hip != null && now - walk.sounded >= 3) {   // many legs lift at once: one sound for them
                walk.sounded = now;
                sound(level, hip, 0.45f, 1.05f + level.random.nextFloat() * 0.2f);
            }
        }
    }

    private static void remember(WalkerCoreBlockEntity core, Walk walk) {
        if (walk.legs.length != core.legs.size()) {
            walk.legs = new LegRuntime.State[core.legs.size()];
        }
        for (int i = 0; i < walk.legs.length; i++) {
            walk.legs[i] = core.legs.get(i) == null ? null : core.legs.get(i).state;
        }
    }

    /** Steam out of both ends of each of a leg's joints. Returns where the first joint is, or null. */
    @Nullable
    private static Vec3 joints(ServerLevel level, @Nullable LegRuntime leg, boolean hiss) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (leg == null || leg.built == null || container == null) {
            return null;
        }
        Vec3 first = null;
        RandomSource random = level.random;
        for (BuiltLeg.Joint joint : leg.built.joints) {
            SubLevel parent = container.getSubLevel(joint.parent);
            if (parent == null || parent.isRemoved()) {
                continue;
            }
            Pose3dc pose = parent.logicalPose();
            Vec3 at = pose.transformPosition(joint.parentPlot);
            Vec3 axis = pose.transformNormal(joint.axis).normalize();
            if (first == null) {
                first = at;
            }
            if (joint.swivel) {
                // A swivel turns about its leg's own line: its steam comes out around it instead.
                double angle = random.nextDouble() * Math.PI * 2;
                Vec3 side = axis.cross(Math.abs(axis.y) > 0.9 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0)).normalize();
                axis = side.scale(Math.cos(angle)).add(axis.cross(side).scale(Math.sin(angle)));
            }
            for (int end = -1; end <= 1; end += 2) {
                if (hiss && random.nextInt(3) == 0) {
                    continue;
                }
                Vec3 way = axis.scale(end).add(random.nextGaussian() * 0.25, random.nextGaussian() * 0.25,
                        random.nextGaussian() * 0.25).normalize();
                Vec3 from = at.add(axis.scale(0.55 * end));
                send(level, new SteamJetParticleData(1f), from, way);
                if (hiss) {
                    send(level, ParticleTypes.CLOUD, from.add(way.scale(0.4)), way.scale(0.18));
                }
            }
        }
        return first;
    }

    private static void sound(ServerLevel level, Vec3 at, float volume, float pitch) {
        AllSoundEvents.STEAM.playOnServer(level, net.minecraft.core.BlockPos.containing(at), volume, pitch);
    }

    private static void send(ServerLevel level, ParticleOptions particle, Vec3 at, Vec3 way) {
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(at) < SEEN * SEEN) {
                level.sendParticles(player, particle, true, at.x, at.y, at.z, 0, way.x, way.y, way.z, 1);
            }
        }
    }
}
