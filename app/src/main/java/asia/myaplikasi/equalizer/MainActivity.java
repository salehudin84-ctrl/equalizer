package asia.myaplikasi.equalizer;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.FrameLayout;

public class MainActivity extends Activity {
    private WebView web;
    private boolean ready;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        web.setBackgroundColor(0xFF241038);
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
        root.setBackgroundColor(0xFF241038);
        root.addView(web);
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener((v, w) -> {
            Insets i = w.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        web.loadUrl("file:///android_asset/index.html");
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    @Override protected void onResume() { super.onResume(); web.onResume(); sync(); }
    @Override protected void onPause() { web.evaluateJavascript("document.getElementById('au').pause()", null); web.onPause(); super.onPause(); }
    @Override protected void onDestroy() { web.destroy(); super.onDestroy(); }

    /** EQ mungkin dimatikan dari notifikasi semasa skrin ini ditutup. */
    private void sync() {
        if (ready && Cfg.prefs(this).contains("cfg")) web.evaluateJavascript("window.syncOn&&syncOn(" + Cfg.load(this).on + ")", null);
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
        @JavascriptInterface public String status() { return EqService.status; }
    }
}
