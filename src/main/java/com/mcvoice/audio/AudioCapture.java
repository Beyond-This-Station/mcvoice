package com.mcvoice.audio;

import javax.sound.sampled.TargetDataLine;
import java.util.function.Consumer;

/**
 * Microphone capture thread: reads the device, applies gain + voice activation, downsamples
 * everything to 16 kHz and encodes it into ADPCM packets of {@code packetMs} length.
 */
public final class AudioCapture {

    /** Wire format constants, shared with the playback / network side. */
    public static final int WIRE_RATE = 16000;
    public static final int FRAME_MS = 20;
    public static final int FRAME_SAMPLES = WIRE_RATE * FRAME_MS / 1000;   // 320
    public static final int FRAME_BYTES = AdpcmCodec.encodedSize(FRAME_SAMPLES); // 160

    public interface Sink {
        void onPacket(byte[] data, boolean reset);
    }

    private final Sink sink;
    private final Consumer<String> status;

    private volatile boolean running;
    private volatile Thread thread;
    private TargetDataLine line;

    private volatile String device = "";
    private volatile double micGain = 1.0;
    private volatile double vadThresholdDb = -45.0;
    private volatile boolean pushToTalk;
    private volatile boolean pttHeld;
    private volatile boolean muted;
    private volatile boolean enabled = true;
    private volatile int packetMs = 40;

    private volatile int sampleRate = WIRE_RATE;
    private volatile String lastError = "";
    private volatile double currentLevelDb = -100.0;
    private volatile FloatRing externalRing;
    private volatile int externalRate = WIRE_RATE;
    private volatile boolean transmittingNow;

    public AudioCapture(Sink sink, Consumer<String> status) {
        this.sink = sink;
        this.status = status;
    }

    // ------------------------------------------------------------------ config

    public void setDevice(String device) {
        this.device = device == null ? "" : device;
    }

    public void setMicGain(double gain) {
        this.micGain = Math.max(0.05, Math.min(8.0, gain));
    }

    public void setVadThresholdDb(double db) {
        this.vadThresholdDb = db;
    }

    public void setPushToTalk(boolean ptt) {
        this.pushToTalk = ptt;
    }

    public void setPttHeld(boolean held) {
        this.pttHeld = held;
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void setPacketMs(int ms) {
        this.packetMs = Math.max(FRAME_MS, Math.min(80, ms / FRAME_MS * FRAME_MS));
    }

    public int sampleRate() {
        return sampleRate;
    }

    /**
     * Switches the capture to an external PCM source (the phone bridge) instead of a local
     * device. Must be called while the capture is stopped; {@code rate} is the source's sample
     * rate, mono float samples in -1..1.
     */
    public void setExternalSource(FloatRing ring, int rate) {
        this.externalRing = ring;
        this.externalRate = rate;
    }

    public FloatRing externalSource() {
        return externalRing;
    }

    public boolean isRunning() {
        return running;
    }

    public String lastError() {
        return lastError;
    }

    /** current microphone level in dBFS (for the settings screen meter) */
    public double currentLevelDb() {
        return currentLevelDb;
    }

    /** true while voice packets are actually being sent */
    public boolean isTransmitting() {
        return transmittingNow;
    }

    // ------------------------------------------------------------------ thread

    public synchronized void start() {
        stop();
        running = true;
        lastError = "";
        Thread t = new Thread(this::runLoop, "McVoice-Capture");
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
    }

    private void closeLine() {
        TargetDataLine l = line;
        line = null;
        if (l != null) {
            try {
                l.stop();
                l.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void runLoop() {
        final FloatRing external = externalRing;
        final int rate;
        if (external != null) {
            rate = Math.max(8000, Math.min(96000, externalRate));
            sampleRate = rate;
            status.accept("已切换到手机麦克风 (USB)，等待手机发送音频…");
        } else {
            int[] rateOut = new int[]{WIRE_RATE};
            try {
                TargetDataLine l = MicDevices.open(device, rateOut);
                line = l;
                sampleRate = rateOut[0];
                l.start();
                status.accept("麦克风已打开: " + rateOut[0] + " Hz" + (device.isEmpty() ? " (默认设备)" : " (" + device + ")"));
            } catch (Exception e) {
                running = false;
                lastError = String.valueOf(e.getMessage());
                status.accept("无法打开麦克风: " + e.getMessage());
                return;
            }
            rate = sampleRate;
        }

        final int frameSamples = Math.max(1, rate * FRAME_MS / 1000);
        final int frameBytes = frameSamples * 2;

        final byte[] frame = new byte[frameBytes];
        final byte[] scratch = new byte[frameBytes];
        final float[] externalScratch = new float[frameSamples];
        final float[] input = new float[frameSamples];
        final float[] pending = new float[FRAME_SAMPLES * 8];
        final float[] resampleOut = new float[frameSamples + 64];
        final short[] pcm = new short[FRAME_SAMPLES];
        final byte[] encoded = new byte[FRAME_BYTES];

        LowPassFir lowPass = rate > WIRE_RATE ? new LowPassFir(47, rate, Math.min(7000.0, WIRE_RATE * 0.45)) : null;
        StreamResampler resampler = new StreamResampler(rate, WIRE_RATE);
        AdpcmCodec encoder = AdpcmCodec.encoder();
        PacketAssembler assembler = new PacketAssembler(packetMs);

        int pendingLen = 0;
        boolean inBurst = false;
        int hangover = 0;
        int fill = 0;

        try {
            while (running) {
                if (external != null) {
                    if (!pullExternal(external, frame, frameSamples, externalScratch)) continue;
                } else {
                    int read = line.read(scratch, 0, frameBytes - fill);
                    if (read < 0) break;
                    if (read == 0) continue;
                    System.arraycopy(scratch, 0, frame, fill, read);
                    fill += read;
                    if (fill < frameBytes) continue;
                    fill = 0;
                }

                // ---- unpack + apply gain, measure level
                double sumSq = 0;
                float gain = (float) micGain;
                for (int i = 0; i < frameSamples; i++) {
                    int lo = frame[i * 2] & 0xFF;
                    int hi = frame[i * 2 + 1];
                    short s = (short) (lo | (hi << 8));
                    float v = (s / 32768f) * gain;
                    if (v > 1.0f) v = 1.0f;
                    else if (v < -1.0f) v = -1.0f;
                    input[i] = v;
                    sumSq += (double) v * v;
                }
                double rms = Math.sqrt(sumSq / frameSamples);
                double db = 20.0 * Math.log10(rms + 1e-9);
                currentLevelDb = db;

                boolean wantMic = enabled && !muted && (!pushToTalk || pttHeld);
                boolean voiceActive = wantMic && db > vadThresholdDb;

                if (voiceActive) {
                    hangover = 15; // keep transmitting for 300 ms after the voice stops
                } else if (hangover > 0) {
                    hangover--;
                }
                boolean transmitting = voiceActive || (hangover > 0 && wantMic);
                transmittingNow = transmitting;

                if (transmitting) {
                    if (!inBurst) {
                        inBurst = true;
                        encoder.reset();
                        resampler.reset();
                        if (lowPass != null) lowPass.reset();
                        pendingLen = 0;
                        assembler.startBurst();
                    }
                    for (int i = 0; i < frameSamples; i++) {
                        float v = input[i];
                        if (lowPass != null) v = lowPass.process(v);
                        input[i] = v;
                    }
                    int produced = resampler.process(input, frameSamples, resampleOut);
                    if (produced > 0) {
                        if (pendingLen + produced > pending.length) pendingLen = 0;
                        System.arraycopy(resampleOut, 0, pending, pendingLen, produced);
                        pendingLen += produced;
                    }
                    while (pendingLen >= FRAME_SAMPLES) {
                        for (int i = 0; i < FRAME_SAMPLES; i++) {
                            int v = (int) (pending[i] * 32767f);
                            pcm[i] = (short) Math.max(-32768, Math.min(32767, v));
                        }
                        int written = encoder.encode(pcm, 0, FRAME_SAMPLES, encoded, 0);
                        assembler.addFrame(encoded, written);
                        System.arraycopy(pending, FRAME_SAMPLES, pending, 0, pendingLen - FRAME_SAMPLES);
                        pendingLen -= FRAME_SAMPLES;
                    }
                } else if (inBurst) {
                    inBurst = false;
                    assembler.flush();
                }
            }
        } catch (Exception e) {
            if (running) {
                lastError = String.valueOf(e.getMessage());
                status.accept("麦克风读取失败: " + e.getMessage());
            }
        } finally {
            running = false;
            closeLine();
        }
    }

    /** waits up to 200 ms for one frame of external PCM and packs it into {@code frame} */
    private boolean pullExternal(FloatRing ring, byte[] frame, int frameSamples, float[] scratch) {
        long deadline = System.nanoTime() + 200_000_000L;
        while (running) {
            if (ring.available() >= frameSamples) {
                if (ring.read(scratch, 0, frameSamples) < frameSamples) continue;
                for (int i = 0; i < frameSamples; i++) {
                    int v = (int) (scratch[i] * 32767f);
                    if (v > 32767) v = 32767;
                    else if (v < -32768) v = -32768;
                    frame[i * 2] = (byte) v;
                    frame[i * 2 + 1] = (byte) (v >> 8);
                }
                return true;
            }
            try {
                Thread.sleep(4);
            } catch (InterruptedException e) {
                return false;
            }
            if (System.nanoTime() > deadline) return false;
        }
        return false;
    }

    /** Groups 20 ms ADPCM frames into network packets. */
    private final class PacketAssembler {
        private final byte[] buffer;
        private int length;
        private boolean firstPacket = true;

        PacketAssembler(int packetMs) {
            int framesPerPacket = Math.max(1, packetMs / FRAME_MS);
            this.buffer = new byte[FRAME_BYTES * framesPerPacket];
        }

        void startBurst() {
            length = 0;
            firstPacket = true;
        }

        void addFrame(byte[] frame, int len) {
            if (length + len > buffer.length) emit();
            System.arraycopy(frame, 0, buffer, length, len);
            length += len;
            if (length >= buffer.length) emit();
        }

        void flush() {
            if (length > 0) emit();
        }

        private void emit() {
            byte[] out = new byte[length];
            System.arraycopy(buffer, 0, out, 0, length);
            length = 0;
            boolean reset = firstPacket;
            firstPacket = false;
            try {
                sink.onPacket(out, reset);
            } catch (Exception ignored) {
            }
        }
    }
}
