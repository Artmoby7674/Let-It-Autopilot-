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
        boolean near(Ray o, double slack) {
            return from.distanceToSqr(o.from) < slack * slack && dir.dot(o.dir) > (slack > 2 ? 0.995 : 0.9995)
                    && Math.abs(length - o.length) < 4 * slack;
        }
    }

    /** A ray's answer: where it hit, or null for no hit. */
    private record Answer(Ray ray, @Nullable Vec3 hit, long time) {
    }

    private static final class Slot {
        volatile long wantedAt;
        volatile Ray wanted;
        volatile Answer answer;
        volatile boolean queued;
    }

    /** Answers older than this (ms) are asked again: far terrain loads in over time. */
    private static final long REFRESH_MS = 750;
    /** A raycast still running after this long (ms) is taken as stuck: far-terrain sights are turned off. */
    private static final long STUCK_MS = 15_000;
    private static final int MAX_SLOTS = 4096;
    private static final int MAX_QUEUED = 256;

    private static final Map<String, Slot> SLOTS = new ConcurrentHashMap<>();
    /** Rays asked for with slack (long Artillery shots) go first: the readouts wait on them. */
    private static final LinkedBlockingQueue<String> FIRST = new LinkedBlockingQueue<>();
    private static final LinkedBlockingQueue<String> QUEUE = new LinkedBlockingQueue<>();
    /** Slots nobody asked about for this long (ms) are forgotten. */
    private static final long FORGET_MS = 3000;
    private static long sweptAt;
    /** Answers worked out so far, and how many found far terrain (for the Artillery status line). */
    public static volatile int answered;
    public static volatile int hits;
    /** Times a ray was asked for whose answer is not known yet (game thread only): tells "working on it" apart. */
    public static int unknown;
    private static volatile long busySince;
    @Nullable
    private static Thread worker;
    private static final Object WAKE = new Object();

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
        return raycast(key, from, dir, length, 2);
    }

    /**
     * As {@link #raycast(String, Vec3, Vec3, double)}, but the last answer still counts while the ray starts within
     * {@code slack} blocks of the one it answered (for long shots, whose far rays move a lot as the aim moves).
     */
    @Nullable
    public static Vec3 raycast(String key, Vec3 from, Vec3 dir, double length, double slack) {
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
        long now = System.currentTimeMillis();
        if (SLOTS.size() > MAX_SLOTS && now - sweptAt > 500) {
            // Too many: forget the ones nobody has asked about lately (never all of them: answers take a while).
            sweptAt = now;
            SLOTS.values().removeIf(sl -> now - sl.wantedAt > FORGET_MS && !sl.queued);
            if (SLOTS.size() > MAX_SLOTS * 2) {
                SLOTS.values().removeIf(sl -> now - sl.wantedAt > 250 && !sl.queued);
            }
        }
        Ray ray = new Ray(from, dir, length);
        Slot slot = SLOTS.computeIfAbsent(key, k -> new Slot());
        slot.wanted = ray;
        slot.wantedAt = now;
        Answer answer = slot.answer;
        boolean fits = answer != null && answer.ray().near(ray, slack);
        boolean stale = !fits || System.currentTimeMillis() - answer.time() > REFRESH_MS;
        LinkedBlockingQueue<String> queue = slack > 2 ? FIRST : QUEUE;
        if (stale && !slot.queued && queue.size() < MAX_QUEUED) {
            slot.queued = true;
            queue.offer(key);
            startWorker();
            synchronized (WAKE) {
                WAKE.notifyAll();
            }
        }
        if (!fits) {
            unknown++;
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
            String key = FIRST.poll();
            if (key == null) {
                key = QUEUE.poll();
            }
            if (key == null) {
                try {
                    synchronized (WAKE) {
                        WAKE.wait(50);
                    }
                } catch (InterruptedException e) {
                    return;
                }
                continue;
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
                answered++;
                if (hit != null) {
                    hits++;
                }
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
