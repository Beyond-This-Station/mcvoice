package com.mcvoice.audio;

/** Growable single-producer/single-consumer friendly circular float buffer. */
public final class FloatRing {

    private float[] data;
    private int head;
    private int count;

    public FloatRing(int initialCapacity) {
        this.data = new float[Math.max(64, initialCapacity)];
    }

    public synchronized int available() {
        return count;
    }

    public synchronized void clear() {
        head = 0;
        count = 0;
    }

    /** Drops the oldest samples so that at most {@code keep} remain. */
    public synchronized void trimTo(int keep) {
        if (count > keep) {
            int drop = count - keep;
            head = (head + drop) % data.length;
            count = keep;
        }
    }

    public synchronized void write(float[] src, int off, int len) {
        if (len <= 0) return;
        ensureCapacity(count + len);
        int tail = (head + count) % data.length;
        int first = Math.min(len, data.length - tail);
        System.arraycopy(src, off, data, tail, first);
        if (first < len) System.arraycopy(src, off + first, data, 0, len - first);
        count += len;
    }

    /** Reads up to {@code len} samples; returns how many were actually available. */
    public synchronized int read(float[] dst, int off, int len) {
        int n = Math.min(len, count);
        if (n <= 0) return 0;
        int first = Math.min(n, data.length - head);
        System.arraycopy(data, head, dst, off, first);
        if (first < n) System.arraycopy(data, 0, dst, off + first, n - first);
        head = (head + n) % data.length;
        count -= n;
        return n;
    }

    private void ensureCapacity(int needed) {
        if (needed <= data.length) return;
        int cap = data.length;
        while (cap < needed) cap <<= 1;
        float[] grown = new float[cap];
        int first = Math.min(count, data.length - head);
        System.arraycopy(data, head, grown, 0, first);
        if (first < count) System.arraycopy(data, 0, grown, first, count - first);
        data = grown;
        head = 0;
    }
}
