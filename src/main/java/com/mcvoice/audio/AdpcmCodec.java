package com.mcvoice.audio;

/**
 * Streaming IMA ADPCM (4 bit) codec used for the voice stream.
 * <p>
 * 16 kHz mono -> 160 bytes per 20 ms frame, i.e. 64 kbit/s. The codec keeps
 * state between frames, so encoder and decoder must be reset at the very same
 * point in the stream (the packets carry a reset flag for exactly that reason).
 */
public final class AdpcmCodec {

    private static final int[] STEP_TABLE = {
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31,
            34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
            157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658,
            724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024,
            3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
            15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    };

    private static final int[] INDEX_TABLE = {
            -1, -1, -1, -1, 2, 4, 6, 8,
            -1, -1, -1, -1, 2, 4, 6, 8
    };

    /** smallest encodable output size for {@code samples} samples */
    public static int encodedSize(int samples) {
        return (samples + 1) / 2;
    }

    private final boolean encode;
    private int predictor;
    private int stepIndex;
    private int packedNibble = -1; // encode: pending low nibble, decode: pending high nibble

    private AdpcmCodec(boolean encode) {
        this.encode = encode;
        reset();
    }

    public static AdpcmCodec encoder() {
        return new AdpcmCodec(true);
    }

    public static AdpcmCodec decoder() {
        return new AdpcmCodec(false);
    }

    public void reset() {
        this.predictor = 0;
        this.stepIndex = 0;
        this.packedNibble = -1;
    }

    /** Encodes {@code len} samples into {@code out} (starting at {@code outOff}); returns bytes written. */
    public int encode(short[] pcm, int off, int len, byte[] out, int outOff) {
        if (!encode) throw new IllegalStateException("not an encoder");
        int written = 0;
        for (int i = 0; i < len; i++) {
            int nibble = encodeNibble(pcm[off + i]);
            if (packedNibble < 0) {
                packedNibble = nibble;
            } else {
                out[outOff + written++] = (byte) (packedNibble | (nibble << 4));
                packedNibble = -1;
            }
        }
        if (packedNibble >= 0) {
            out[outOff + written++] = (byte) packedNibble;
            packedNibble = -1;
        }
        return written;
    }

    /** Decodes {@code len} bytes of packed nibbles into {@code out}; returns samples written. */
    public int decode(byte[] data, int off, int len, short[] out, int outOff) {
        if (encode) throw new IllegalStateException("not a decoder");
        int samples = 0;
        for (int i = 0; i < len; i++) {
            int b = data[off + i] & 0xFF;
            out[outOff + samples++] = (short) decodeNibble(b & 0x0F);
            out[outOff + samples++] = (short) decodeNibble((b >> 4) & 0x0F);
        }
        return samples;
    }

    private int encodeNibble(int sample) {
        int step = STEP_TABLE[stepIndex];
        int diff = sample - predictor;
        int nibble = 0;
        if (diff < 0) {
            nibble = 8;
            diff = -diff;
        }
        int vpdiff = step >> 3;
        if (diff >= step) {
            nibble |= 4;
            diff -= step;
            vpdiff += step;
        }
        step >>= 1;
        if (diff >= step) {
            nibble |= 2;
            diff -= step;
            vpdiff += step;
        }
        step >>= 1;
        if (diff >= step) {
            nibble |= 1;
            vpdiff += step;
        }
        if ((nibble & 8) != 0) {
            predictor -= vpdiff;
        } else {
            predictor += vpdiff;
        }
        if (predictor > 32767) predictor = 32767;
        else if (predictor < -32768) predictor = -32768;
        stepIndex += INDEX_TABLE[nibble];
        if (stepIndex < 0) stepIndex = 0;
        else if (stepIndex > 88) stepIndex = 88;
        return nibble;
    }

    private int decodeNibble(int nibble) {
        int step = STEP_TABLE[stepIndex];
        int diff = step >> 3;
        if ((nibble & 4) != 0) diff += step;
        if ((nibble & 2) != 0) diff += step >> 1;
        if ((nibble & 1) != 0) diff += step >> 2;
        if ((nibble & 8) != 0) predictor -= diff;
        else predictor += diff;
        if (predictor > 32767) predictor = 32767;
        else if (predictor < -32768) predictor = -32768;
        stepIndex += INDEX_TABLE[nibble];
        if (stepIndex < 0) stepIndex = 0;
        else if (stepIndex > 88) stepIndex = 88;
        return predictor;
    }
}
