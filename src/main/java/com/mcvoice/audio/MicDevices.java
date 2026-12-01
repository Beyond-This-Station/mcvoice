package com.mcvoice.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Enumerates capture devices that can deliver a mono 16 bit PCM stream. */
public final class MicDevices {

    public static final int[] CANDIDATE_RATES = {48000, 44100, 32000, 24000, 22050, 16000, 8000};

    private MicDevices() {
    }

    public static List<String> list() {
        List<String> names = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Mixer.Info info : AudioSystem.getMixerInfo()) {
            Mixer mixer = AudioSystem.getMixer(info);
            for (int rate : CANDIDATE_RATES) {
                AudioFormat format = new AudioFormat(rate, 16, 1, true, false);
                DataLine.Info lineInfo = new DataLine.Info(TargetDataLine.class, format);
                try {
                    if (mixer.isLineSupported(lineInfo) && seen.add(info.getName())) {
                        names.add(info.getName());
                    }
                } catch (Exception ignored) {
                    // some mixers throw on exotic queries
                }
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    /**
     * Opens a capture line for the given device name (empty = system default) using the first
     * supported sample rate. Returns the opened line; the chosen rate is stored in {@code rateOut}.
     */
    public static TargetDataLine open(String deviceName, int[] rateOut) throws Exception {
        Exception last = null;
        for (int rate : CANDIDATE_RATES) {
            AudioFormat format = new AudioFormat(rate, 16, 1, true, false);
            DataLine.Info lineInfo = new DataLine.Info(TargetDataLine.class, format);
            if (deviceName != null && !deviceName.isEmpty()) {
                for (Mixer.Info info : AudioSystem.getMixerInfo()) {
                    if (!info.getName().equals(deviceName)) continue;
                    Mixer mixer = AudioSystem.getMixer(info);
                    if (!mixer.isLineSupported(lineInfo)) continue;
                    try {
                        TargetDataLine line = (TargetDataLine) mixer.getLine(lineInfo);
                        line.open(format, bufferSize(format, rate));
                        rateOut[0] = rate;
                        return line;
                    } catch (Exception e) {
                        last = e;
                    }
                }
            }
            try {
                TargetDataLine line = AudioSystem.getTargetDataLine(format);
                line.open(format, bufferSize(format, rate));
                rateOut[0] = rate;
                return line;
            } catch (Exception e) {
                last = e;
            }
            // last resort: let the system pick a format entirely
            try {
                DataLine.Info any = new DataLine.Info(TargetDataLine.class, null);
                TargetDataLine line = (TargetDataLine) AudioSystem.getLine(any);
                line.open();
                rateOut[0] = (int) line.getFormat().getSampleRate();
                return line;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new IllegalStateException("no capture device");
    }

    public static String defaultDeviceName() {
        try {
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, null);
            if (AudioSystem.isLineSupported(info)) {
                return "";
            }
        } catch (Exception ignored) {
        }
        List<String> all = list();
        return all.isEmpty() ? "" : all.get(0);
    }

    private static int bufferSize(AudioFormat format, int rate) {
        int bytes = format.getFrameSize() * Math.max(1, rate / 5); // ~200 ms
        return Math.max(4096, bytes);
    }
}
