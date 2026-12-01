package com.mcvoice.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mcvoice.McVoice;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Server side limits: how far a voice packet is relayed and how much bandwidth one player may use. */
public final class ServerConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static volatile ServerConfig instance;

    /** hard upper bound of the server relay radius in blocks (clients can never hear further) */
    public volatile double maxRange = 48.0;
    /** turn the whole voice system off without removing the mod */
    public volatile boolean enabled = true;
    /** packets per second a single player may push into the relay */
    public volatile int maxPacketsPerSecond = 60;
    /** send your own voice back to you (single player self test, keep this off for normal play) */
    public volatile boolean echoToSender = false;

    public static ServerConfig get() {
        ServerConfig c = instance;
        if (c == null) {
            synchronized (ServerConfig.class) {
                c = instance;
                if (c == null) {
                    c = load();
                    instance = c;
                }
            }
        }
        return c;
    }

    /** drop the cached instance so the next {@link #get()} re-reads the file */
    public static synchronized void reload() {
        instance = null;
    }

    private static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve("mcvoice-server.json");
    }

    private static ServerConfig load() {
        ServerConfig cfg = new ServerConfig();
        Path p = path();
        if (Files.isRegularFile(p)) {
            try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                ServerConfig read = GSON.fromJson(r, ServerConfig.class);
                if (read != null) cfg = read;
            } catch (Exception e) {
                McVoice.LOG.warn("[Voice] 读取服务端配置失败: {}", e.toString());
            }
        }
        instance = cfg;
        try {
            Files.createDirectories(p.getParent());
            try (Writer w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) {
                GSON.toJson(cfg, w);
            }
        } catch (Exception e) {
            McVoice.LOG.warn("[Voice] 写入服务端配置失败: {}", e.toString());
        }
        return cfg;
    }
}
