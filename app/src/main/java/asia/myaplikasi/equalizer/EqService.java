package asia.myaplikasi.equalizer;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.audiofx.AudioEffect;
import android.os.*;
import java.util.*;

/** Mengekalkan EQ walaupun skrin app ditutup. */
public class EqService extends Service {
    static final String OFF = "asia.myaplikasi.equalizer.OFF", USE = "asia.myaplikasi.equalizer.USE";
    private AutoEq auto;
    static volatile String status = "off";
    private Engine global;
    private final Map<Integer, Engine> sessions = new HashMap<>();
    /** Sesi audio yang diumumkan oleh app muzik, dan nama pakejnya. */
    static final Map<Integer, String> known = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile Engine live;

    static String now() {
        Engine e = live;
        return e != null && (status.equals("global") || status.equals("basic")) && !e.alive() ? "taken" : status;
    }

    // App muzik mengumumkan sesi audionya; digunakan dalam mod serasi
    private final BroadcastReceiver player = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            int id = i.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0);
            if (id <= 0) return;
            if (AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION.equals(i.getAction())) {
                String p = i.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME);
                known.put(id, p == null ? "" : p);
            }
            else { known.remove(id); Engine e = sessions.remove(id); if (e != null) e.release(); }
            update();
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        auto = new AutoEq(this);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("eq", Cfg.t(this, "Equalizer active", "Equalizer aktif"), NotificationManager.IMPORTANCE_LOW));
        IntentFilter f = new IntentFilter(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION);
        f.addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(player, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(player, f);
    }

    @Override public int onStartCommand(Intent i, int flags, int startId) {
        Cfg c = Cfg.load(this);
        Notification n = note(c);
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, n);
        if (i != null && OFF.equals(i.getAction())) { Cfg.setOn(this, false); c.on = false; }
        if (!c.on) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY; }
        auto.mode(c.auto);
        if (i != null && USE.equals(i.getAction())) auto.accept();
        update();
        return START_STICKY;
    }

    private final Handler h = new Handler(Looper.getMainLooper());
    private Cfg moving;
    private double phase;
    private final Runnable spin = new Runnable() {
        @Override public void run() {
            Cfg c = moving;
            if (c == null) return;
            if (!getSystemService(android.media.AudioManager.class).isMusicActive()) { h.postDelayed(this, 700); return; }
            phase = (phase + 2 * Math.PI * 0.08 / Surround.seconds(c.sur)) % (2 * Math.PI);
            place(c, Surround.move(c.sur, c.depth, phase));
            h.postDelayed(this, 80);
        }
    };

    private void place(Cfg c, float[][] o) {
        if (global != null) global.move(c, o);
        for (Engine e : sessions.values()) e.move(c, o);
    }

    private void surround(Cfg c) {
        PlayerService.room(c);
        boolean was = moving != null;
        moving = c.sur > 1 ? c : null;
        if (moving != null && !was) h.post(spin);
        if (moving == null && was) { h.removeCallbacks(spin); phase = 0; place(c, new float[2][4]); }
    }

    void refresh() { if (Cfg.load(this).on) getSystemService(NotificationManager.class).notify(1, note(Cfg.load(this))); }

    void update() {
        Cfg c = Cfg.load(this);
        if (!c.on) return;
        c.add(AutoEq.fix);
        if (!c.compat) {
            for (Engine e : sessions.values()) e.release();
            sessions.clear();
            if (global == null) global = new Engine(0);
            boolean good = global.ok() && global.apply(c);
            if (!good) {   // app lain mungkin mengambil alih: cuba sekali lagi
                global.release();
                global = new Engine(0);
                good = global.ok() && global.apply(c);
            }
            live = global;
            status = !good ? "fail" : global.full() ? "global" : "basic";
        } else {
            live = null;
            if (global != null) { global.release(); global = null; }
            int own = PlayerService.session;
            if (own != 0) known.put(own, getPackageName());
            boolean any = false;
            for (int id : known.keySet()) {
                Engine e = sessions.get(id);
                if (e == null) sessions.put(id, e = new Engine(id));
                any |= e.apply(c);
            }
            status = any ? "sessionOn" : "session";
        }
        surround(c);
    }

    private Notification note(Cfg c) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent off = PendingIntent.getService(this, 1, new Intent(this, EqService.class).setAction(OFF), PendingIntent.FLAG_IMMUTABLE);
        boolean sug = AutoEq.sug != null;
        Notification.Builder b = new Notification.Builder(this, "eq").setSmallIcon(R.drawable.ic_eq).setContentTitle(Cfg.t(this, "Equalizer active", "Equalizer aktif"))
                .setContentText(sug ? Cfg.t(this, "EQ suggestion ready", "Ada cadangan EQ") + (AutoEq.title.isEmpty() ? "" : ": " + AutoEq.title) : c.name).setContentIntent(open).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, Cfg.t(this, "Turn off", "Matikan"), off).build());
        if (sug) b.addAction(new Notification.Action.Builder(null, Cfg.t(this, "Use suggestion", "Guna cadangan"), PendingIntent.getService(this, 2, new Intent(this, EqService.class).setAction(USE), PendingIntent.FLAG_IMMUTABLE)).build());
        return b.build();
    }

    @Override public void onDestroy() {
        unregisterReceiver(player);
        auto.stop();
        moving = null;
        h.removeCallbacks(spin);
        PlayerService.room(null);
        if (!MainActivity.visible) Levels.I.stop();
        live = null;
        known.clear();
        if (global != null) global.release();
        for (Engine e : sessions.values()) e.release();
        status = "off";
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
