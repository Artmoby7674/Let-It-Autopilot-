package dev.letitwalkautopilot.compat;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Optional Distant Horizons support, client side: a ray against its far terrain, for sights that look past the loaded
 * chunks. Safe without Distant Horizons: its classes are only touched (in {@link DhRaycast}) once it is known to be
 * there, and any failure turns the compat off for the session.
 * <p>
 * Distant Horizons' raycast waits until the far terrain it needs is loaded, which can take a long time (or forever,
 * while the render thread is the one waiting). So it never runs on the game's threads: each ray the sights want has a
 * named slot, one background thread answers the slots in turn, and callers get the last answer at once (a tick or two
 * old) without ever waiting.
 */
public final class DistantHorizonsCompat {
    private static Boolean present;
    private static volatile boolean broken;

    /** A ray asked for. */
    private record Ray(Vec3 from, Vec3 dir, double length) {
        boolean near(Ray o) {
            return from.distanceToSqr(o.from) < 4.0 && dir.dot(o.dir) > 0.9995 && Math.abs(length - o.length) < 8;
        }
    }

    /** A ray's answer: where it hit, or null for no hit. */
    private record Answer(Ray ray, @Nullable Vec3 hit, long time) {
    }

    private static final class Slot {
        volatile Ray wanted;
        volatile Answer answer;
        volatile boolean queued;
    }

    /** Answers older than this (ms) are asked again: far terrain loads in over time. */
    private static final long REFRESH_MS = 750;
    /** A raycast still running after this long (ms) is taken as stuck: far-terrain sights are turned off. */
    private static final long STUCK_MS = 15_000;
    private static final int MAX_SLOTS = 4096;
    private static final int MAX_QUEUED = 128;

    private static final Map<String, Slot> SLOTS = new ConcurrentHashMap<>();
    private static final LinkedBlockingQueue<String> QUEUE = new LinkedBlockingQueue<>();
    private static volatile long busySince;
    @Nullable
    private static Thread worker;

    private DistantHorizonsCompat() {
    }

    public static boolean present() {
        if (present == null) {
            present = ModList.get() != null && ModList.get().isLoaded("distanthorizons");
        }
        return present && !broken;
    }

    /**
     * Where a ray of {@code length} blocks from {@code from} along {@code dir} (normalised) meets Distant Horizons'
     * far terrain, as last worked out for the slot {@code key}: null while not known yet, for no hit, or without
     * Distant Horizons. Never waits: asks the background thread to (re)work it out when needed.
     */
    @Nullable
    public static Vec3 raycast(String key, Vec3 from, Vec3 dir, double length) {
        if (!present() || length < 1) {
            return null;
        }
        long busy = busySince;
        if (busy != 0 && System.currentTimeMillis() - busy > STUCK_MS) {
            broken = true;
            LetItWalkAutopilot.LOGGER.warn("Distant Horizons raycast has not answered for {} s; far-terrain sights "
                    + "are off for this session", STUCK_MS / 1000);
            return null;
        }
        if (SLOTS.size() > MAX_SLOTS) {
            SLOTS.clear();
        }
        Ray ray = new Ray(from, dir, length);
        Slot slot = SLOTS.computeIfAbsent(key, k -> new Slot());
        slot.wanted = ray;
        Answer answer = slot.answer;
        boolean fits = answer != null && answer.ray().near(ray);
        boolean stale = !fits || System.currentTimeMillis() - answer.time() > REFRESH_MS;
        if (stale && !slot.queued && QUEUE.size() < MAX_QUEUED) {
            slot.queued = true;
            QUEUE.offer(key);
            startWorker();
        }
        return fits ? answer.hit() : null;
    }

    private static synchronized void startWorker() {
        if (worker != null) {
            return;
        }
        worker = new Thread(DistantHorizonsCompat::work, "Let It Autopilot far-terrain sights");
        worker.setDaemon(true);
        worker.setPriority(Thread.MIN_PRIORITY);
        worker.start();
    }

    private static void work() {
        while (!broken) {
            String key;
            try {
                key = QUEUE.take();
            } catch (InterruptedException e) {
                return;
            }
            Slot slot = SLOTS.get(key);
            if (slot == null) {
                continue;
            }
            Ray ray = slot.wanted;
            try {
                busySince = System.currentTimeMillis();
                Vec3 hit = DhRaycast.raycast(ray.from(), ray.dir(), ray.length());
                slot.answer = new Answer(ray, hit, System.currentTimeMillis());
            } catch (Throwable t) {
                broken = true;
                LetItWalkAutopilot.LOGGER.warn("Distant Horizons raycast failed; far-terrain sights are off", t);
                return;
            } finally {
                busySince = 0;
                slot.queued = false;
            }
        }
    }
}
