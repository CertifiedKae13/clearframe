package com.kaeden.clearframe;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class ClearframeClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("Clearframe");
    public static ClearframeConfig config;
    private static final OcclusionCuller CULLER = new OcclusionCuller();
    public static final FrameStats FRAMES = new FrameStats();
    /** True when the EntityCulling mod is installed; it already does entity culling, so ours stays off. */
    private static boolean otherEntityCuller;
    public static int frameCulledEntities, frameCulledBlockEntities, lastCulledEntities, lastCulledBlockEntities;
    private static long lastFrame;

    public static OcclusionCuller culler() { return CULLER; }

    @Override
    public void onInitializeClient() {
        config = ClearframeConfig.load(FabricLoader.getInstance().getConfigDir());
        otherEntityCuller = FabricLoader.getInstance().isModLoaded("entityculling");
        if (otherEntityCuller) LOG.info("Clearframe: EntityCulling is installed, leaving occlusion culling to it");
        CULLER.start();
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> CULLER.stop());
        ClientTickEvents.END_CLIENT_TICK.register(Bench::tick);
        ClientCommandRegistrationCallback.EVENT.register((d, ctx) -> d.register(literal("clearframe")
            .executes(c -> { c.getSource().sendFeedback(Component.literal(status())); return 1; })
            .then(literal("on").executes(c -> { config.enabled = true; config.save(); c.getSource().sendFeedback(Component.literal("Clearframe on")); return 1; }))
            .then(literal("off").executes(c -> { config.enabled = false; config.save(); c.getSource().sendFeedback(Component.literal("Clearframe off")); return 1; }))
            .then(literal("bench").executes(c -> { Bench.start(); c.getSource().sendFeedback(Component.literal("Clearframe benchmark: 40 s, alternating off/on. Stand still.")); return 1; }))));
        if (System.getProperty("clearframe.devtest") != null) DevTest.install();
        LOG.info("Clearframe ready");
    }

    public static String status() {
        double[] f = FRAMES.summary();
        return String.format("Clearframe %s | hidden now: %d entities, %d block entities | tracked %d/%d | occlusion pass %d us | frame %.2f ms avg (%.0f fps), %.2f ms p99%s",
            config.enabled ? "ON" : "OFF", lastCulledEntities, lastCulledBlockEntities, CULLER.entities.size(), CULLER.blockEntities.size(),
            CULLER.lastPassMicros, f[0], f[0] > 0 ? 1000 / f[0] : 0, f[1], otherEntityCuller ? " | entity culling handled by EntityCulling mod" : "");
    }

    public static void onFrame(Camera camera) {
        long now = System.nanoTime();
        if (lastFrame != 0) FRAMES.add((now - lastFrame) / 1e6);
        lastFrame = now;
        lastCulledEntities = frameCulledEntities;
        lastCulledBlockEntities = frameCulledBlockEntities;
        frameCulledEntities = 0;
        frameCulledBlockEntities = 0;
        Minecraft mc = Minecraft.getInstance();
        Vec3 p = camera.position();
        Vec3 v = camera.entity() != null ? camera.entity().getDeltaMovement() : Vec3.ZERO;
        CULLER.setCamera(mc.level, p.x, p.y, p.z, v.x, v.y, v.z);
    }

    public static boolean shouldTestBlockEntities() {
        return config.enabled && config.cullBlockEntities;
    }

    /** Things whose look can reach past walls (name tags, glow outlines, leashes, riders) are never culled. */
    public static boolean shouldTestEntity(Entity e) {
        if (!config.enabled || !config.cullEntities || otherEntityCuller) return false;
        Minecraft mc = Minecraft.getInstance();
        if (e instanceof Player || e instanceof EnderDragon) return false;
        if (e == mc.getCameraEntity() || e.isPassenger() || e.isVehicle()) return false;
        if (e.isCurrentlyGlowing() || mc.shouldEntityAppearGlowing(e) || e.shouldShowName()) return false;
        if (e instanceof Leashable l && l.getLeashHolder() != null) return false;
        return e.getBoundingBox().getSize() < 16;
    }

    /** Rolling frame-time stats. */
    public static final class FrameStats {
        private final double[] ring = new double[1200];
        private int n, idx;

        synchronized void add(double ms) {
            ring[idx] = ms;
            idx = (idx + 1) % ring.length;
            n = Math.min(n + 1, ring.length);
        }

        public synchronized void reset() { n = 0; idx = 0; }

        /** {avg ms, p99 ms, frames} */
        public synchronized double[] summary() {
            if (n == 0) return new double[]{0, 0, 0};
            double[] a = java.util.Arrays.copyOf(ring, n);
            java.util.Arrays.sort(a);
            double s = 0;
            for (double x : a) s += x;
            return new double[]{s / n, a[Math.min(n - 1, (int) (n * 0.99))], n};
        }
    }
}
