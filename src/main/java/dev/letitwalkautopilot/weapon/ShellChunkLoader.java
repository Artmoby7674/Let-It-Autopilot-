package dev.letitwalkautopilot.weapon;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.letitwalkautopilot.util.Ballistics;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Keeps long-range shells flying past loaded terrain (config: weapons.shellChunkLoading). Minecraft stops an entity
 * that enters a chunk nobody keeps loaded; so every tick each shell of the tag
 * {@code letitwalk_autopilot:long_range_shells} holds a short-lived ticket on the chunk it is in and the chunks along
 * its path for the next second, the way thrown ender pearls do in later versions. Tickets run out by themselves a
 * couple of seconds after the shell lands or gets too far ({@code shellMaxDistance}).
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID)
public final class ShellChunkLoader {
    public static final TagKey<EntityType<?>> LONG_RANGE_SHELLS = TagKey.create(Registries.ENTITY_TYPE,
            ResourceLocation.fromNamespaceAndPath(LetItWalkAutopilot.MODID, "long_range_shells"));

    /** Tickets last this long (ticks) unless renewed: long enough for chunks ahead to load from disk in time. */
    private static final TicketType<ChunkPos> TICKET = TicketType.create(LetItWalkAutopilot.MODID + "_shell",
            Comparator.comparingLong(ChunkPos::toLong), 40);
    /** Radius 2 makes the chunk in the middle tick entities (level 31). */
    private static final int RADIUS = 2;
    /** How far ahead (ticks of flight) chunks are loaded, and at most how many chunks a shell holds. */
    private static final int LOOK_AHEAD = 20;
    private static final int MAX_CHUNKS = 8;

    /** Shells in flight and where they were fired from. */
    private static final Map<Entity, Vec3> SHELLS = new WeakHashMap<>();

    private ShellChunkLoader() {
    }

    private static boolean enabled() {
        return !AutopilotConfig.SPEC.isLoaded() || AutopilotConfig.SHELL_CHUNK_LOADING.get();
    }

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        Entity e = event.getEntity();
        if (!event.getLevel().isClientSide() && e.getType().is(LONG_RANGE_SHELLS) && enabled()) {
            SHELLS.putIfAbsent(e, e.position());
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (SHELLS.isEmpty()) {
            return;
        }
        if (!enabled()) {
            SHELLS.clear();
            return;
        }
        double max = AutopilotConfig.SPEC.isLoaded() ? AutopilotConfig.SHELL_MAX_DISTANCE.get() : 2048;
        for (Map.Entry<Entity, Vec3> entry : new ArrayList<>(SHELLS.entrySet())) {
            Entity shell = entry.getKey();
            if (shell.isRemoved() || !(shell.level() instanceof ServerLevel level)) {
                SHELLS.remove(shell);
                continue;
            }
            Vec3 start = entry.getValue();
            double dx = shell.getX() - start.x;
            double dz = shell.getZ() - start.z;
            if (dx * dx + dz * dz > max * max) {
                SHELLS.remove(shell);   // far enough: it stops at the edge of loaded terrain as usual
                continue;
            }
            // The chunk it is in, then where it will be over the next second (flying like an arrow).
            Set<ChunkPos> chunks = new LinkedHashSet<>();
            chunks.add(shell.chunkPosition());
            Vec3 pos = shell.position();
            Vec3 vel = shell.getDeltaMovement();
            for (int t = 0; t < LOOK_AHEAD && chunks.size() < MAX_CHUNKS; t++) {
                pos = pos.add(vel);
                vel = vel.scale(Ballistics.DRAG).add(0, shell.isNoGravity() ? 0 : -Ballistics.GRAVITY, 0);
                chunks.add(new ChunkPos(net.minecraft.core.BlockPos.containing(pos)));
            }
            for (ChunkPos chunk : chunks) {
                level.getChunkSource().addRegionTicket(TICKET, chunk, RADIUS, chunk);
            }
        }
    }
}
