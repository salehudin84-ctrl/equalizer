package asia.myaplikasi.equalizer;

import android.content.*;
import org.json.*;

/** Tetapan bunyi yang dihantar oleh skrin app dan disimpan untuk servis. */
class Cfg {
    static final float[] FREQ = {31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    boolean on, compat, power, clear;
    int auto, sur;
    float depth;
    float vol = 100, virt, bass;
    String name = "";
    final float[] g = new float[10];
    /** Lengkung halus: 31 band, satu pertiga oktaf bermula 20 Hz. */
    final float[] fine = new float[31];

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("eq", Context.MODE_PRIVATE); }
    /** Teks ikut bahasa pilihan; Inggeris ialah asal. */
    static String t(Context c, String en, String ms) { return prefs(c).getBoolean("ms", false) ? ms : en; }
    static void save(Context c, String json) { prefs(c).edit().putString("cfg", json).apply(); }

    static Cfg load(Context c) {
        Cfg r = new Cfg();
        try {
            JSONObject o = new JSONObject(prefs(c).getString("cfg", "{}"));
            JSONArray a = o.optJSONArray("g");
            if (a == null) return r;
            r.on = o.optBoolean("on");
            r.compat = o.optBoolean("compat");
            r.power = o.optBoolean("power");
            r.clear = o.optBoolean("clear");
            r.auto = o.optInt("auto");
            r.sur = Math.max(0, Math.min(3, o.optInt("sur")));
            r.depth = clamp((float) o.optDouble("dep", 6), 0, 10);
            r.vol = clamp((float) o.optDouble("vol", 100), 0, 300);
            r.bass = clamp((float) o.optDouble("bass", 0), 0, 10);
            r.virt = clamp((float) o.optDouble("virt", 0), 0, 10);
            r.name = o.optString("name");
            for (int i = 0; i < 10; i++) r.g[i] = clamp((float) a.optDouble(i, 0), -15, 30);
            JSONArray h = o.optJSONArray("h");
            for (int i = 0; i < 31; i++) r.fine[i] = h == null ? at(r.g, center(i)) : clamp((float) h.optDouble(i, 0), -30, 30);
        } catch (JSONException ignored) { }
        return r;
    }

    static void setOn(Context c, boolean on) {
        try {
            JSONObject o = new JSONObject(prefs(c).getString("cfg", "{}"));
            save(c, o.put("on", on).toString());
        } catch (JSONException ignored) { }
    }

    /** Beri ruang kepada bass, supaya limiter tidak meratakan pukulannya. */
    float inputGain() {
        float peak = 0;
        for (float x : fine) peak = Math.max(peak, x);
        double v = vol <= 0 ? -80 : vol <= 100 ? 40 * Math.log10(vol / 100) : (vol - 100) * 0.075;
        return clamp((float) v - peak * (power ? 0.6f : 0.8f), -80, 15);
    }

    /** Tambah pelarasan auto untuk lagu semasa. */
    void add(float[] fix) {
        for (int i = 0; i < 31; i++) fine[i] += at(fix, center(i));
        for (int i = 0; i < 10; i++) g[i] += fix[i];
    }

    static float center(int i) { return (float) (20 * Math.pow(2, i / 3.0)); }

    /** Gain pada satu frekuensi, dianggar antara 10 slider. */
    static float at(float[] g, float hz) {
        if (hz <= FREQ[0]) return g[0];
        for (int i = 1; i < 10; i++) if (hz <= FREQ[i]) {
            float t = (float) (Math.log(hz / FREQ[i - 1]) / Math.log(FREQ[i] / FREQ[i - 1]));
            return g[i - 1] + t * (g[i] - g[i - 1]);
        }
        return g[9];
    }

    static float clamp(float v, float a, float b) { return Float.isNaN(v) ? a : Math.max(a, Math.min(b, v)); }
}
