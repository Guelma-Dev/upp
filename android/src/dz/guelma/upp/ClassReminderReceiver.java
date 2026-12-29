package dz.guelma.upp;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** مستقبل منبهات تذكير الحصص وإعادة الجدولة بعد الإقلاع/التحديث. */
public final class ClassReminderReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent it) {
        String action = it.getAction() == null ? "" : it.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            ClassReminder.scheduleAll(c);
            return;
        }
        if (ClassReminder.ACTION_SNOOZE.equals(action)) {
            NotificationManager nm =
                    c.getSystemService(NotificationManager.class);
            if (nm != null) nm.cancel(it.getIntExtra("code", 0));
            ClassReminder.snooze(c, it);
            return;
        }
        ClassReminder.show(c, it);
        // جدولة الأسبوع الموالي وباقي حصص الأسبوع من جديد
        ClassReminder.scheduleAll(c);
    }
}
