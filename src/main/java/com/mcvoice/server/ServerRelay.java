package com.mcvoice.server;

import com.mcvoice.McVoice;
import com.mcvoice.net.VoiceChannel;
import com.mcvoice.net.VoiceDownPacket;
import com.mcvoice.net.VoiceUpPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Relays voice packets between players of the same dimension that are close enough.
 * Runs on both dedicated servers and the integrated (single player / LAN) server.
 */
@EventBusSubscriber(modid = McVoice.MODID)
public final class ServerRelay {

    private static final Map<UUID, Bucket> BUCKETS = new ConcurrentHashMap<>();

    private ServerRelay() {
    }

    public static void onVoiceUp(VoiceUpPacket msg, ServerPlayer sender) {
        if (sender == null) return;
        ServerConfig cfg = ServerConfig.get();
        if (!cfg.enabled) return;

        Bucket bucket = BUCKETS.computeIfAbsent(sender.getUUID(), id -> new Bucket());
        if (!bucket.allow(cfg.maxPacketsPerSecond)) {
            return;
        }

        ServerLevel level = sender.serverLevel();
        double range = Math.max(4.0, Math.min(256.0, cfg.maxRange));
        double rangeSq = range * range;
        VoiceDownPacket down = new VoiceDownPacket(sender.getId(),
                (float) sender.getX(), (float) sender.getEyeY(), (float) sender.getZ(),
                msg.flags, msg.data);

        for (ServerPlayer other : level.players()) {
            if (other == sender) continue;
            if (other.isSpectator() && sender.isSpectator()) continue;
            if (other.distanceToSqr(sender) > rangeSq) continue;
            // optional payload: never send to a client that did not negotiate the voice channel
            if (!NetworkRegistry.hasChannel(other.connection, VoiceDownPacket.TYPE.id())) continue;
            try {
                PacketDistributor.sendToPlayer(other, down);
            } catch (Exception e) {
                McVoice.LOG.debug("[Voice] relay to {} failed: {}", other.getGameProfile().getName(), e.toString());
            }
        }

        // self test: hear yourself through the whole chain (client capture -> relay -> playback)
        if (cfg.echoToSender && NetworkRegistry.hasChannel(sender.connection, VoiceDownPacket.TYPE.id())) {
            try {
                PacketDistributor.sendToPlayer(sender, down);
            } catch (Exception ignored) {
            }
        }
    }

    @SubscribeEvent
    public static void onServerStarting(net.neoforged.neoforge.event.server.ServerStartingEvent event) {
        // re-read the file for every world load, otherwise edits need a full game restart
        ServerConfig.reload();
        ServerConfig cfg = ServerConfig.get();
        McVoice.LOG.info("[Voice] 服务端语音配置: enabled={}, maxRange={}, echoToSender={}",
                cfg.enabled, cfg.maxRange, cfg.echoToSender);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        BUCKETS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        BUCKETS.clear();
    }

    /** naive token bucket, one per speaking player */
    private static final class Bucket {
        private long windowStart = System.nanoTime();
        private int count;

        synchronized boolean allow(int perSecond) {
            long now = System.nanoTime();
            if (now - windowStart > 1_000_000_000L) {
                windowStart = now;
                count = 0;
            }
            count++;
            return count <= perSecond;
        }
    }
}
