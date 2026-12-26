package asia.myaplikasi.equalizer;

import android.media.audiofx.*;
import android.os.Build;

/** Kesan bunyi pada satu sesi audio. Sesi 0 ialah semua bunyi telefon. */
class Engine {
    private static final int PRIORITY = 1000;
    private DynamicsProcessing dp;   // Android 9+: 10 band dan limiter
    private Equalizer eq;            // telefon lain: band asal telefon
    private LoudnessEnhancer loud;
    private Virtualizer virt;

    Engine(int session) {
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                DynamicsProcessing.Config c = new DynamicsProcessing.Config.Builder(
                        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, true, 10, false, 0, false, 0, true).build();
                dp = new DynamicsProcessing(PRIORITY, session, c);
            } catch (RuntimeException e) { dp = null; }
        }
        if (dp == null) {
            try { eq = new Equalizer(PRIORITY, session); } catch (RuntimeException e) { eq = null; }
            try { loud = new LoudnessEnhancer(session); } catch (RuntimeException e) { loud = null; }
        }
        try { virt = new Virtualizer(PRIORITY, session); } catch (RuntimeException e) { virt = null; }
    }

    boolean ok() { return dp != null || eq != null; }
    boolean full() { return dp != null; }

    boolean apply(Cfg c) {
        boolean good = false;
        try {
            if (dp != null) {
                DynamicsProcessing.Eq e = new DynamicsProcessing.Eq(true, true, 10);
                for (int i = 0; i < 10; i++) {
                    DynamicsProcessing.EqBand b = e.getBand(i);
                    b.setEnabled(true);
                    b.setCutoffFrequency(i == 9 ? 20000 : (float) Math.sqrt(Cfg.FREQ[i] * Cfg.FREQ[i + 1]));
                    b.setGain(c.g[i]);
                }
                dp.setPreEqAllChannelsTo(e);
                dp.setInputGainAllChannelsTo(c.inputGain());
                dp.setLimiterAllChannelsTo(new DynamicsProcessing.Limiter(true, true, 0, 1, 60, 10, -2, 0));
                good = dp.setEnabled(true) == AudioEffect.SUCCESS;
            } else if (eq != null) {
                short[] r = eq.getBandLevelRange();
                for (short b = 0; b < eq.getNumberOfBands(); b++) {
                    float mb = 100 * gainAt(c, eq.getCenterFreq(b) / 1000f);
                    eq.setBandLevel(b, (short) Cfg.clamp(mb, r[0], r[1]));
                }
                good = eq.setEnabled(true) == AudioEffect.SUCCESS;
                if (loud != null) { loud.setTargetGain((int) Math.max(0, (c.vol - 100) * 10)); loud.setEnabled(c.vol > 100); }
            }
        } catch (RuntimeException e) { good = false; }
        try {
            if (virt != null) {
                if (c.virt > 0 && virt.getStrengthSupported()) virt.setStrength((short) (c.virt * 100));
                virt.setEnabled(c.virt > 0);
            }
        } catch (RuntimeException ignored) { }
        return good;
    }

    private static float gainAt(Cfg c, float hz) {
        float[] f = Cfg.FREQ;
        if (hz <= f[0]) return c.g[0];
        for (int i = 1; i < 10; i++) if (hz <= f[i]) {
            float t = (float) (Math.log(hz / f[i - 1]) / Math.log(f[i] / f[i - 1]));
            return c.g[i - 1] + t * (c.g[i] - c.g[i - 1]);
        }
        return c.g[9];
    }

    void release() {
        for (AudioEffect e : new AudioEffect[]{dp, eq, loud, virt}) if (e != null) try { e.release(); } catch (RuntimeException ignored) { }
    }
}
