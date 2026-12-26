package asia.myaplikasi.equalizer;

import android.app.Activity;
import android.os.*;
import android.view.*;
import android.widget.*;

/** Skrin penuh untuk MP4. Bila ditutup, bunyinya terus berjalan di belakang. */
public class VideoActivity extends Activity implements SurfaceHolder.Callback, MediaController.MediaPlayerControl {
    private FrameLayout root;
    private SurfaceView view;
    private MediaController bar;
    private final Runnable change = () -> {
        PlayerService.Track t = PlayerService.current();
        if (t == null || !t.video) finish(); else fit();
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        view = new SurfaceView(this);
        root.addView(view, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        setContentView(root);
        root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        view.getHolder().addCallback(this);
        bar = new MediaController(this);
        bar.setMediaPlayer(this);
        bar.setAnchorView(root);
        bar.setPrevNextListeners(v -> PlayerService.send(this, PlayerService.NEXT, 0), v -> PlayerService.send(this, PlayerService.PREV, 0));
        root.setOnClickListener(v -> { if (bar.isShowing()) bar.hide(); else bar.show(4000); });
        root.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> { if (r - l != or - ol || bt - t != ob - ot) root.post(this::fit); });
    }

    private void fit() {
        int vw = PlayerService.width, vh = PlayerService.height, w = root.getWidth(), h = root.getHeight();
        if (vw <= 0 || vh <= 0 || w == 0 || h == 0) return;
        float s = Math.min(w / (float) vw, h / (float) vh);
        view.setLayoutParams(new FrameLayout.LayoutParams(Math.round(vw * s), Math.round(vh * s), Gravity.CENTER));
    }

    @Override protected void onStart() { super.onStart(); PlayerService.onChange = change; change.run(); }
    @Override protected void onStop() { PlayerService.onChange = null; bar.hide(); super.onStop(); }

    @Override public void surfaceCreated(SurfaceHolder h) { PlayerService.display(h); }
    @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int t) { }
    @Override public void surfaceDestroyed(SurfaceHolder h) { PlayerService.display(null); }

    @Override public void start() { if (!PlayerService.playing()) PlayerService.send(this, PlayerService.TOGGLE, 0); }
    @Override public void pause() { if (PlayerService.playing()) PlayerService.send(this, PlayerService.TOGGLE, 0); }
    @Override public int getDuration() { return Math.max(0, PlayerService.duration()); }
    @Override public int getCurrentPosition() { return PlayerService.position(); }
    @Override public void seekTo(int p) { PlayerService.seek(p); }
    @Override public boolean isPlaying() { return PlayerService.playing(); }
    @Override public int getBufferPercentage() { return 0; }
    @Override public boolean canPause() { return true; }
    @Override public boolean canSeekBackward() { return true; }
    @Override public boolean canSeekForward() { return true; }
    @Override public int getAudioSessionId() { return PlayerService.session; }
}
