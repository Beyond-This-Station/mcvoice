package com.mcvoice.client;

import com.mcvoice.McVoice;
import com.mcvoice.VoiceConfig;
import com.mcvoice.audio.AudioCapture;
import com.mcvoice.audio.AudioPlayback;
import com.mcvoice.net.VoiceChannel;
import com.mcvoice.net.VoiceDownPacket;
import com.mcvoice.net.VoiceUpPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client side glue: runs the microphone / playback engines and works out, every tick,
 * how loud and how far left/right every remote speaker has to be played.
 */
@EventBusSubscriber(modid = McVoice.MODID, value = Dist.CLIENT)
public final class ClientVoice {

    private static final Map<Integer, Speaker> SPEAKERS = new ConcurrentHashMap<>();

    private static volatile AudioCapture capture;
    private static volatile AudioPlayback playback;
    private static volatile boolean running;

    private static boolean warnedServerMissing;
    private static int tickCounter;
    private static volatile Boolean adbCached;
    private static volatile boolean adbProbing;
    private static final java.util.concurrent.atomic.AtomicLong SENT =
            new java.util.concurrent.atomic.AtomicLong();
    private static volatile long lastSentNanos;
    private static volatile long lastSendLogNanos;
    private static volatile boolean serverVoice;
    private static volatile long serverVoiceCheckedAt;

    private ClientVoice() {
    }

    /** current state of one remote speaker */
    public static final class Speaker {
        public int id;
        public volatile float x;
        public volatile float y;
        public volatile float z;
        public volatile long lastPacketNanos;
        public volatile float gain;
        public volatile float pan;
        public volatile double distance;
        volatile long lastOcclusionCheck;
        volatile boolean occluded;
    }

    // ------------------------------------------------------------------ lifecycle

    public static void start() {
        if (running) {
            applyConfig();
            return;
        }
        running = true;
        warnedServerMissing = false;
        VoiceConfig.reload();
        VoiceConfig cfg = VoiceConfig.get();

        AudioPlayback pb = new AudioPlayback(ClientVoice::status);
        pb.setMasterGain(cfg.voiceVolume);
        pb.start();
        playback = pb;

        AudioCapture cap = new AudioCapture(ClientVoice::sendToServer, ClientVoice::status);
        capture = cap;
        if ("phone".equals(cfg.audioInput)) {
            com.mcvoice.phone.PhoneMicServer server =
                    com.mcvoice.phone.PhoneMicServer.start(cfg.phonePort, ClientVoice::status);
            if (server != null) {
                cap.setExternalSource(server.ring(), com.mcvoice.phone.PhoneMicServer.WIRE_RATE);
            }
        }
        applyConfig();
        cap.start();
        McVoice.LOG.info("[Voice] client engine started (input={})", cfg.audioInput);

        // tell the player (and the log) whether the server can actually relay voice
        Thread probe = new Thread(() -> {
            try {
                Thread.sleep(3000L);
            } catch (InterruptedException ignored) {
                return;
            }
            if (!running) return;
            boolean has = serverHasVoice();
            McVoice.LOG.info("[Voice] 服务端语音通道: {}", has ? "已连接" : "未连接（服务端没有安装 mcvoice）");
            if (!has) {
                status("服务端未安装语音模组：你的语音会发送失败（需要把同一个 jar 放进服务端 mods 目录）");
            }
        }, "McVoice-ServerProbe");
        probe.setDaemon(true);
        probe.start();
    }

    /** whether the connected server also runs this mod (cached for 2 s) */
    public static boolean serverHasVoice() {
        long now = System.currentTimeMillis();
        if (now - serverVoiceCheckedAt < 2000L) return serverVoice;
        Minecraft mc = Minecraft.getInstance();
        var listener = mc.getConnection();
        boolean has = listener != null && NetworkRegistry.hasChannel(listener, VoiceUpPacket.TYPE.id());
        serverVoice = has;
        serverVoiceCheckedAt = now;
        return has;
    }

    public static long sentPackets() {
        return SENT.get();
    }

    /** milliseconds since the last voice packet was sent, or Long.MAX_VALUE */
    public static long lastSentAgeMs() {
        long last = lastSentNanos;
        return last == 0 ? Long.MAX_VALUE : (System.nanoTime() - last) / 1_000_000L;
    }

    public static double inputLevelDb() {
        AudioCapture cap = capture;
        return cap == null ? -100.0 : cap.currentLevelDb();
    }

    /** playback dropouts (jitter buffer ran dry) since the engine started */
    public static long playbackUnderruns() {
        AudioPlayback pb = playback;
        return pb == null ? 0 : pb.underruns();
    }

    /** audio packets that reached the mixer */
    public static long receivedPackets() {
        AudioPlayback pb = playback;
        return pb == null ? 0 : pb.receivedPackets();
    }

    public static boolean isTransmittingNow() {
        AudioCapture cap = capture;
        return cap != null && cap.isTransmitting();
    }

    public static void stop() {
        running = false;
        AudioCapture cap = capture;
        capture = null;
        if (cap != null) cap.stop();
        AudioPlayback pb = playback;
        playback = null;
        if (pb != null) pb.stop();
        com.mcvoice.phone.PhoneMicServer.stop();
        SPEAKERS.clear();
    }

    /** push the current config into the audio engines */
    public static void applyConfig() {
        VoiceConfig cfg = VoiceConfig.get();
        AudioCapture cap = capture;
        if (cap != null) {
            cap.setDevice(cfg.micDevice);
            cap.setMicGain(cfg.micGain);
            cap.setVadThresholdDb(cfg.vadThresholdDb);
            cap.setPushToTalk(cfg.pushToTalk);
            cap.setMuted(cfg.muted);
            cap.setEnabled(cfg.enabled);
            cap.setPacketMs(cfg.packetMs);
            cap.setCodec(cfg.codec);
        }
        AudioPlayback pb = playback;
        if (pb != null) {
            pb.setMasterGain(cfg.voiceVolume);
        }
    }

    public static boolean isRunning() {
        return running;
    }

    /** rebuild the capture line (used after changing the microphone device / input source) */
    public static synchronized void restartCapture() {
        AudioCapture old = capture;
        if (old != null) old.stop();
        if (!running) return;
        VoiceConfig cfg = VoiceConfig.get();
        AudioCapture cap = new AudioCapture(ClientVoice::sendToServer, ClientVoice::status);
        if ("phone".equals(cfg.audioInput)) {
            com.mcvoice.phone.PhoneMicServer server = com.mcvoice.phone.PhoneMicServer.instance();
            if (server != null) {
                cap.setExternalSource(server.ring(), com.mcvoice.phone.PhoneMicServer.WIRE_RATE);
            }
        }
        capture = cap;
        applyConfig();
        cap.start();
    }

    // ------------------------------------------------------------------ phone microphone

    public static boolean isPhoneInput() {
        return "phone".equals(VoiceConfig.get().audioInput);
    }

    /** switch between the local capture device and the phone bridge */
    public static synchronized void setPhoneInput(boolean phone) {
        VoiceConfig cfg = VoiceConfig.get();
        cfg.audioInput = phone ? "phone" : "mic";
        cfg.save();
        if (phone) {
            com.mcvoice.phone.PhoneMicServer server =
                    com.mcvoice.phone.PhoneMicServer.start(cfg.phonePort, ClientVoice::status);
            if (server == null) {
                cfg.audioInput = "mic";
                cfg.save();
            }
        } else {
            com.mcvoice.phone.PhoneMicServer.stop();
        }
        restartCapture();
    }

    /** start the page server and forward the port over USB; safe to call from the render thread */
    public static void startPhoneMicBridge() {
        VoiceConfig cfg = VoiceConfig.get();
        int port = cfg.phonePort;
        Thread worker = new Thread(() -> {
            com.mcvoice.phone.PhoneMicServer server =
                    com.mcvoice.phone.PhoneMicServer.start(port, ClientVoice::status);
            if (server == null) return;
            if (!com.mcvoice.phone.AdbHelper.isAvailable()) {
                status("没有找到 adb。点「下载 adb」自动安装，或手动安装 platform-tools 后重启游戏。");
                return;
            }
            String error = com.mcvoice.phone.AdbHelper.setupReverse(port);
            if (error != null) {
                status(error);
                return;
            }
            status("USB 已转发。请在手机 Chrome 打开 " + server.url() + " ，点「开始说话」并允许麦克风。");
        }, "McVoice-Adb");
        worker.setDaemon(true);
        worker.start();
    }

    /** download adb in the background */
    public static void downloadAdb() {
        Thread worker = new Thread(() -> {
            if (com.mcvoice.phone.AdbHelper.download(ClientVoice::status)) {
                adbCached = Boolean.TRUE;
                startPhoneMicBridge();
            } else {
                adbCached = null;
            }
        }, "McVoice-AdbDownload");
        worker.setDaemon(true);
        worker.start();
    }

    public static boolean hasAdb() {
        Boolean cached = adbCached;
        if (cached != null) return cached;
        synchronized (ClientVoice.class) {
            if (adbCached == null && !adbProbing) {
                adbProbing = true;
                Thread probe = new Thread(() -> {
                    adbCached = com.mcvoice.phone.AdbHelper.isAvailable();
                    adbProbing = false;
                }, "McVoice-AdbProbe");
                probe.setDaemon(true);
                probe.start();
            }
        }
        return false;
    }

    public static void invalidateAdbCache() {
        adbCached = null;
    }

    public static String phoneMicUrl() {
        com.mcvoice.phone.PhoneMicServer server = com.mcvoice.phone.PhoneMicServer.instance();
        return server == null ? null : server.url();
    }

    public static boolean phoneMicStreaming() {
        com.mcvoice.phone.PhoneMicServer server = com.mcvoice.phone.PhoneMicServer.instance();
        return server != null && server.hasAudio();
    }

    public static AudioCapture capture() {
        return capture;
    }

    public static double localLevelDb() {
        AudioCapture cap = capture;
        return cap == null ? -100.0 : cap.currentLevelDb();
    }

    // ------------------------------------------------------------------ events

    @SubscribeEvent
    public static void onLogin(ClientPlayerNetworkEvent.LoggingIn event) {
        start();
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        stop();
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if (!running) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null && mc.getConnection() != null) {
                start();
            }
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        // key handling
        while (ClientKeys.MUTE.consumeClick()) {
            VoiceConfig cfg = VoiceConfig.get();
            cfg.muted = !cfg.muted;
            cfg.save();
            applyConfig();
            message(cfg.muted ? "语音: 已静音" : "语音: 已取消静音");
        }
        while (ClientKeys.SETTINGS.consumeClick()) {
            mc.setScreen(new VoiceSettingsScreen(mc.screen));
        }
        AudioCapture cap = capture;
        if (cap != null) {
            cap.setPttHeld(ClientKeys.PTT.isDown());
        }

        tickCounter++;
        if ((tickCounter & 1) == 0) {
            updateSpeakers(mc);
        }
        AudioPlayback pb = playback;
        if (pb != null) {
            // follow the game's master volume slider
            float master = mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MASTER);
            pb.setMasterGain(VoiceConfig.get().voiceVolume * master);
        }
    }

    // ------------------------------------------------------------------ per-speaker math

    private static void updateSpeakers(Minecraft mc) {
        VoiceConfig cfg = VoiceConfig.get();
        LocalPlayer player = mc.player;
        Level level = mc.level;
        if (player == null || level == null) return;

        Vec3 eye = player.getEyePosition(1.0f);
        Vec3 look = player.getViewVector(1.0f);
        Vec3 right = new Vec3(-look.z, 0.0, look.x);
        if (right.lengthSqr() < 1e-6) {
            right = new Vec3(1, 0, 0);
        }
        right = right.normalize();

        long now = System.nanoTime();
        long nowMs = System.currentTimeMillis();
        List<Integer> dead = null;

        for (Map.Entry<Integer, Speaker> entry : SPEAKERS.entrySet()) {
            Speaker sp = entry.getValue();
            if (now - sp.lastPacketNanos > 3_000_000_000L) {
                if (dead == null) dead = new ArrayList<>();
                dead.add(entry.getKey());
                continue;
            }
            double dx = sp.x - eye.x;
            double dy = sp.y - eye.y;
            double dz = sp.z - eye.z;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            sp.distance = dist;

            float gain = cfg.gainForDistance(dist);

            if (cfg.occlusion && dist > 3.0 && gain > 0.01f && nowMs - sp.lastOcclusionCheck > 250) {
                sp.lastOcclusionCheck = nowMs;
                BlockHitResult hit = level.clip(new ClipContext(eye,
                        new Vec3(sp.x, sp.y, sp.z), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
                sp.occluded = hit.getType() != HitResult.Type.MISS;
            }
            if (sp.occluded && cfg.occlusion) {
                gain *= (float) Math.max(0.05, Math.min(1.0, cfg.occlusionFactor));
            }
            sp.gain = gain;

            double flatLen = Math.sqrt(dx * dx + dz * dz);
            float pan = 0f;
            if (flatLen > 1e-3) {
                pan = (float) ((dx * right.x + dz * right.z) / flatLen);
                pan = Math.max(-1f, Math.min(1f, pan));
            }
            sp.pan = pan;

            AudioPlayback pb = playback;
            if (pb != null) {
                pb.setSpeaker(entry.getKey(), gain, pan);
            }
        }

        if (dead != null) {
            AudioPlayback pb = playback;
            for (Integer id : dead) {
                SPEAKERS.remove(id);
                if (pb != null) pb.removeSpeaker(id);
            }
        }
    }

    // ------------------------------------------------------------------ packets

    /** called on the netty thread for every relayed voice packet */
    public static void onVoiceDown(VoiceDownPacket packet) {
        Speaker sp = SPEAKERS.computeIfAbsent(packet.speakerId, id -> {
            Speaker created = new Speaker();
            created.id = id;
            return created;
        });
        sp.x = packet.x;
        sp.y = packet.y;
        sp.z = packet.z;
        sp.lastPacketNanos = System.nanoTime();
        AudioPlayback pb = playback;
        if (pb != null) {
            pb.enqueue(packet.speakerId, packet.x, packet.y, packet.z, packet.data, packet.reset(), packet.pcm16());
        }
    }

    /** called by the capture thread */
    private static void sendToServer(byte[] data, boolean reset, boolean pcm16) {
        if (!running) return;
        Minecraft mc = Minecraft.getInstance();
        var listener = mc.getConnection();
        if (listener == null) return;
        try {
            if (!NetworkRegistry.hasChannel(listener, VoiceUpPacket.TYPE.id())) {
                if (!warnedServerMissing) {
                    warnedServerMissing = true;
                    status("服务器端未检测到语音模组，你的语音发不出去（服务端也需要安装本模组）");
                }
                return;
            }
            PacketDistributor.sendToServer(new VoiceUpPacket(data, reset, pcm16));
            long now = System.nanoTime();
            SENT.incrementAndGet();
            lastSentNanos = now;
            if (now - lastSendLogNanos > 10_000_000_000L) {
                lastSendLogNanos = now;
                McVoice.LOG.info("[Voice] 正在发送语音: 累计 {} 包, 输入电平 {} dBFS, 输入源 {}",
                        SENT.get(), String.format("%.1f", inputLevelDb()), isPhoneInput() ? "手机" : "本机麦克风");
            }
        } catch (Exception e) {
            if (!warnedServerMissing) {
                warnedServerMissing = true;
                status("语音发送失败: " + e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    public static List<Speaker> audibleSpeakers() {
        List<Speaker> list = new ArrayList<>();
        for (Speaker sp : SPEAKERS.values()) {
            if (sp.gain <= 0.02f) continue;
            if (System.nanoTime() - sp.lastPacketNanos > 1_000_000_000L) continue;
            list.add(sp);
        }
        list.sort(Comparator.comparingDouble(s -> s.distance));
        return list;
    }

    public static String speakerName(int entityId) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) {
            var entity = mc.level.getEntity(entityId);
            if (entity != null) {
                return entity.getName().getString();
            }
        }
        return "玩家" + entityId;
    }

    public static void status(String text) {
        McVoice.LOG.info("[Voice] {}", text);
        Minecraft.getInstance().execute(() -> message(text));
    }

    private static void message(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.literal("§b[语音] §f" + text), false);
        }
    }

    public static void toggleMute() {
        VoiceConfig cfg = VoiceConfig.get();
        cfg.muted = !cfg.muted;
        cfg.save();
        applyConfig();
        message(cfg.muted ? "已静音" : "已取消静音");
    }
}
