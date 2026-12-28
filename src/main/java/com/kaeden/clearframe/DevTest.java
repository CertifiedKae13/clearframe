package com.kaeden.clearframe;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.server.IntegratedServer;

/**
 * -Dclearframe.devtest: builds a wall with ~650 chests and 150 cows behind it, then
 * 1) screenshots the same view with culling off and on (should be pixel-identical),
 * 2) does the same from above the wall where everything is visible (nothing may disappear),
 * 3) runs the benchmark, then quits.
 */
final class DevTest {
    private static int ticks, phase, wait, px, py, pz;

    static void install() {
        ClientTickEvents.END_CLIENT_TICK.register(DevTest::tick);
    }

    private static void log(String s) { ClearframeClient.LOG.info("CF-TEST " + s); }

    private static void cmd(Minecraft mc, String c) {
        IntegratedServer server = mc.getSingleplayerServer();
        if (server != null) server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), c));
    }

    private static void shot(Minecraft mc, String name) {
        Screenshot.grab(mc.gameDirectory, name, mc.gameRenderer.mainRenderTarget(), 1, m -> log("saved " + name));
    }

    private static boolean worldRequested;

    /** Quick Play cannot create worlds, so make a fixed-seed creative world with cheats the first time. */
    private static void ensureWorld(Minecraft mc) {
        if (worldRequested || mc.level != null || mc.gui.screen() == null || mc.gui.overlay() != null) return; // wait for loading + Quick Play to finish
        if (ticks++ < 40) return;
        worldRequested = true;
        try {
            var settings = new net.minecraft.world.level.LevelSettings("Cull Test", net.minecraft.world.level.GameType.CREATIVE,
                net.minecraft.world.level.LevelSettings.DifficultySettings.DEFAULT, true, net.minecraft.world.level.WorldDataConfiguration.DEFAULT);
            mc.createWorldOpenFlows().createFreshLevel("Cull Test", settings,
                new net.minecraft.world.level.levelgen.WorldOptions("clearframe".hashCode(), true, false),
                net.minecraft.world.level.levelgen.presets.WorldPresets::createNormalWorldDimensions, mc.gui.screen());
            log("creating test world");
        } catch (Exception e) {
            log("could not create world: " + e);
        }
    }

    /** Pose the camera must hold; re-applied every tick so stray mouse input cannot turn it. */
    private static double poseX, poseY, poseZ;
    private static float poseYaw, posePitch;
    private static boolean posed;

    private static void pose(Minecraft mc, double x, double y, double z, float yaw, float pitch) {
        poseX = x; poseY = y; poseZ = z; poseYaw = yaw; posePitch = pitch; posed = true;
        cmd(mc, String.format(java.util.Locale.ROOT, "tp @a %.2f %.2f %.2f %.1f %.1f", x, y, z, yaw, pitch));
    }

    private static void holdPose(Minecraft mc) {
        if (!posed) return;
        var p = mc.player;
        p.setYRot(poseYaw); p.yRotO = poseYaw; p.setYHeadRot(poseYaw);
        p.setXRot(posePitch); p.xRotO = posePitch;
        if (p.distanceToSqr(poseX, poseY, poseZ) > 0.25) cmd(mc, String.format(java.util.Locale.ROOT, "tp @a %.2f %.2f %.2f %.1f %.1f", poseX, poseY, poseZ, poseYaw, posePitch));
    }

    private static void tick(Minecraft mc) {
        if (mc.level == null && !mc.getLevelSource().levelExists("Cull Test")) { ensureWorld(mc); return; }
        if (mc.player == null || mc.level == null) return;
        ticks++;
        holdPose(mc);
        mc.getFramerateLimitTracker().onInputReceived(); // no AFK frame cap during the test
        if (wait > 0) { wait--; return; }
        switch (phase) {
            case 0 -> {
                if (ticks < 100) return;
                mc.options.pauseOnLostFocus = false;
                mc.options.enableVsync().set(false);   // measure real frame cost, not the 60 Hz cap
                mc.options.framerateLimit().set(260);  // 260 = unlimited
                px = (int) Math.floor(mc.player.getX()); pz = (int) Math.floor(mc.player.getZ());
                py = 200; // build in the sky so terrain does not get in the way
                cmd(mc, "gamemode spectator @a"); // no gravity, so every pose holds
                cmd(mc, "time set noon");
                cmd(mc, "weather clear");
                cmd(mc, "gamerule advance_time false");
                cmd(mc, "gamerule doDaylightCycle false");
                cmd(mc, "gamerule doMobSpawning false");
                cmd(mc, f("fill %d %d %d %d %d %d stone", px - 4, py - 1, pz - 24, px + 40, py - 1, pz + 24));
                cmd(mc, f("fill %d %d %d %d %d %d stone", px + 6, py, pz - 24, px + 7, py + 24, pz + 24));
                cmd(mc, f("fill %d %d %d %d %d %d chest", px + 10, py, pz - 15, px + 30, py, pz + 15));
                java.util.Random r = new java.util.Random(1);
                for (int i = 0; i < 150; i++) {
                    cmd(mc, f("summon cow %d %d %d {NoAI:1b,Silent:1b}", px + 10 + r.nextInt(21), py + 1, pz - 15 + r.nextInt(31)));
                }
                // wall view: eye ~1.6 above the floor, facing +X (yaw -90) straight at the wall
                pose(mc, px + 0.5, py, pz + 0.5, -90f, 0f);
                phase = 1;
                wait = 200;
            }
            case 1 -> {
                log(f("pos %.1f %.1f %.1f yaw %.0f pitch %.0f, %d entities in level", mc.player.getX(), mc.player.getY(), mc.player.getZ(),
                    mc.player.getYRot(), mc.player.getXRot(), mc.level.getEntityCount()));
                ClearframeClient.config.enabled = false;
                phase = 2;
                wait = 60;
            }
            case 2 -> { shot(mc, "cf_wall_off.png"); ClearframeClient.config.enabled = true; phase = 3; wait = 60; }
            case 3 -> {
                shot(mc, "cf_wall_on.png");
                log(f("wall view: culled %d entities, %d block entities (expect ~150 / ~651)", ClearframeClient.lastCulledEntities, ClearframeClient.lastCulledBlockEntities));
                // top view: straight above the middle of the chest field, looking down; nothing blocks anything
                pose(mc, px + 20.5, py + 30, pz + 0.5, -90f, 90f);
                phase = 4;
                wait = 80;
            }
            case 4 -> {
                log(f("top view: culled %d entities, %d block entities (expect 0 / 0)", ClearframeClient.lastCulledEntities, ClearframeClient.lastCulledBlockEntities));
                shot(mc, "cf_top_on.png");
                ClearframeClient.config.enabled = false;
                phase = 5;
                wait = 60;
            }
            case 5 -> {
                shot(mc, "cf_top_off.png");
                ClearframeClient.config.enabled = true;
                pose(mc, px + 0.5, py, pz + 0.5, -90f, 0f);
                phase = 6;
                wait = 80;
            }
            case 6 -> { log("bench in wall view"); Bench.start(); phase = 7; }
            case 7 -> {
                if (Bench.running()) return;
                log("bench wall " + Bench.lastResult);
                // second bench in the top view, where nothing can be culled: shows the mod's own overhead
                pose(mc, px + 20.5, py + 30, pz + 0.5, -90f, 90f);
                phase = 8;
                wait = 60;
            }
            case 8 -> { log("control bench in top view (all off)"); Bench.start(true); phase = 9; }
            case 9 -> {
                if (Bench.running()) return;
                log("bench control " + Bench.lastResult);
                log("bench in top view");
                Bench.start();
                phase = 10;
            }
            case 10 -> {
                if (Bench.running()) return;
                log("bench top " + Bench.lastResult);
                log(ClearframeClient.status());
                phase = 11;
                if (System.getProperty("clearframe.devtest.keep") == null) mc.stop();
            }
            default -> {}
        }
    }

    private static String f(String s, Object... a) { return String.format(s, a); }
}
