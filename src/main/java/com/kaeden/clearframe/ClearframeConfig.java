package com.kaeden.clearframe;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.nio.file.Files;
import java.nio.file.Path;

/** config/clearframe.json */
public final class ClearframeConfig {
    public boolean enabled = true;
    public boolean cullEntities = true;
    public boolean cullBlockEntities = true;
    /** Things further than this (blocks) are never tested; vanilla distance limits already apply there. */
    public int maxDistance = 128;
    /** How often the background thread re-tests visibility. */
    public int updateIntervalMs = 25;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Path file;

    public static ClearframeConfig load(Path dir) {
        file = dir.resolve("clearframe.json");
        ClearframeConfig c = null;
        try {
            if (Files.exists(file)) c = GSON.fromJson(Files.readString(file), ClearframeConfig.class);
        } catch (Exception e) {
            ClearframeClient.LOG.warn("Bad clearframe.json, using defaults", e);
        }
        if (c == null) c = new ClearframeConfig();
        c.maxDistance = Math.clamp(c.maxDistance, 16, 512);
        c.updateIntervalMs = Math.clamp(c.updateIntervalMs, 5, 200);
        c.save();
        return c;
    }

    public void save() {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(this));
        } catch (Exception e) {
            ClearframeClient.LOG.warn("Could not save clearframe.json", e);
        }
    }
}
