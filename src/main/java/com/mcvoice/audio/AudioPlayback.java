package com.mcvoice.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Mixes every incoming voice stream into one stereo output line.
 * <p>
 * Each speaker is a {@link Track}: decoded 16 kHz audio is resampled to the output rate and
 * queued in a small ring buffer. The render loop pulls one 20 ms block per track, applies the
 * per-speaker gain / pan (which is where the distance attenuation happens) and writes the mix
 * to the sound card.
 */
public final class AudioPlayback {

    private static final int[] OUTPUT_RATES = {48000, 44100, 32000, 22050, 16000};
    private static final long SILENCE_REMOVE_NANOS = 3_000_000_000L;
    private static final long VOICE_TIMEOUT_NANOS = 700_000_000L;

    private final Map<Integer, Track> tracks = new ConcurrentHashMap<>();
    private final Consumer<String> status;

    private volatile boolean running;
    private volatile boolean outputReady;
    private Thread thread;
    private SourceDataLine line;
    private volatile int outRate = 48000;
    private volatile int blockFrames = 960;
    private volatile float masterGain = 1.0f;

    public AudioPlayback(Consumer<String> status) {
        this.status = status;
    }

    public void setMasterGain(float gain) {
        this.masterGain = Math.max(0f, Math.min(4f, gain));
    }

    public synchronized void start() {
        stop();
        running = true;
        Thread t = new Thread(this::runLoop, "McVoice-Playback");
        t.setDaemon(true);
        thread = t;
        t.start();
    }

    public void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (t != null) {
            t.interrupt();
            try {
                t.join(1500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        closeLine();
        tracks.clear();
    }

    private void closeLine() {
        outputReady = false;
        SourceDataLine l = line;
        line = null;
        if (l != null) {
            try {
                l.stop();
                l.close();
            } catch (Exception ignored) {
            }
        }
    }

    public boolean isRunning() {
        return running;
    }

    public int activeTracks() {
        return tracks.size();
    }

    /** total samples currently queued for playback (diagnostics / tests) */
    public int bufferedSamples() {
        int total = 0;
        for (Track track : tracks.values()) {
            total += track.ring.available();
        }
        return total;
    }

    // ------------------------------------------------------------------ input

    /** Called from the network thread with a decoded-ready ADPCM packet. */
    public void enqueue(int speakerId, float x, float y, float z, byte[] payload, boolean reset) {
        if (!outputReady || !running || payload.length == 0) return;
        Track track = tracks.computeIfAbsent(speakerId, id -> new Track(id, outRate));
        track.setPosition(x, y, z);
        track.lastPacketNanos = System.nanoTime();
        if (reset) {
            track.decoder.reset();
            track.ring.clear();
        }
        int samples = payload.length * 2;
        short[] pcm = new short[samples];
        int decoded = track.decoder.decode(payload, 0, payload.length, pcm, 0);
        float[] floats = new float[decoded];
        for (int i = 0; i < decoded; i++) {
            floats[i] = pcm[i] / 32768f;
        }
        float[] up = new float[(int) (decoded * (outRate / (double) AudioCapture.WIRE_RATE)) + 64];
        int produced = track.up.process(floats, decoded, up);
        track.ring.write(up, 0, produced);
        // never let a stream build up more than ~400 ms of latency
        track.ring.trimTo(outRate * 2 / 5);
    }

    public void setSpeaker(int speakerId, float gain, float pan) {
        Track track = tracks.get(speakerId);
        if (track != null) {
            track.targetGain = Math.max(0f, Math.min(2f, gain));
            track.targetPan = Math.max(-1f, Math.min(1f, pan));
        }
    }

    public void removeSpeaker(int speakerId) {
        tracks.remove(speakerId);
    }

    public void clear() {
        tracks.clear();
    }

    // ------------------------------------------------------------------ render loop

    private void openLine() throws Exception {
        Exception last = null;
        for (int rate : OUTPUT_RATES) {
            AudioFormat format = new AudioFormat(rate, 16, 2, true, false);
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
            try {
                SourceDataLine l = (SourceDataLine) AudioSystem.getLine(info);
                int block = rate / 50;                       // 20 ms
                int bufferBytes = block * 4 * 4;             // ~80 ms
                l.open(format, bufferBytes);
                l.start();
                line = l;
                outRate = rate;
                blockFrames = block;
                outputReady = true;
                return;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new IllegalStateException("no output device");
    }

    private void runLoop() {
        try {
            openLine();
            status.accept("语音播放已就绪: " + outRate + " Hz");
        } catch (Exception e) {
            running = false;
            status.accept("无法打开音频输出: " + e.getMessage());
            return;
        }

        final float[] mixL = new float[blockFrames];
        final float[] mixR = new float[blockFrames];
        final float[] tmp = new float[blockFrames];
        final byte[] out = new byte[blockFrames * 4];

        try {
            while (running) {
                if (blockFrames != mixL.length) break;
                Arrays.fill(mixL, 0f);
                Arrays.fill(mixR, 0f);
                long now = System.nanoTime();

                for (Track track : tracks.values()) {
                    float targetGain = track.targetGain;
                    if (now - track.lastPacketNanos > VOICE_TIMEOUT_NANOS) {
                        targetGain = 0f;
                        if (now - track.lastPacketNanos > SILENCE_REMOVE_NANOS) {
                            tracks.remove(track.id);
                            continue;
                        }
                    }
                    int got = track.ring.read(tmp, 0, blockFrames);
                    float startGain = track.currentGain;
                    float gStep = (targetGain - startGain) / blockFrames;
                    float pan = track.targetPan;
                    float rightAmount = (pan + 1f) * 0.5f;
                    float gainL = (float) Math.sqrt(1f - rightAmount) ;
                    float gainR = (float) Math.sqrt(rightAmount);
                    for (int i = 0; i < blockFrames; i++) {
                        float s = i < got ? tmp[i] : 0f;
                        float g = startGain + gStep * i;
                        if (g <= 0.00001f) continue;
                        mixL[i] += s * g * gainL;
                        mixR[i] += s * g * gainR;
                    }
                    track.currentGain = targetGain;
                }

                float master = masterGain;
                for (int i = 0; i < blockFrames; i++) {
                    float l = mixL[i] * master;
                    float r = mixR[i] * master;
                    l = l > 1f ? 1f : (l < -1f ? -1f : l);
                    r = r > 1f ? 1f : (r < -1f ? -1f : r);
                    int li = (int) (l * 32767f);
                    int ri = (int) (r * 32767f);
                    out[i * 4] = (byte) li;
                    out[i * 4 + 1] = (byte) (li >> 8);
                    out[i * 4 + 2] = (byte) ri;
                    out[i * 4 + 3] = (byte) (ri >> 8);
                }
                SourceDataLine l = line;
                if (l == null) break;
                l.write(out, 0, out.length);
            }
        } catch (Exception e) {
            if (running) status.accept("语音播放中断: " + e.getMessage());
        } finally {
            running = false;
            closeLine();
        }
    }

    /** One speaker. */
    private static final class Track {
        final int id;
        final AdpcmCodec decoder = AdpcmCodec.decoder();
        final StreamResampler up;
        final FloatRing ring = new FloatRing(16000);

        volatile float targetGain = 1f;
        volatile float targetPan;
        volatile float currentGain;
        volatile long lastPacketNanos = System.nanoTime();
        volatile float x, y, z;

        Track(int id, int outRate) {
            this.id = id;
            this.up = new StreamResampler(AudioCapture.WIRE_RATE, outRate);
        }

        void setPosition(float x, float y, float z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }
}
