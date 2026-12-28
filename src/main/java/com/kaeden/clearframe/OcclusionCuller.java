package com.kaeden.clearframe;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;

/**
 * Decides, on a background thread, which entities / block entities are completely hidden behind
 * full opaque blocks. A target counts as visible if ANY ray from the camera (or from where the camera
 * will be a few ticks from now) to its box corners or center gets through, so culling only removes
 * things you could not see anyway. New targets start visible; a target must test hidden twice in a row
 * before it is culled, and it is shown again on the first visible test.
 */
public final class OcclusionCuller {
    public static final class Target {
        volatile double minX, minY, minZ, maxX, maxY, maxZ;
        volatile long lastSeen;
        volatile boolean culled;
        /** False until tested, and again whenever the box moves; lets still scenes skip work. */
        volatile boolean tested;
        int hiddenStreak;

        void setBox(AABB b) {
            if (Math.abs(b.minX - minX) + Math.abs(b.minY - minY) + Math.abs(b.minZ - minZ)
                + Math.abs(b.maxX - maxX) + Math.abs(b.maxY - maxY) + Math.abs(b.maxZ - maxZ) > 0.02) {
                minX = b.minX; minY = b.minY; minZ = b.minZ;
                maxX = b.maxX; maxY = b.maxY; maxZ = b.maxZ;
                tested = false;
            }
        }
    }

    final Map<Integer, Target> entities = new ConcurrentHashMap<>();
    final Map<Long, Target> blockEntities = new ConcurrentHashMap<>();
    private volatile double camX, camY, camZ, aheadX, aheadY, aheadZ;
    /** Time stamp of the current frame; one clock read per frame instead of one per object. */
    private volatile long frameNanos = System.nanoTime();
    private volatile ClientLevel level;
    private volatile boolean running = true;
    public volatile long passes, rays, lastPassMicros, testsLastPass;
    private double lastCamX = Double.NaN, lastCamY, lastCamZ;
    private long lastFullPass;
    private Thread thread;

    public void start() {
        thread = new Thread(this::loop, "Clearframe-Occlusion");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        if (thread != null) thread.interrupt();
    }

    /** Render thread, once per frame. */
    public void setCamera(ClientLevel lvl, double x, double y, double z, double vx, double vy, double vz) {
        if (lvl != level) {
            entities.clear();
            blockEntities.clear();
        }
        level = lvl;
        frameNanos = System.nanoTime();
        camX = x; camY = y; camZ = z;
        aheadX = x + vx * 4; aheadY = y + vy * 4; aheadZ = z + vz * 4; // ~4 ticks ahead
    }

    /** Render thread: is this entity proven hidden? Registers it for testing if new. */
    public boolean isEntityCulled(int id, AABB box) {
        Target t = entities.get(id); // plain get first: no lock, no lambda on the common path
        if (t == null) t = entities.computeIfAbsent(id, k -> new Target());
        t.setBox(box);
        t.lastSeen = frameNanos;
        return t.culled;
    }

    /** Block entities never move, so the box is only built for new ones. */
    public boolean isBlockEntityCulled(long pos, net.minecraft.core.BlockPos blockPos) {
        Target t = blockEntities.get(pos);
        if (t == null) {
            t = blockEntities.computeIfAbsent(pos, k -> new Target());
            // generous box: covers things drawn past their block (banners, open shulker lids, bells, pots)
            t.setBox(new AABB(blockPos).inflate(1.0));
        }
        t.lastSeen = frameNanos;
        return t.culled;
    }

    private void loop() {
        while (running) {
            try {
                long start = System.nanoTime();
                ClientLevel lvl = level;
                ClearframeConfig cfg = ClearframeClient.config;
                if (lvl != null && cfg.enabled) {
                    // camera still and a full pass was recent: only test new or moved targets
                    double cx = camX, cy = camY, cz = camZ;
                    boolean still = Math.abs(cx - lastCamX) + Math.abs(cy - lastCamY) + Math.abs(cz - lastCamZ) < 0.01
                        && start - lastFullPass < 250_000_000L;
                    if (!still) {
                        lastCamX = cx; lastCamY = cy; lastCamZ = cz;
                        lastFullPass = start;
                    }
                    SectionCache cache = new SectionCache(lvl);
                    long tests = pass(entities, cache, cfg, start, still) + pass(blockEntities, cache, cfg, start, still);
                    testsLastPass = tests;
                    passes++;
                }
                long took = System.nanoTime() - start;
                lastPassMicros = took / 1000;
                // never use more than about half of one core, even in huge scenes
                long sleepMs = Math.max(Math.max(2, cfg.updateIntervalMs - took / 1_000_000), took / 1_000_000);
                Thread.sleep(sleepMs);
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                ClearframeClient.LOG.warn("Clearframe occlusion error", t);
                try { Thread.sleep(500); } catch (InterruptedException e) { return; }
            }
        }
    }

    private <K> long pass(Map<K, Target> map, SectionCache cache, ClearframeConfig cfg, long now, boolean still) {
        long tests = 0;
        double cx = camX, cy = camY, cz = camZ, ax = aheadX, ay = aheadY, az = aheadZ;
        double maxDist2 = (double) cfg.maxDistance * cfg.maxDistance;
        for (Iterator<Map.Entry<K, Target>> it = map.entrySet().iterator(); it.hasNext(); ) {
            Target t = it.next().getValue();
            if (now - t.lastSeen > 2_000_000_000L) { it.remove(); continue; } // not asked about for 2 s
            if (still && t.tested) continue;
            tests++;
            double mx = (t.minX + t.maxX) * 0.5, my = (t.minY + t.maxY) * 0.5, mz = (t.minZ + t.maxZ) * 0.5;
            double d2 = (mx - cx) * (mx - cx) + (my - cy) * (my - cy) + (mz - cz) * (mz - cz);
            boolean visible;
            if (d2 > maxDist2 || d2 < 9) {
                visible = true; // too far to bother, or right next to us
            } else {
                visible = visibleFrom(cache, t, cx, cy, cz) || visibleFrom(cache, t, ax, ay, az);
            }
            if (visible) {
                t.hiddenStreak = 0;
                t.culled = false;
            } else if (++t.hiddenStreak >= 2) {
                t.culled = true;
            }
            t.tested = t.hiddenStreak != 1; // a first "hidden" result is always confirmed by a second test
        }
        return tests;
    }

    private boolean visibleFrom(SectionCache cache, Target t, double ox, double oy, double oz) {
        if (ox >= t.minX && ox <= t.maxX && oy >= t.minY && oy <= t.maxY && oz >= t.minZ && oz <= t.maxZ) return true;
        double e = 0.05;
        double x0 = t.minX + e, y0 = t.minY + e, z0 = t.minZ + e, x1 = t.maxX - e, y1 = t.maxY - e, z1 = t.maxZ - e;
        double mx = (t.minX + t.maxX) * 0.5, my = (t.minY + t.maxY) * 0.5, mz = (t.minZ + t.maxZ) * 0.5;
        if (ray(cache, ox, oy, oz, mx, my, mz)) return true;
        for (int i = 0; i < 8; i++) {
            if (ray(cache, ox, oy, oz, (i & 1) == 0 ? x0 : x1, (i & 2) == 0 ? y0 : y1, (i & 4) == 0 ? z0 : z1)) return true;
        }
        return false;
    }

    /** 3D DDA through the block grid. True if no full opaque block lies strictly between origin and target. */
    private boolean ray(SectionCache cache, double ox, double oy, double oz, double tx, double ty, double tz) {
        rays++;
        int x = Mth.floor(ox), y = Mth.floor(oy), z = Mth.floor(oz);
        int ex = Mth.floor(tx), ey = Mth.floor(ty), ez = Mth.floor(tz);
        double dx = tx - ox, dy = ty - oy, dz = tz - oz;
        int sx = dx > 0 ? 1 : dx < 0 ? -1 : 0, sy = dy > 0 ? 1 : dy < 0 ? -1 : 0, sz = dz > 0 ? 1 : dz < 0 ? -1 : 0;
        double tdx = sx == 0 ? Double.MAX_VALUE : Math.abs(1.0 / dx);
        double tdy = sy == 0 ? Double.MAX_VALUE : Math.abs(1.0 / dy);
        double tdz = sz == 0 ? Double.MAX_VALUE : Math.abs(1.0 / dz);
        double tmx = sx == 0 ? Double.MAX_VALUE : (sx > 0 ? (x + 1 - ox) : (ox - x)) * tdx;
        double tmy = sy == 0 ? Double.MAX_VALUE : (sy > 0 ? (y + 1 - oy) : (oy - y)) * tdy;
        double tmz = sz == 0 ? Double.MAX_VALUE : (sz > 0 ? (z + 1 - oz) : (oz - z)) * tdz;
        int guard = 0;
        while (guard++ < 1024) {
            if (tmx < tmy && tmx < tmz) { x += sx; tmx += tdx; }
            else if (tmy < tmz) { y += sy; tmy += tdy; }
            else { z += sz; tmz += tdz; }
            if (x == ex && y == ey && z == ez) return true;          // reached the target's block
            if (tmx > 1 && tmy > 1 && tmz > 1) return true;           // passed the target point
            int o = cache.opacity(x, y, z);
            if (o == 1) return false;
            if (o == 2) return true; // unknown (unloaded / read failed): assume visible
        }
        return true;
    }

    /** Per-pass cache of chunk sections; reads are defensive because the client thread may be writing. */
    static final class SectionCache {
        private final ClientLevel level;
        private final java.util.HashMap<Long, LevelChunkSection> sections = new java.util.HashMap<>();
        private static final LevelChunkSection MISSING = null;

        SectionCache(ClientLevel level) {
            this.level = level;
        }

        /** 0 = see-through, 1 = full opaque block, 2 = unknown. */
        int opacity(int x, int y, int z) {
            if (y < level.getMinY() || y >= level.getMaxY()) return 0;
            int sx = x >> 4, sy = y >> 4, sz = z >> 4;
            long key = (((long) sx & 0x3FFFFF) << 42) | (((long) sy & 0xFFFFF) << 22) | ((long) sz & 0x3FFFFF);
            LevelChunkSection sec;
            if (sections.containsKey(key)) {
                sec = sections.get(key);
            } else {
                sec = MISSING;
                try {
                    LevelChunk chunk = level.getChunkSource().getChunk(sx, sz, ChunkStatus.FULL, false);
                    if (chunk != null) sec = chunk.getSection(chunk.getSectionIndex(y));
                } catch (Throwable ignored) {
                }
                sections.put(key, sec);
            }
            if (sec == null) return 2;
            try {
                if (sec.hasOnlyAir()) return 0;
                BlockState s = sec.getBlockState(x & 15, y & 15, z & 15);
                return s.isSolidRender() ? 1 : 0;
            } catch (Throwable e) {
                return 2;
            }
        }
    }

    public int culledEntities() {
        int n = 0;
        for (Target t : entities.values()) if (t.culled) n++;
        return n;
    }

    public int culledBlockEntities() {
        int n = 0;
        for (Target t : blockEntities.values()) if (t.culled) n++;
        return n;
    }
}
