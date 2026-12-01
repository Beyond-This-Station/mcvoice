package com.mcvoice.audio;

/** Streaming linear-interpolation resampler with fractional phase carried across blocks. */
public final class StreamResampler {

    private final double step; // input samples per output sample
    private final float[] work;
    private float carry;
    private boolean primed;
    private double pos;

    public StreamResampler(int fromRate, int toRate) {
        this.step = (double) fromRate / (double) toRate;
        this.work = new float[4096 + 2];
    }

    public void reset() {
        this.pos = 0;
        this.carry = 0f;
        this.primed = false;
    }

    /**
     * Resamples {@code in[0..len)} and writes the result into {@code out} (which must hold
     * at least {@code len * toRate / fromRate + 2} samples). Returns the number of samples written.
     */
    public int process(float[] in, int len, float[] out) {
        if (len <= 0) return 0;
        if (len + 1 > work.length) throw new IllegalArgumentException("block too large");
        work[0] = primed ? carry : in[0];
        System.arraycopy(in, 0, work, 1, len);
        primed = true;
        carry = in[len - 1];
        int written = 0;
        double p = pos;
        while (p < len) {
            int i = (int) p;
            float f = (float) (p - i);
            float a = work[i];
            float b = work[i + 1];
            out[written++] = a + (b - a) * f;
            p += step;
        }
        pos = p - len;
        return written;
    }
}
