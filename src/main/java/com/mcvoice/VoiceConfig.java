package com.mcvoice;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Client settings, stored in {@code config/mcvoice.json}. Everything the in-game
 * settings screen changes lives here.
 */
public final class VoiceConfig {

    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static volatile VoiceConfig instance;

    // ---------------- microphone
    /** master switch for transmitting */
    public volatile boolean enabled = true;
    /** mute the microphone without turning the mod off */
    public volatile boolean muted = false;
    /** only transmit while the push-to-talk key is held */
    public volatile boolean pushToTalk = false;
    /** capture device name, empty string = system default */
    public volatile String micDevice = "";
    /** "mic" = local capture device, "phone" = audio arriving from the phone bridge */
    public volatile String audioInput = "mic";
    /** local port used by the phone microphone page */
    public volatile int phonePort = 8765;
    public volatile double micGain = 1.0;
    /** frames below this level (dBFS) count as silence in voice-activation mode */
    public volatile double vadThresholdDb = -45.0;
    /** length of one network packet in ms (20 / 40 / 60 / 80) */
    public volatile int packetMs = 40;
    /** "pcm16" = raw 48 kHz 16 bit (768 kbit/s), "adpcm" = a quarter of that */
    public volatile String codec = "pcm16";

    // ---------------- playback
    public volatile float voiceVolume = 1.0f;
    /** beyond this distance a voice is completely silent */
    public volatile double maxDistance = 32.0;
    /** within this distance a voice is played at full volume */
    public volatile double referenceDistance = 2.0;
    /** falloff curve exponent: 1 = straight line, >1 = dies out faster when far away */
    public volatile double falloff = 1.5;
    /** muffles voices that are behind a wall */
    public volatile boolean occlusion = true;
    public volatile double occlusionFactor = 0.55;

    // ---------------- hud
    public volatile boolean showHud = true;
    /** only list speakers closer than this in the hud (0 = show everyone audible) */
    public volatile double hudRadius = 0.0;

    private VoiceConfig() {
    }

    public static VoiceConfig get() {
        VoiceConfig c = instance;
        if (c == null) {
            synchronized (VoiceConfig.class) {
                c = instance;
                if (c == null) {
                    c = load();
                    instance = c;
                }
            }
        }
        return c;
    }

    /** re-read the file (used when joining a world, so hand edits apply without restarting the game) */
    public static synchronized void reload() {
        instance = null;
        get();
    }

    public static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve("mcvoice.json");
    }

    public static VoiceConfig load() {
        Path p = path();
        VoiceConfig cfg = new VoiceConfig();
        if (Files.isRegularFile(p)) {
            try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                VoiceConfig read = GSON.fromJson(r, VoiceConfig.class);
                if (read != null) {
                    cfg = read;
                }
            } catch (Exception e) {
                McVoice.LOG.warn("[Voice] 读取配置失败，使用默认值: {}", e.toString());
            }
        }
        instance = cfg;
        cfg.save();
        return cfg;
    }

    public void save() {
        Path p = path();
        try {
            Files.createDirectories(p.getParent());
            try (Writer w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) {
                GSON.toJson(this, w);
            }
        } catch (IOException e) {
            McVoice.LOG.warn("[Voice] 写入配置失败: {}", e.toString());
        }
    }

    // ---------------- derived helpers

    public double clampedMaxDistance() {
        return Math.max(referenceDistance + 0.5, Math.min(256.0, maxDistance));
    }

    /** 0..1 attenuation for a listener-to-speaker distance in blocks. */
    public float gainForDistance(double distance) {
        double ref = Math.max(0.001, referenceDistance);
        double max = clampedMaxDistance();
        if (distance <= ref) return 1f;
        if (distance >= max) return 0f;
        double t = (distance - ref) / (max - ref);
        double g = Math.pow(1.0 - t, Math.max(0.1, falloff));
        return (float) Math.max(0.0, Math.min(1.0, g));
    }
}
