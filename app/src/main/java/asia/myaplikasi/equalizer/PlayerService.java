package asia.myaplikasi.equalizer;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.media.session.*;
import android.net.Uri;
import android.os.*;
import android.view.SurfaceHolder;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.json.*;

/** Pemain MP3/MP4. Kekal berjalan apabila skrin app ditutup. Semua arahan dijalankan pada thread utama. */
public class PlayerService extends Service implements AudioManager.OnAudioFocusChangeListener {
    static class Track {
        final String uri, name; final boolean video;
        Track(String u, String n, boolean v) { uri = u; name = n; video = v; }
    }

    static final String PLAY = "play", TOGGLE = "toggle", NEXT = "next", PREV = "prev";
    static final List<Track> tracks = new CopyOnWriteArrayList<>();
    static volatile int index, session, repeat, width, height;   // repeat: 0 tidak, 1 semua, 2 satu lagu
    static volatile boolean shuffle, prepared;
    static volatile String error = "";
    static volatile PlayerService self;
    static Runnable onChange;
    private static boolean loaded;
    private static SurfaceHolder holder;

    private volatile MediaPlayer mp;
    private MediaSession ms;
    private AudioManager am;
    private AudioFocusRequest focus;
    private boolean resumeOnFocus, wantPlay;
    private int fails;

    // ---- senarai lagu ----
    static synchronized void init(Context c) {
        if (loaded) return;
        loaded = true;
        try {
            JSONObject o = new JSONObject(Cfg.prefs(c).getString("list", "{}"));
            JSONArray a = o.optJSONArray("t");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject t = a.getJSONObject(i);
                tracks.add(new Track(t.getString("u"), t.getString("n"), t.optBoolean("v")));
            }
            index = Math.max(0, Math.min(o.optInt("i"), tracks.size() - 1));
            repeat = o.optInt("r");
            shuffle = o.optBoolean("s");
        } catch (JSONException ignored) { }
    }

    static void save(Context c) {
        try {
            JSONArray a = new JSONArray();
            for (Track t : tracks) a.put(new JSONObject().put("u", t.uri).put("n", t.name).put("v", t.video));
            Cfg.prefs(c).edit().putString("list", new JSONObject().put("t", a).put("i", index).put("r", repeat).put("s", shuffle).toString()).apply();
        } catch (JSONException ignored) { }
    }

    static Track current() { int i = index; return i >= 0 && i < tracks.size() ? tracks.get(i) : null; }

    static void remove(Context c, int i) {
        if (i < 0 || i >= tracks.size()) return;
        Track t = tracks.remove(i);
        boolean again = false;
        for (Track x : tracks) again |= x.uri.equals(t.uri);
        if (!again) try { c.getContentResolver().releasePersistableUriPermission(Uri.parse(t.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (RuntimeException ignored) { }
        if (i == index && self != null) self.stopSelf();
        if (i < index || index >= tracks.size()) index = Math.max(0, index - 1);
        save(c);
    }

    static void send(Context c, String action, int i) {
        try { c.startForegroundService(new Intent(c, PlayerService.class).setAction(action).putExtra("i", i)); }
        catch (RuntimeException e) { error = Cfg.t(c, "The player could not start.", "Pemain tidak dapat dimulakan."); }
    }

    static boolean playing() { PlayerService s = self; try { return s != null && prepared && s.mp.isPlaying(); } catch (RuntimeException e) { return false; } }
    static int position() { PlayerService s = self; try { return s != null && prepared ? s.mp.getCurrentPosition() : 0; } catch (RuntimeException e) { return 0; } }
    static int duration() { PlayerService s = self; try { return s != null && prepared ? s.mp.getDuration() : 0; } catch (RuntimeException e) { return 0; } }
    static void seek(int ms) { PlayerService s = self; if (s != null && prepared) try { s.mp.seekTo(ms); s.show(); } catch (RuntimeException ignored) { } }

    static void display(SurfaceHolder h) {
        holder = h;
        PlayerService s = self;
        if (s != null && s.mp != null) try { s.mp.setDisplay(h); } catch (RuntimeException ignored) { }
    }

    static String state() {
        try {
            JSONArray a = new JSONArray();
            for (Track t : tracks) a.put(new JSONObject().put("n", t.name).put("v", t.video));
            return new JSONObject().put("list", a).put("i", index).put("playing", playing()).put("pos", position()).put("dur", Math.max(0, duration()))
                    .put("open", self != null && prepared).put("repeat", repeat).put("shuffle", shuffle).put("err", error).toString();
        } catch (JSONException e) { return "{\"list\":[]}"; }
    }

    // ---- gema bilik untuk 5D (lagu dalam app ini sahaja) ----
    private android.media.audiofx.EnvironmentalReverb hall;
    private static float level;

    static void room(Cfg c) {
        level = c == null || !c.on || c.sur != 3 ? 0 : c.depth / 10 * 0.7f;
        PlayerService s = self;
        if (s != null) s.send();
    }

    private void send() { if (mp != null && hall != null) try { mp.setAuxEffectSendLevel(level); } catch (RuntimeException ignored) { } }

    // ---- servis ----
    private final BroadcastReceiver unplug = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { pause(); }
    };

    @Override public void onCreate() {
        super.onCreate();
        init(this);
        self = this;
        am = getSystemService(AudioManager.class);
        session = am.generateAudioSessionId();
        try {
            hall = new android.media.audiofx.EnvironmentalReverb(0, 0);
            hall.setRoomLevel((short) -400);
            hall.setRoomHFLevel((short) -900);
            hall.setDecayTime(1900);
            hall.setDecayHFRatio((short) 600);
            hall.setReflectionsLevel((short) -900);
            hall.setReflectionsDelay(20);
            hall.setReverbLevel((short) 200);
            hall.setReverbDelay(35);
            hall.setDiffusion((short) 1000);
            hall.setDensity((short) 1000);
            hall.setEnabled(true);
        } catch (RuntimeException e) { hall = null; }
        room(Cfg.load(this));
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs()).setOnAudioFocusChangeListener(this).build();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("player", Cfg.t(this, "Music player", "Pemain muzik"), NotificationManager.IMPORTANCE_LOW));
        ms = new MediaSession(this, "EqualizerUdin");
        ms.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { step(1, true); }
            @Override public void onSkipToPrevious() { back(); }
            @Override public void onSeekTo(long p) { seek((int) p); }
            @Override public void onStop() { stopSelf(); }
        });
        IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unplug, f, Context.RECEIVER_NOT_EXPORTED); else registerReceiver(unplug, f);
    }

    private static AudioAttributes attrs() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        front();
        String a = i == null ? null : i.getAction();
        if (current() == null) { stopSelf(); return START_NOT_STICKY; }
        if (PLAY.equals(a)) { fails = 0; index = Math.max(0, Math.min(i.getIntExtra("i", 0), tracks.size() - 1)); open(true); }
        else if (NEXT.equals(a)) step(1, true);
        else if (PREV.equals(a)) back();
        else if (playing()) pause();
        else play();
        return START_NOT_STICKY;
    }

    private void open(boolean start) {
        close();
        Track t = current();
        if (t == null) { stopSelf(); return; }
        error = "";
        wantPlay = start;
        MediaPlayer p = new MediaPlayer();
        mp = p;
        try {
            p.setAudioSessionId(session);
            p.setAudioAttributes(attrs());
            p.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            p.setDataSource(this, Uri.parse(t.uri));
            if (hall != null) try { p.attachAuxEffect(hall.getId()); } catch (RuntimeException ignored) { }
            send();
            if (t.video && holder != null) p.setDisplay(holder);
            p.setOnVideoSizeChangedListener((m, w, h) -> { width = w; height = h; changed(); });
            p.setOnPreparedListener(m -> { if (m != mp) return; prepared = true; fails = 0; if (wantPlay) play(); else show(); });
            p.setOnCompletionListener(m -> { if (m == mp && prepared) ended(); });
            p.setOnErrorListener((m, what, extra) -> { if (m == mp) failed(); return true; });
            p.prepareAsync();
        } catch (java.io.IOException | RuntimeException e) { failed(); }
        save(this);
        show();
        changed();
    }

    private void failed() {
        Track t = current();
        String msg = "\u201c" + (t == null ? "" : t.name) + Cfg.t(this, "\u201d cannot be played. The file may have been deleted or its format is not supported.", "\u201d tidak dapat dimainkan. Fail mungkin sudah dipadam atau formatnya tidak disokong.");
        close();
        if (++fails < tracks.size() && next(false) != index) { index = next(false); open(true); }
        else { fails = 0; show(); }
        error = msg;
    }

    private void close() {
        MediaPlayer p = mp;
        prepared = false; mp = null; width = height = 0;
        if (p != null) try { p.release(); } catch (RuntimeException ignored) { }
    }

    private void play() {
        if (mp == null) { open(true); return; }
        wantPlay = true;
        if (!prepared) return;
        if (am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { show(); return; }
        front();
        mp.start();
        ms.setActive(true);
        // Dalam mod serasi, EQ perlu dipasang pada sesi pemain ini
        Cfg c = Cfg.load(this);
        if (c.on && c.compat) try { startForegroundService(new Intent(this, EqService.class)); } catch (RuntimeException ignored) { }
        show();
        changed();
    }

    private void pause() {
        wantPlay = resumeOnFocus = false;
        if (playing()) mp.pause();
        show();
        changed();
    }

    private void ended() {
        if (repeat == 2) { mp.seekTo(0); play(); }
        else step(1, false);
    }

    private int next(boolean wrap) {
        int n = tracks.size();
        if (n < 2) return wrap ? 0 : index;
        if (shuffle) { int r = new Random().nextInt(n - 1); return r >= index ? r + 1 : r; }
        return index + 1 < n ? index + 1 : wrap || repeat == 1 ? 0 : index;
    }

    /** byUser: tekan butang, jadi sentiasa bergerak walaupun di hujung senarai. */
    private void step(int d, boolean byUser) {
        int n = next(byUser || repeat == 1);
        if (!byUser && n == index && repeat != 1) { seek(0); pause(); return; }
        index = n;
        open(true);
    }

    private void back() {
        if (position() > 3000 || index == 0) { if (prepared) { seek(0); play(); } else open(true); return; }
        index--;
        open(true);
    }

    @Override public void onAudioFocusChange(int f) {
        if (f == AudioManager.AUDIOFOCUS_LOSS) pause();
        else if (f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) { boolean was = playing(); pause(); resumeOnFocus = was; }
        else if (f == AudioManager.AUDIOFOCUS_GAIN && resumeOnFocus) { resumeOnFocus = false; play(); }
    }

    private void changed() { if (onChange != null) onChange.run(); }

    private void front() {
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(2, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            else startForeground(2, note());
        } catch (RuntimeException ignored) { }
    }

    private void show() {
        boolean on = playing();
        Track t = current();
        ms.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, t == null ? "" : t.name).putLong(MediaMetadata.METADATA_KEY_DURATION, duration()).build());
        ms.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
                .setState(on ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, position(), 1).build());
        getSystemService(NotificationManager.class).notify(2, note());
        if (!on && !wantPlay) stopForeground(STOP_FOREGROUND_DETACH);
    }

    private Notification.Action act(int icon, String label, String action, int code) {
        PendingIntent p = PendingIntent.getForegroundService(this, code, new Intent(this, PlayerService.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), label, p).build();
    }

    private Notification note() {
        Track t = current();
        boolean on = playing() || wantPlay;
        return new Notification.Builder(this, "player").setSmallIcon(R.drawable.ic_eq).setContentTitle(t == null ? Cfg.t(this, "Music player", "Pemain muzik") : t.name).setContentText("Equalizer Udin")
                .setContentIntent(PendingIntent.getActivity(this, 3, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .addAction(act(android.R.drawable.ic_media_previous, Cfg.t(this, "Previous", "Sebelum"), PREV, 4))
                .addAction(on ? act(android.R.drawable.ic_media_pause, Cfg.t(this, "Pause", "Jeda"), TOGGLE, 5) : act(android.R.drawable.ic_media_play, Cfg.t(this, "Play", "Main"), TOGGLE, 5))
                .addAction(act(android.R.drawable.ic_media_next, Cfg.t(this, "Next", "Seterusnya"), NEXT, 6))
                .setStyle(new Notification.MediaStyle().setMediaSession(ms.getSessionToken()).setShowActionsInCompactView(0, 1, 2)).setOngoing(on).build();
    }

    @Override public void onDestroy() {
        EqService.known.remove(session);
        session = 0;
        close();
        if (hall != null) try { hall.release(); } catch (RuntimeException ignored) { }
        self = null;
        unregisterReceiver(unplug);
        am.abandonAudioFocusRequest(focus);
        ms.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        getSystemService(NotificationManager.class).cancel(2);
        changed();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
