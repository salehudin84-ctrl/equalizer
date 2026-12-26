package asia.myaplikasi.equalizer;

import android.content.*;
import org.json.*;

/** Tetapan bunyi yang dihantar oleh skrin app dan disimpan untuk servis. */
class Cfg {
    static final float[] FREQ = {31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    boolean on, compat;
    float vol = 100, virt;
    String name = "";
    final float[] g = new float[10];

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("eq", Context.MODE_PRIVATE); }
    static void save(Context c, String json) { prefs(c).edit().putString("cfg", json).apply(); }

    static Cfg load(Context c) {
        Cfg r = new Cfg();
        try {
            JSONObject o = new JSONObject(prefs(c).getString("cfg", "{}"));
            JSONArray a = o.optJSONArray("g");
            if (a == null) return r;
            r.on = o.optBoolean("on");
            r.compat = o.optBoolean("compat");
            r.vol = clamp((float) o.optDouble("vol", 100), 0, 200);
            r.virt = clamp((float) o.optDouble("virt", 0), 0, 10);
            r.name = o.optString("name");
            for (int i = 0; i < 10; i++) r.g[i] = clamp((float) a.optDouble(i, 0), -12, 24);
        } catch (JSONException ignored) { }
        return r;
    }

    static void setOn(Context c, boolean on) {
        try {
            JSONObject o = new JSONObject(prefs(c).getString("cfg", "{}"));
            save(c, o.put("on", on).toString());
        } catch (JSONException ignored) { }
    }

    /** Tolak sebahagian daripada boost paling tinggi; limiter menahan selebihnya. */
    float inputGain() {
        float peak = 0;
        for (float x : g) peak = Math.max(peak, x);
        double v = vol <= 0 ? -80 : vol <= 100 ? 40 * Math.log10(vol / 100) : (vol - 100) / 10;
        return clamp((float) v - peak * 0.5f, -80, 10);
    }

    static float clamp(float v, float a, float b) { return Float.isNaN(v) ? a : Math.max(a, Math.min(b, v)); }
}
