package dz.guelma.upp;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** زر «إغلاق» في إشعار المسؤول (الشكل 4): يلغي الإشعار من الدرج. */
public final class NotifyReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent it) {
        if (!Notify.ACTION_DISMISS.equals(it.getAction())) return;
        NotificationManager nm =
                c.getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(it.getIntExtra("notif_id", 0));
    }
}
