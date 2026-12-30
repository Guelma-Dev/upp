package dz.guelma.upp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * مستقبل منبهات الحجز التلقائي: الجولة تجري في الخلفية، والمنبه
 * القادم يسلّح قبلها حتى لا تموت السلسلة إن قتلت العملية وسطها.
 * الإقلاع/تحديث التطبيق يعيدان التسليح برك.
 */
public final class MealAutoReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent it) {
        String action = it.getAction() == null ? "" : it.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            MealAuto.schedule(c);
            return;
        }
        if (!MealAuto.ACTION_RUN.equals(action)
                && !MealAuto.ACTION_RETRY.equals(action)) return;
        MealAuto.schedule(c);
        final Context app = c.getApplicationContext();
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                MealAuto.run(app, false);
            } finally {
                pending.finish();
            }
        }).start();
    }
}
