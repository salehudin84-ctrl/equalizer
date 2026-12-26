package asia.myaplikasi.equalizer;

import android.content.*;

public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(i.getAction()) && Cfg.load(c).on) {
            try { c.startForegroundService(new Intent(c, EqService.class)); } catch (RuntimeException ignored) { }
        }
    }
}
