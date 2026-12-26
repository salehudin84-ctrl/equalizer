package asia.myaplikasi.equalizer;

import android.content.ComponentName;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.*;
import android.os.*;
import java.util.*;
import org.json.*;

/** Dengar permulaan setiap lagu dan laraskan EQ. Mod: 0 manual, 1 cadang, 2 auto. Berjalan pada thread utama. */
class AutoEq {
    static volatile String state = "off", title = "";
    static volatile float[] fix = new float[10], sug;
    private final EqService svc;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final AutoMath math = new AutoMath();
    private final LinkedHashMap<String, float[]> memory = new LinkedHashMap<>();
    private int mode;
    private String key;
    private boolean quiet = true, done;
    private long start;
    private float[] from, to;
    private int step;

    AutoEq(EqService s) {
        svc = s;
        try {
            JSONArray a = new JSONArray(Cfg.prefs(s).getString("songs", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONArray g = a.getJSONObject(i).getJSONArray("g");
                float[] f = new float[10];
                for (int k = 0; k < 10; k++) f[k] = Cfg.clamp((float) g.getDouble(k), -AutoMath.MAX, AutoMath.MAX);
                memory.put(a.getJSONObject(i).getString("k"), f);
            }
        } catch (JSONException ignored) { }
    }

    void mode(int m) {
        if (m == mode) return;
        mode = m;
        h.removeCallbacks(tick);
        key = null; quiet = true; sug = null;
        if (m == 0) { state = "off"; ramp(new float[10]); } else { state = "wait"; h.post(tick); }
    }

    void stop() { h.removeCallbacksAndMessages(null); state = "off"; fix = new float[10]; sug = null; }

    void accept() {
        float[] s = sug;
        if (s == null) return;
        sug = null;
        remember(s);
        ramp(s);
        state = "applied";
        svc.refresh();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() { h.postDelayed(this, listen()); }
    };

    private long listen() {
        if (!svc.getSystemService(AudioManager.class).isMusicActive()) { quiet = true; if (!done) state = "wait"; return 1000; }
        long now = SystemClock.elapsedRealtime();
        String k = song();
        boolean fresh = k != null ? !k.equals(key) : key != null || quiet || now - start > 180000;
        quiet = false;
        if (fresh) {
            key = k; start = now; done = false; math.reset();
            boolean had = sug != null;
            sug = null;
            title = k == null ? "" : k.split("\n")[0];
            float[] old = k == null ? null : memory.get(k);
            if (old != null) { done = true; ramp(old); state = "applied"; } else { state = "listen"; ramp(new float[10]); }
            if (had) svc.refresh();
        }
        if (done) return 1000;
        Levels.I.start();
        if (now - start > 2000) { double[] p = Levels.I.octaves(); if (p != null) math.add(p); }
        if (math.n >= 80) {
            done = true;
            float[] f = math.fix();
            if (mode == 2) { remember(f); ramp(f); state = "applied"; } else { sug = f; state = "suggest"; svc.refresh(); }
        } else if (now - start > 40000) { done = true; state = "nodata"; }
        return 125;
    }

    /** Tajuk dan artis lagu semasa, atau null jika tidak diketahui. */
    private String song() {
        PlayerService.Track t = PlayerService.current();
        if (PlayerService.playing() && t != null) return t.name + "\n";
        try {
            for (MediaController c : svc.getSystemService(MediaSessionManager.class).getActiveSessions(new ComponentName(svc, MediaAccess.class))) {
                PlaybackState s = c.getPlaybackState();
                MediaMetadata m = c.getMetadata();
                if (s == null || m == null || s.getState() != PlaybackState.STATE_PLAYING) continue;
                String n = m.getString(MediaMetadata.METADATA_KEY_TITLE), a = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
                if (n != null && !n.isEmpty()) return n + "\n" + (a == null ? "" : a);
            }
        } catch (RuntimeException ignored) { }
        return null;
    }

    private void remember(float[] f) {
        if (key == null) return;
        memory.remove(key);
        memory.put(key, f);
        while (memory.size() > 300) memory.remove(memory.keySet().iterator().next());
        try {
            JSONArray a = new JSONArray();
            for (Map.Entry<String, float[]> e : memory.entrySet()) {
                JSONArray g = new JSONArray();
                for (float x : e.getValue()) g.put(Math.round(x * 10) / 10.0);
                a.put(new JSONObject().put("k", e.getKey()).put("g", g));
            }
            Cfg.prefs(svc).edit().putString("songs", a.toString()).apply();
        } catch (JSONException ignored) { }
    }

    /** Tukar perlahan-lahan dalam kira-kira satu saat supaya tidak melompat. */
    private void ramp(float[] target) {
        if (Arrays.equals(target, fix)) return;
        from = fix; to = target; step = 0;
        h.removeCallbacks(slide);
        h.post(slide);
    }

    private final Runnable slide = new Runnable() {
        @Override public void run() {
            step++;
            float[] f = new float[10];
            for (int i = 0; i < 10; i++) f[i] = step >= 10 ? to[i] : from[i] + (to[i] - from[i]) * step / 10;
            fix = f;
            svc.update();
            if (step < 10) h.postDelayed(this, 100);
        }
    };

    static String json() {
        try {
            JSONArray f = new JSONArray(), s = new JSONArray();
            float[] a = fix, b = sug;
            for (int i = 0; i < 10; i++) { f.put(a[i]); if (b != null) s.put(b[i]); }
            return new JSONObject().put("state", state).put("title", title).put("fix", f).put("sug", s).toString();
        } catch (JSONException e) { return "{}"; }
    }
}
