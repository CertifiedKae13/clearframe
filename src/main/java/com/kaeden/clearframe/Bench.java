package com.kaeden.clearframe;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * /clearframe bench: 8 phases of 5 s in the order off,on,on,off,off,on,on,off (ABBA twice), so slow drift
 * (heat, background apps, chunk work) hits both sides equally. The first second of each phase is dropped.
 * Reports average and 1% low; every phase is also logged so outliers are visible.
 */
public final class Bench {
    private static final boolean[] ABBA = {false, true, true, false, false, true, true, false};
    private static final boolean[] CONTROL = {false, false, false, false, false, false, false, false};
    private static boolean[] pattern = ABBA;
    private static int phase = -1, ticks;
    private static final double[][] results = new double[8][];
    private static boolean savedEnabled, control;
    public static volatile String lastResult;

    public static void start() { start(false); }

    /** control = every phase off; the "off" and "on" halves should then match, showing the bench's own noise. */
    public static void start(boolean controlRun) {
        control = controlRun;
        pattern = controlRun ? CONTROL : ABBA;
        savedEnabled = ClearframeClient.config.enabled;
        phase = 0;
        ticks = 0;
        throttled = false;
        begin();
    }

    public static boolean running() { return phase >= 0; }

    private static void begin() {
        ClearframeClient.config.enabled = pattern[phase];
        ClearframeClient.FRAMES.reset();
    }

    private static boolean throttled;

    static void tick(Minecraft mc) {
        if (phase < 0) return;
        // vanilla caps FPS at 30 after 60 s without input (Options > Inactivity FPS Limit = AFK); keep it from kicking in
        // mid-benchmark, and flag the run if some other throttle (minimized window, menu) was active
        var limiter = mc.getFramerateLimitTracker();
        limiter.onInputReceived();
        if (limiter.getThrottleReason() != com.mojang.blaze3d.platform.FramerateLimitTracker.FramerateThrottleReason.NONE) throttled = true;
        if (++ticks == 20) ClearframeClient.FRAMES.reset(); // drop the first second (re-cull warm-up)
        if (ticks < 100) return;
        results[phase] = ClearframeClient.FRAMES.summary();
        phase++;
        ticks = 0;
        if (phase < pattern.length) { begin(); return; }
        phase = -1;
        ClearframeClient.config.enabled = savedEnabled;
        // with ABBA, "on" = phases where it was on; with the control run, same slots, all off
        double offSum = 0, onSum = 0, offP = 0, onP = 0;
        int offN = 0, onN = 0;
        StringBuilder per = new StringBuilder();
        for (int i = 0; i < ABBA.length; i++) {
            double[] r = results[i];
            per.append(String.format(" %s%.2f", pattern[i] ? "+" : "-", r[0]));
            if (ABBA[i]) { onSum += r[0]; onP += r[1]; onN++; } else { offSum += r[0]; offP += r[1]; offN++; }
        }
        double offAvg = offSum / offN, onAvg = onSum / onN, offP99 = offP / offN, onP99 = onP / onN;
        lastResult = String.format("%s%s: %.1f fps avg (%.2f ms), 1%% low %.1f fps | %s: %.1f fps avg (%.2f ms), 1%% low %.1f fps | change %+.0f%% | phases ms:%s",
            control ? "CONTROL (all off) " : "", control ? "A" : "off", 1000 / offAvg, offAvg, 1000 / offP99,
            control ? "B" : "on", 1000 / onAvg, onAvg, 1000 / onP99, (offAvg / onAvg - 1) * 100, per)
            + (throttled ? " | INVALID: the game throttled its frame rate during the run (window minimized or a menu open)" : "");
        ClearframeClient.LOG.info("CF-BENCH " + lastResult);
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal("Clearframe bench " + lastResult));
    }
}
