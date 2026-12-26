package asia.myaplikasi.equalizer;

import android.media.audiofx.Visualizer;

/** Tahap bunyi output telefon untuk bar rhythm: 32 jalur, 0 hingga 100. */
class Levels {
    static final Levels I = new Levels();
    private static final int BARS = 32;
    private Visualizer vis;
    private byte[] fft;

    synchronized void start() {
        if (vis != null) return;
        try {
            vis = new Visualizer(0);
            vis.setEnabled(false);
            vis.setCaptureSize(Math.min(1024, Visualizer.getCaptureSizeRange()[1]));
            vis.setScalingMode(Visualizer.SCALING_MODE_NORMALIZED);
            fft = new byte[vis.getCaptureSize()];
            vis.setEnabled(true);
        } catch (RuntimeException e) { stop(); }
    }

    synchronized void stop() {
        if (vis != null) try { vis.release(); } catch (RuntimeException ignored) { }
        vis = null;
    }

    synchronized String read() {
        if (vis == null) return "";
        try {
            if (vis.getFft(fft) != Visualizer.SUCCESS) return "";
            double hz = vis.getSamplingRate() / 1000.0 / fft.length;
            StringBuilder s = new StringBuilder();
            for (int b = 0; b < BARS; b++) {
                int lo = bin(b, hz), hi = Math.max(lo, bin(b + 1, hz) - 1);
                double m = 0;
                for (int k = lo; k <= hi; k++) m = Math.max(m, Math.hypot(fft[2 * k], fft[2 * k + 1]));
                double v = m < 2 ? 0 : 20 * Math.log10(m) / 42 * 100;
                if (b > 0) s.append(',');
                s.append((int) Math.min(100, v));
            }
            return s.toString();
        } catch (RuntimeException e) { return ""; }
    }

    /** Tenaga 10 jalur oktaf untuk Auto, atau null jika senyap. */
    synchronized double[] octaves() {
        if (vis == null) return null;
        try {
            if (vis.getFft(fft) != Visualizer.SUCCESS) return null;
            double hz = vis.getSamplingRate() / 1000.0 / fft.length, all = 0;
            double[] p = new double[10];
            for (int i = 0; i < 10; i++) {
                int lo = Math.max(1, (int) Math.round(Cfg.FREQ[i] / 1.414 / hz)), hi = Math.min(fft.length / 2 - 1, Math.max(lo, (int) Math.round(Cfg.FREQ[i] * 1.414 / hz) - 1));
                for (int k = lo; k <= hi; k++) p[i] += fft[2 * k] * fft[2 * k] + fft[2 * k + 1] * fft[2 * k + 1];
                all += p[i];
            }
            return all < 100 ? null : p;
        } catch (RuntimeException e) { return null; }
    }

    private int bin(int b, double hz) {
        int k = (int) Math.round(40 * Math.pow(400, b / (double) BARS) / hz);
        return Math.max(1, Math.min(fft.length / 2 - 1, k));
    }
}
