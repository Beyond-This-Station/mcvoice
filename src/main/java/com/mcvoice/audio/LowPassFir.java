package com.mcvoice.audio;

/** Simple windowed-sinc low-pass FIR, used as the anti-aliasing filter before downsampling. */
public final class LowPassFir {

    private final float[] taps;
    private final float[] history;
    private int writeIndex;

    public LowPassFir(int tapCount, double sampleRate, double cutoffHz) {
        if ((tapCount & 1) == 0) tapCount++;
        this.taps = new float[tapCount];
        this.history = new float[tapCount];
        double fc = Math.max(200.0, Math.min(cutoffHz, sampleRate * 0.49)) / sampleRate; // normalised (cycles/sample)
        double sum = 0;
        int mid = tapCount / 2;
        for (int i = 0; i < tapCount; i++) {
            int n = i - mid;
            double sinc = n == 0 ? 2 * fc : Math.sin(2 * Math.PI * fc * n) / (Math.PI * n);
            double window = 0.54 - 0.46 * Math.cos(2 * Math.PI * i / (tapCount - 1)); // Hamming
            double v = sinc * window;
            taps[i] = (float) v;
            sum += v;
        }
        if (sum != 0) {
            for (int i = 0; i < tapCount; i++) taps[i] /= (float) sum;
        }
    }

    public void reset() {
        java.util.Arrays.fill(history, 0f);
        writeIndex = 0;
    }

    public float process(float sample) {
        history[writeIndex] = sample;
        float acc = 0f;
        int idx = writeIndex;
        for (int i = 0; i < taps.length; i++) {
            acc += taps[i] * history[idx];
            if (--idx < 0) idx = taps.length - 1;
        }
        if (++writeIndex >= history.length) writeIndex = 0;
        return acc;
    }
}
