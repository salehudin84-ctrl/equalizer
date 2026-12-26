package asia.myaplikasi.equalizer;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.ComponentName;
import android.content.pm.ApplicationInfo;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.media.*;
import android.media.session.*;
import android.net.Uri;
import android.provider.Settings;
import android.util.Base64;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.FrameLayout;
import java.io.ByteArrayOutputStream;
import java.util.*;
import org.json.*;

public class MainActivity extends Activity {
    private WebView web;
    private FrameLayout root;
    private boolean ready;
    private final Levels levels = Levels.I;
    static volatile boolean visible;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        web.setBackgroundColor(0);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setTextZoom(100);
        web.addJavascriptInterface(new Bridge(), "Native");
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) { ready = true; sync(); }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
        });
        FrameLayout root = new FrameLayout(this);
        this.root = root;
        paint(Cfg.prefs(this).getInt("bg", 0xFF241038), Cfg.prefs(this).getBoolean("light", false));
        root.addView(web);
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener((v, w) -> {
            Insets i = w.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        PlayerService.init(this);
        if (b == null) view(getIntent());
        web.loadUrl("file:///android_asset/index.html");
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); view(i); }

    /** Fail yang dibuka dari pengurus fail melalui "Buka dengan". */
    private void view(Intent i) {
        if (i != null && Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null) add(Collections.singletonList(i.getData()));
    }

    private void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*"}).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, 7); } catch (RuntimeException e) { PlayerService.error = Cfg.t(this, "This phone has no file picker.", "Telefon ini tiada pemilih fail."); }
    }

    @Override protected void onActivityResult(int code, int result, Intent d) {
        super.onActivityResult(code, result, d);
        if (code == 8 && result == RESULT_OK && d != null && d.getData() != null) saveBg(d.getData());
        if (code != 7 || result != RESULT_OK || d == null) return;
        List<Uri> l = new ArrayList<>();
        if (d.getClipData() != null) for (int i = 0; i < d.getClipData().getItemCount(); i++) l.add(d.getClipData().getItemAt(i).getUri());
        else if (d.getData() != null) l.add(d.getData());
        add(l);
    }

    private void add(List<Uri> uris) {
        new Thread(() -> {
            List<PlayerService.Track> got = new ArrayList<>();
            for (Uri u : uris) {
                try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (RuntimeException ignored) { }
                String name = null, type = null;
                try (android.database.Cursor c = getContentResolver().query(u, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (c != null && c.moveToFirst()) name = c.getString(0);
                } catch (RuntimeException ignored) { }
                try { type = getContentResolver().getType(u); } catch (RuntimeException ignored) { }
                if (name == null) name = u.getLastPathSegment();
                if (name == null) name = "File";
                boolean video = type != null ? type.startsWith("video/") : name.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|mkv|webm|3gp|mov)");
                got.add(new PlayerService.Track(u.toString(), name.replaceFirst("\\.[A-Za-z0-9]{2,4}$", ""), video));
            }
            main.post(() -> {
                if (got.isEmpty()) return;
                int at = PlayerService.tracks.size();
                PlayerService.tracks.addAll(got);
                PlayerService.save(this);
                playAt(at);
            });
        }).start();
    }

    private void playAt(int i) {
        if (i < 0 || i >= PlayerService.tracks.size()) return;
        web.evaluateJavascript("document.getElementById('au').pause()", null);
        PlayerService.send(this, PlayerService.PLAY, i);
        PlayerService.index = i;
        if (PlayerService.tracks.get(i).video) startActivity(new Intent(this, VideoActivity.class));
    }

    /** Arahan daripada tab Muzik. */
    private void music(String cmd, int v) {
        switch (cmd) {
            case "pick": pickFiles(); break;
            case "play": playAt(v); break;
            case "watch": startActivity(new Intent(this, VideoActivity.class)); break;
            case "seek": PlayerService.seek(v); break;
            case "remove": PlayerService.remove(this, v); break;
            case "repeat": PlayerService.repeat = (PlayerService.repeat + 1) % 3; PlayerService.save(this); break;
            case "shuffle": PlayerService.shuffle = !PlayerService.shuffle; PlayerService.save(this); break;
            default: if (PlayerService.current() != null) PlayerService.send(this, cmd, 0);
        }
    }

    @Override protected void onResume() { super.onResume(); visible = true; web.onResume(); if (mic()) levels.start(); sync(); }
    @Override protected void onPause() { web.evaluateJavascript("document.getElementById('au').pause()", null); web.onPause(); visible = false; Cfg c = Cfg.load(this); if (!c.on || c.auto == 0) levels.stop(); super.onPause(); }
    @Override protected void onDestroy() { web.destroy(); super.onDestroy(); }

    /** EQ mungkin dimatikan dari notifikasi semasa skrin ini ditutup. */
    private void sync() {
        if (ready && Cfg.prefs(this).contains("cfg")) web.evaluateJavascript("window.syncOn&&syncOn(" + Cfg.load(this).on + ")", null);
    }

    /** Warna bar sistem ikut tema. */
    private void paint(int color, boolean light) {
        root.setBackgroundColor(color);
        getWindow().setStatusBarColor(color);
        getWindow().setNavigationBarColor(color);
        int f = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(light ? f : 0);
    }

    private java.io.File bgFile() { return new java.io.File(getFilesDir(), "bg.jpg"); }

    /** Kecilkan gambar pilihan dan simpan salinannya dalam app. */
    private void saveBg(Uri u) {
        new Thread(() -> {
            boolean ok = false;
            try {
                Bitmap b;
                if (Build.VERSION.SDK_INT >= 28) {
                    b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), u), (d, info, src) -> {
                        d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                        float s = Math.min(1, 1600f / Math.max(w, h));
                        d.setTargetSize(Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)));
                    });
                } else {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    try (java.io.InputStream in = getContentResolver().openInputStream(u)) { BitmapFactory.decodeStream(in, null, o); }
                    o.inSampleSize = Math.max(1, Integer.highestOneBit(Math.max(1, Math.max(o.outWidth, o.outHeight) / 1600)));
                    o.inJustDecodeBounds = false;
                    try (java.io.InputStream in = getContentResolver().openInputStream(u)) { b = BitmapFactory.decodeStream(in, null, o); }
                }
                if (b != null) {
                    java.io.File tmp = new java.io.File(getFilesDir(), "bg.tmp");
                    try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) { ok = b.compress(Bitmap.CompressFormat.JPEG, 84, out); }
                    ok = ok && tmp.renameTo(bgFile());
                }
            } catch (java.io.IOException | RuntimeException | OutOfMemoryError ignored) { ok = false; }
            boolean done = ok;
            main.post(() -> web.evaluateJavascript(done ? "bgChanged()" : "bgError()", null));
        }).start();
    }

    private String bg() {
        java.io.File f = bgFile();
        if (!f.exists()) return "";
        try { return "data:image/jpeg;base64," + Base64.encodeToString(java.nio.file.Files.readAllBytes(f.toPath()), Base64.NO_WRAP); }
        catch (java.io.IOException e) { return ""; }
    }

    private boolean mic() { return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }

    private void ask(String what) {
        if (what.equals("mic")) { if (!mic()) requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 2); return; }
        try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); } catch (RuntimeException e) { appSettings(); }
    }

    private void appSettings() { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null))); }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (code != 2 || r.length == 0) return;
        if (mic()) levels.start();
        else if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) appSettings();
    }

    /** App yang sedang memainkan bunyi, dan sama ada EQ dikenakan padanya. */
    private String info() {
        JSONObject o = new JSONObject();
        try {
            String st = EqService.now();
            boolean global = st.equals("global") || st.equals("basic"), access = false;
            Map<String, JSONObject> apps = new LinkedHashMap<>();
            try {
                List<MediaController> list = getSystemService(MediaSessionManager.class).getActiveSessions(new ComponentName(this, MediaAccess.class));
                access = true;
                for (MediaController c : list) {
                    boolean playing = playing(c);
                    MediaMetadata md = c.getMetadata();
                    String t = md == null ? null : md.getString(MediaMetadata.METADATA_KEY_TITLE);
                    JSONObject old = apps.get(c.getPackageName());
                    if (old == null || playing && !old.getBoolean("playing")) apps.put(c.getPackageName(), app(c.getPackageName(), t, playing, global));
                }
            } catch (SecurityException ignored) { }
            boolean sound = getSystemService(AudioManager.class).isMusicActive();
            if (!access) for (String p : EqService.known.values()) if (!p.isEmpty() && !apps.containsKey(p)) apps.put(p, app(p, null, sound, global));
            boolean can = true;
            try { getPackageManager().getServiceInfo(new ComponentName(this, MediaAccess.class), 0); } catch (PackageManager.NameNotFoundException e) { can = false; }
            o.put("can", can).put("mic", mic()).put("access", access).put("sound", sound).put("apps", new JSONArray(apps.values()));
        } catch (JSONException | RuntimeException e) {
            return "{\"mic\":" + mic() + ",\"access\":false,\"sound\":false,\"apps\":[]}";
        }
        return o.toString();
    }

    private JSONObject app(String pkg, String title, boolean playing, boolean global) throws JSONException {
        String name = pkg;
        try {
            ApplicationInfo a = getPackageManager().getApplicationInfo(pkg, 0);
            name = getPackageManager().getApplicationLabel(a).toString();
        } catch (PackageManager.NameNotFoundException ignored) { }
        boolean eq = global || EqService.now().equals("sessionOn") && EqService.known.containsValue(pkg);
        return new JSONObject().put("pkg", pkg).put("name", name).put("title", title == null ? "" : title).put("playing", playing).put("eq", eq);
    }

    private static final Set<String> MUSIC = new HashSet<>(Arrays.asList("com.spotify.music", "com.google.android.youtube",
            "com.google.android.apps.youtube.music", "com.huawei.music", "com.android.mediacenter", "com.android.bbkmusic", "com.sec.android.app.music",
            "com.miui.player", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.apple.android.music", "com.tencent.ibg.joox", "org.videolan.vlc", "com.netflix.mediaclient"));

    /** Semua app yang boleh dibuka; app muzik dan video di hadapan. */
    private String launchers() {
        PackageManager pm = getPackageManager();
        Map<String, JSONObject> media = new TreeMap<>(), rest = new TreeMap<>();
        Set<String> seen = new HashSet<>();
        try {
            for (android.content.pm.ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
                ApplicationInfo a = r.activityInfo.applicationInfo;
                if (a.packageName.equals(getPackageName()) || !seen.add(a.packageName)) continue;
                boolean known = MUSIC.contains(a.packageName);
                boolean m = known || a.category == ApplicationInfo.CATEGORY_AUDIO || a.category == ApplicationInfo.CATEGORY_VIDEO;
                String name = pm.getApplicationLabel(a).toString();
                (m ? media : rest).put((known ? "0" : "1") + name.toLowerCase(Locale.ROOT) + a.packageName,
                        new JSONObject().put("pkg", a.packageName).put("name", name).put("media", m));
            }
        } catch (JSONException | RuntimeException ignored) { }
        List<JSONObject> out = new ArrayList<>(media.values());
        out.addAll(rest.values());
        return new JSONArray(out).toString();
    }

    private void toggle(String pkg) {
        try {
            MediaController pick = null;
            for (MediaController c : getSystemService(MediaSessionManager.class).getActiveSessions(new ComponentName(this, MediaAccess.class))) {
                if (!c.getPackageName().equals(pkg)) continue;
                if (pick == null || playing(c)) pick = c;
            }
            if (pick == null) return;
            if (playing(pick)) pick.getTransportControls().pause(); else pick.getTransportControls().play();
        } catch (RuntimeException ignored) { }
    }

    private static boolean playing(MediaController c) {
        PlaybackState s = c.getPlaybackState();
        return s != null && (s.getState() == PlaybackState.STATE_PLAYING || s.getState() == PlaybackState.STATE_BUFFERING);
    }

    private String icon(String pkg) {
        try {
            Drawable d = getPackageManager().getApplicationIcon(pkg);
            Bitmap b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, 128, 128);
            d.draw(new Canvas(b));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
            return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) { return ""; }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable push = () -> {
        Intent i = new Intent(this, EqService.class);
        if (!Cfg.load(this).on) { stopService(i); return; }
        try { startForegroundService(i); } catch (RuntimeException e) { EqService.status = "fail"; }
    };

    private class Bridge {
        private boolean first = true;
        @JavascriptInterface public void apply(String json) {
            // Muatan pertama tidak boleh menghidupkan semula EQ yang dimatikan dari notifikasi
            if (first) { first = false; if (Cfg.prefs(MainActivity.this).contains("cfg") && !Cfg.load(MainActivity.this).on) return; }
            Cfg.save(MainActivity.this, json);
            main.removeCallbacks(push);
            main.postDelayed(push, 60);
        }
        @JavascriptInterface public String status() { return EqService.now(); }
        @JavascriptInterface public String levels() { return levels.read(); }
        @JavascriptInterface public String info() { return MainActivity.this.info(); }
        @JavascriptInterface public String icon(String pkg) { return MainActivity.this.icon(pkg); }
        @JavascriptInterface public String auto() { return AutoEq.json(); }
        @JavascriptInterface public void accept() {
            main.post(() -> { try { startForegroundService(new Intent(MainActivity.this, EqService.class).setAction(EqService.USE)); } catch (RuntimeException ignored) { } });
        }
        @JavascriptInterface public void lang(String l) {
            boolean ms = l.equals("ms");
            if (Cfg.prefs(MainActivity.this).getBoolean("ms", false) == ms) return;
            Cfg.prefs(MainActivity.this).edit().putBoolean("ms", ms).apply();
            PlayerService.error = "";
            main.postDelayed(push, 60);   // segarkan notifikasi
        }
        @JavascriptInterface public String bg() { return MainActivity.this.bg(); }
        @JavascriptInterface public void delBg() { bgFile().delete(); }
        @JavascriptInterface public void pickBg() {
            main.post(() -> {
                try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 8); }
                catch (RuntimeException e) { web.evaluateJavascript("bgError()", null); }
            });
        }
        @JavascriptInterface public void color(String hex, boolean light) {
            int c;
            try { c = Color.parseColor(hex); } catch (RuntimeException e) { return; }
            Cfg.prefs(MainActivity.this).edit().putInt("bg", c).putBoolean("light", light).apply();
            main.post(() -> paint(c, light));
        }
        @JavascriptInterface public String speaker() {
            for (AudioDeviceInfo d : getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_OUTPUTS)) switch (d.getType()) {
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                case AudioDeviceInfo.TYPE_USB_HEADSET: case AudioDeviceInfo.TYPE_USB_DEVICE: case AudioDeviceInfo.TYPE_HDMI: case AudioDeviceInfo.TYPE_LINE_ANALOG:
                case 26: case 27: return "big";   // 26, 27: Bluetooth LE
            }
            return "phone";
        }
        @JavascriptInterface public String player() { return PlayerService.state(); }
        @JavascriptInterface public void music(String cmd, int v) { main.post(() -> MainActivity.this.music(cmd, v)); }
        @JavascriptInterface public String launchers() { return MainActivity.this.launchers(); }
        @JavascriptInterface public void toggle(String pkg) { MainActivity.this.toggle(pkg); }
        @JavascriptInterface public void open(String pkg) {
            main.post(() -> {
                main.removeCallbacks(push);
                push.run();   // hidupkan EQ dahulu, kemudian buka app
                Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
                if (i != null) try { startActivity(i); } catch (RuntimeException ignored) { }
            });
        }
        @JavascriptInterface public void ask(String what) { main.post(() -> MainActivity.this.ask(what)); }
    }
}
