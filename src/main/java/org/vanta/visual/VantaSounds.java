package org.vanta.visual;

import javax.sound.sampled.*;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Профессиональный синтезатор НЕ-майнкрафтовских звуков удара (чистый PCM, 44.1 kHz, 16-bit).
 * Пресеты: Velvet, Crystal, Cyber, Punch, Glass.
 */
public final class VantaSounds {
    private static final int SAMPLE_RATE = 44100;
    private static final Map<String, byte[]> PCM_CACHE = new HashMap<>();
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "VantaVisual-Audio");
        t.setDaemon(true);
        return t;
    });

    private VantaSounds() {}

    public static void playHitSound(String style, float volume, boolean crit) {
        if (volume <= 0.01f) return;
        String s = style == null ? "velvet" : style.toLowerCase();
        String key = s + (crit ? "_c" : "_n");
        byte[] pcm = PCM_CACHE.computeIfAbsent(key, k -> synthesize(s, crit));
        float vol = Math.max(0f, Math.min(1f, volume));
        POOL.execute(() -> playPcm(pcm, vol));
    }

    private static byte[] synthesize(String style, boolean crit) {
        double pitch = crit ? 1.16 : 1.0;
        double duration = switch (style) {
            case "cyber" -> 0.095;
            case "glass" -> 0.21;
            case "crystal" -> 0.28;
            case "punch" -> 0.17;
            default -> 0.15; // velvet
        };
        int samples = (int) (SAMPLE_RATE * duration);
        byte[] out = new byte[samples * 2];
        double p1 = 0.0, p2 = 0.0, p3 = 0.0;

        for (int i = 0; i < samples; i++) {
            double t = i / (double) SAMPLE_RATE;
            double p = i / (double) samples;
            double env, val;

            switch (style) {
                case "cyber" -> {
                    env = Math.exp(-p * 9.0) * Math.min(1.0, t * 420.0);
                    double f1 = (1420.0 - 520.0 * p) * pitch;
                    double f2 = (2840.0 - 1100.0 * p) * pitch;
                    p1 += (2.0 * Math.PI * f1) / SAMPLE_RATE;
                    p2 += (2.0 * Math.PI * f2) / SAMPLE_RATE;
                    val = Math.sin(p1) * 0.62 + Math.sin(p2) * 0.28;
                }
                case "glass" -> {
                    env = Math.exp(-p * 5.8) * Math.min(1.0, t * 500.0);
                    p1 += (2.0 * Math.PI * 1760.0 * pitch) / SAMPLE_RATE;
                    p2 += (2.0 * Math.PI * 2637.0 * pitch) / SAMPLE_RATE;
                    p3 += (2.0 * Math.PI * 3520.0 * pitch) / SAMPLE_RATE;
                    val = Math.sin(p1) * 0.50 + Math.sin(p2) * 0.30 + Math.sin(p3) * 0.16;
                }
                case "crystal" -> {
                    env = Math.exp(-p * 4.5) * Math.min(1.0, t * 280.0);
                    p1 += (2.0 * Math.PI * 1046.5 * pitch) / SAMPLE_RATE;
                    p2 += (2.0 * Math.PI * 1567.98 * pitch) / SAMPLE_RATE;
                    p3 += (2.0 * Math.PI * 2093.0 * pitch) / SAMPLE_RATE;
                    val = Math.sin(p1) * 0.50 + Math.sin(p2) * 0.32 + Math.sin(p3) * 0.18;
                }
                case "punch" -> {
                    env = Math.exp(-p * 6.2) * Math.min(1.0, t * 480.0);
                    double f = (210.0 - 140.0 * Math.pow(p, 0.50)) * pitch;
                    double click = Math.exp(-t * 95.0) * 0.35;
                    p1 += (2.0 * Math.PI * f) / SAMPLE_RATE;
                    p2 += (2.0 * Math.PI * 980.0 * pitch) / SAMPLE_RATE;
                    val = Math.tanh(Math.sin(p1) * 1.75) * 0.80 + Math.sin(p2) * click;
                }
                default -> { // velvet
                    env = Math.exp(-p * 6.8) * Math.min(1.0, t * 320.0);
                    double f = (380.0 + 480.0 * Math.pow(p, 0.45)) * pitch;
                    p1 += (2.0 * Math.PI * f) / SAMPLE_RATE;
                    p2 += (2.0 * Math.PI * f * 1.5) / SAMPLE_RATE;
                    val = Math.sin(p1) * 0.72 + Math.sin(p2) * 0.22;
                }
            }

            short s = (short) Math.max(-32767, Math.min(32767, val * env * 22500.0));
            out[i * 2] = (byte) (s & 0xFF);
            out[i * 2 + 1] = (byte) ((s >>> 8) & 0xFF);
        }
        return out;
    }

    private static void playPcm(byte[] pcm, float volume) {
        try {
            AudioFormat fmt = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);
            try (SourceDataLine line = AudioSystem.getSourceDataLine(fmt)) {
                line.open(fmt);
                if (line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                    FloatControl gain = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
                    float db = volume <= 0.001f ? gain.getMinimum() : (float) (20.0 * Math.log10(volume));
                    gain.setValue(Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), db)));
                }
                line.start();
                line.write(pcm, 0, pcm.length);
                line.drain();
                line.stop();
            }
        } catch (Exception ignored) {}
    }
}
