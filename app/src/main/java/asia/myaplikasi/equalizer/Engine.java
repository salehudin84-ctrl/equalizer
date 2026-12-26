package asia.myaplikasi.equalizer;

import android.media.audiofx.*;
import android.os.Build;

/** Kesan bunyi pada satu sesi audio. Sesi 0 ialah semua bunyi telefon. */
class Engine {
    private static final int PRIORITY = 1000;
    private DynamicsProcessing dp;   // Android 9+: 31 band, pemampat dan limiter
    private Equalizer eq;            // telefon lain: band asal telefon
    private LoudnessEnhancer loud;
    private Virtualizer virt;
    private BassBoost bass;          // kesan bass asal telefon, jika ada

    Engine(int session) {
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                DynamicsProcessing.Config c = new DynamicsProcessing.Config.Builder(
                        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, true, 31, true, 4, false, 0, true).build();
                dp = new DynamicsProcessing(PRIORITY, session, c);
            } catch (RuntimeException e) { dp = null; }
        }
        if (dp == null) {
            try { eq = new Equalizer(PRIORITY, session); } catch (RuntimeException e) { eq = null; }
            try { loud = new LoudnessEnhancer(session); } catch (RuntimeException e) { loud = null; }
        }
        try { bass = new BassBoost(PRIORITY, session); } catch (RuntimeException e) { bass = null; }
        try { virt = new Virtualizer(PRIORITY, session); } catch (RuntimeException e) { virt = null; }
    }

    /** Benar jika kesan masih hidup dan masih dikawal oleh app ini. */
    boolean alive() {
        AudioEffect e = dp != null ? dp : eq;
        try { return e != null && e.hasControl() && e.getEnabled(); } catch (RuntimeException x) { return false; }
    }

    boolean ok() { return dp != null || eq != null; }
    boolean full() { return dp != null; }

    boolean apply(Cfg c) {
        boolean good = false;
        try {
            if (dp != null) {
                for (int ch = 0; ch < 2; ch++) {
                    DynamicsProcessing.Eq e = new DynamicsProcessing.Eq(true, true, 31);
                    for (int i = 0; i < 31; i++) {
                        DynamicsProcessing.EqBand b = e.getBand(i);
                        b.setEnabled(true);
                        b.setCutoffFrequency(i == 30 ? 20480 : Cfg.center(i) * 1.1225f);
                        b.setGain(c.fine[i] + Surround.spread(c.sur, c.depth, ch, Cfg.center(i), i));
                    }
                    dp.setPreEqByChannelIndex(ch, e);
                    DynamicsProcessing.Mbc m = new DynamicsProcessing.Mbc(true, c.power || c.sur > 1, BANDS.length);
                    for (int i = 0; i < BANDS.length; i++) m.setBand(i, band(c, ch, i));
                    dp.setMbcByChannelIndex(ch, m);
                }
                dp.setInputGainAllChannelsTo(c.inputGain());
                dp.setLimiterAllChannelsTo(new DynamicsProcessing.Limiter(true, true, 0, 1, 60, 10, -2, 0));
                good = dp.setEnabled(true) == AudioEffect.SUCCESS;
            } else if (eq != null) {
                short[] r = eq.getBandLevelRange();
                for (short b = 0; b < eq.getNumberOfBands(); b++) {
                    float mb = 100 * Cfg.at(c.g, eq.getCenterFreq(b) / 1000f);
                    eq.setBandLevel(b, (short) Cfg.clamp(mb, r[0], r[1]));
                }
                good = eq.setEnabled(true) == AudioEffect.SUCCESS;
                if (loud != null) { int mB = (int) (Math.max(0, c.vol - 100) * 7.5f) + (c.power ? 500 : 0); loud.setTargetGain(mB); loud.setEnabled(mB > 0); }
            }
        } catch (RuntimeException e) { good = false; }
        try {
            if (bass != null) {
                if (c.bass > 0 && bass.getStrengthSupported()) bass.setStrength((short) (c.bass * 100));
                bass.setEnabled(c.bass > 0);
            }
        } catch (RuntimeException ignored) { }
        try {
            if (virt != null) {
                float v = Math.max(c.virt, c.sur > 0 ? c.depth : 0);
                if (v > 0 && virt.getStrengthSupported()) virt.setStrength((short) (v * 100));
                virt.setEnabled(v > 0);
            }
        } catch (RuntimeException ignored) { }
        return good;
    }

    /** Pemampat 4 jalur. Jalur bass sengaja lambat dan ringan supaya pukulan D'nBass tidak jadi rata. */
    private static final float[][] BANDS = {{150, 45, 90, 1.3f, -14, 3}, {500, 15, 100, 2, -20, 2}, {4000, 20, 70, 1.6f, -20, 3}, {20000, 15, 50, 1.4f, -22, 5}};
    private float[][] offset = new float[2][4];

    private DynamicsProcessing.MbcBand band(Cfg c, int ch, int i) {
        float[] b = BANDS[i];
        float ratio = !c.power ? 1 : c.clear ? 1 + (b[3] - 1) * 0.4f : b[3], post = !c.power ? 0 : c.clear ? b[5] * 0.6f : b[5];
        return new DynamicsProcessing.MbcBand(c.power || c.sur > 1, b[0], b[1], b[2], ratio, b[4], 6, -90, 1, 0, post + offset[ch][i]);
    }

    /** Gerakkan bunyi antara kiri dan kanan; bass tidak disentuh. */
    void move(Cfg c, float[][] o) {
        offset = o;
        if (dp == null) return;
        try {
            for (int ch = 0; ch < 2; ch++) for (int i = 1; i < 4; i++) dp.setMbcBandByChannelIndex(ch, i, band(c, ch, i));
        } catch (RuntimeException ignored) { }
    }

    void release() {
        for (AudioEffect e : new AudioEffect[]{dp, eq, loud, virt, bass}) if (e != null) try { e.release(); } catch (RuntimeException ignored) { }
    }
}
