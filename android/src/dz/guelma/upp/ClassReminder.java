package dz.guelma.upp;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.RemoteViews;

import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * تذكير الحصص (طلب محمد 2026-12-29، الشكل 3 «الساعة الكبيرة»):
 * إشعار قبل كل حصة بساعة من الرزنامة الفعلية (PMS لمسجله،
 * واليدوية لغيره)، مادة ومكان وساعة ونوع، بعداد دقائق.
 * المنبهات أسبوعية: بعد كل إطلاق يعاد جدولة الكل فتتولد حصة
 * الأسبوع الموالي، وعند الإقلاع وبعد تحديث التطبيق أيضا.
 */
final class ClassReminder {
    static final String CHANNEL = "class_reminders";
    static final String ACTION_FIRE = "dz.guelma.upp.CLASS_FIRE";
    static final String ACTION_SNOOZE = "dz.guelma.upp.CLASS_SNOOZE";
    private static final long LEAD_MS = 60L * 60L * 1000L;
    private static final int SNOOZE_OFFSET = 900000;

    static boolean enabled(Context c) {
        SharedPreferences p = c.getSharedPreferences(
                "upp_settings", Context.MODE_PRIVATE);
        return p.getBoolean("class_reminder", true)
                && p.getBoolean("notifications", true);
    }

    static void ensureChannel(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,
                    "تذكير الحصص", NotificationManager.IMPORTANCE_HIGH));
    }

    /** جدولة كل الحصص القادمة، وإلغاء أي منبهات سابقة أولا. */
    static synchronized void scheduleAll(Context c) {
        cancelAll(c);
        if (!enabled(c)) return;
        ensureChannel(c);
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        List<Schedule.Seance> all = Schedule.effective(c);
        Set<String> seen = new HashSet<>();
        Set<String> codes = new HashSet<>();
        long now = System.currentTimeMillis();
        for (Schedule.Seance se : all) {
            if (se.dayIdx < 0 || se.module.isEmpty()) continue;
            int[] hm = parseTime(se.time);
            if (hm == null) continue;
            String key = se.dayIdx + "|" + se.time + "|" + se.module
                    + "|" + se.salle;
            if (!seen.add(key)) continue;
            long start = nextStart(se.dayIdx, hm[0], hm[1], now);
            long fire = start - LEAD_MS;
            int code = 200000 + (key.hashCode() & 0x3fffff);
            Intent it = fireIntent(c, code, se, start);
            PendingIntent pi = PendingIntent.getBroadcast(c, code, it,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            setAlarm(am, fire, pi);
            codes.add(String.valueOf(code));
        }
        c.getSharedPreferences("upp_notify", Context.MODE_PRIVATE).edit()
                .putStringSet("class_alarm_codes", codes).apply();
    }

    static synchronized void cancelAll(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        SharedPreferences p = c.getSharedPreferences(
                "upp_notify", Context.MODE_PRIVATE);
        Set<String> codes = p.getStringSet("class_alarm_codes",
                new HashSet<>());
        if (am != null) for (String s : codes) {
            try {
                int code = Integer.parseInt(s);
                Intent it = new Intent(c, ClassReminderReceiver.class)
                        .setAction(ACTION_FIRE)
                        .setData(Uri.parse("upp://class/" + code));
                PendingIntent pi = PendingIntent.getBroadcast(c, code, it,
                        PendingIntent.FLAG_NO_CREATE
                                | PendingIntent.FLAG_IMMUTABLE);
                if (pi != null) { am.cancel(pi); pi.cancel(); }
            } catch (Exception ignored) { }
        }
        p.edit().putStringSet("class_alarm_codes", new HashSet<>()).apply();
    }

    /** تأجيل التذكير ١٠ دقائق من زر الإشعار نفسه. */
    static void snooze(Context c, Intent src) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        int code = src.getIntExtra("code", 0) + SNOOZE_OFFSET;
        Intent it = new Intent(src);
        it.setClass(c, ClassReminderReceiver.class);
        it.setAction(ACTION_FIRE);
        it.setData(Uri.parse("upp://class/" + code));
        PendingIntent pi = PendingIntent.getBroadcast(c, code, it,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        setAlarm(am, System.currentTimeMillis() + 10L * 60L * 1000L, pi);
    }

    private static void setAlarm(AlarmManager am, long at, PendingIntent pi) {
        boolean exact = android.os.Build.VERSION.SDK_INT < 31
                || am.canScheduleExactAlarms();
        if (exact) am.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, at, pi);
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
    }

    private static Intent fireIntent(Context c, int code,
                                     Schedule.Seance se, long start) {
        Intent it = new Intent(c, ClassReminderReceiver.class)
                .setAction(ACTION_FIRE)
                .setData(Uri.parse("upp://class/" + code));
        it.putExtra("code", code);
        it.putExtra("module", se.module);
        it.putExtra("salle", se.salle);
        it.putExtra("type", se.type.isEmpty() ? "محاضرة" : se.type);
        it.putExtra("time", se.time);
        it.putExtra("end", se.end);
        it.putExtra("start", start);
        return it;
    }

    /** أقرب بداية حصة أسبوعية يكون تذكيرها (قبل ساعة) في المستقبل. */
    private static long nextStart(int dayIdx, int hour, int minute, long now) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        int today = cal.get(Calendar.DAY_OF_WEEK) - 1; // الأحد=0
        int ahead = (dayIdx - today + 7) % 7;
        cal.add(Calendar.DAY_OF_YEAR, ahead);
        while (cal.getTimeInMillis() - LEAD_MS <= now)
            cal.add(Calendar.DAY_OF_YEAR, 7);
        return cal.getTimeInMillis();
    }

    private static int[] parseTime(String t) {
        if (t == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d{1,2})[:hH](\\d{2})").matcher(t);
        if (!m.find()) return null;
        int h = Integer.parseInt(m.group(1));
        int min = Integer.parseInt(m.group(2));
        return h <= 23 && min <= 59 ? new int[]{h, min} : null;
    }

    // ===== عرض الإشعار بالشكل 3: ساعة كبيرة وعداد دقائق =====
    static void show(Context c, Intent it) {
        if (!enabled(c)) return;
        ensureChannel(c);
        String module = it.getStringExtra("module");
        String salle = it.getStringExtra("salle");
        String type = it.getStringExtra("type");
        String time = it.getStringExtra("time");
        String end = it.getStringExtra("end");
        long start = it.getLongExtra("start", 0);
        int code = it.getIntExtra("code", 0);
        if (module == null) module = "الحصة القادمة";
        if (salle == null) salle = "";
        if (type == null || type.isEmpty()) type = "محاضرة";
        if (time == null) time = "";
        if (end == null) end = "";

        long mins = start > 0
                ? Math.round((start - System.currentTimeMillis()) / 60000.0)
                : 60;
        String chip = mins <= 0 ? "تبدأ الآن"
                : mins == 1 ? "بعد دقيقة"
                : mins == 2 ? "بعد دقيقتين"
                : "بعد " + arabicDigits(String.valueOf(mins)) + " دقيقة";
        String note = type + (salle.isEmpty() ? "" : " · " + salle);
        String noteBig = note + (end.isEmpty() ? "" : " · تنتهي " + end);

        RemoteViews small = new RemoteViews(c.getPackageName(),
                R.layout.notif_class);
        small.setTextViewText(R.id.notif_time, time);
        small.setTextViewText(R.id.notif_chip, chip);
        small.setTextViewText(R.id.notif_module, module);
        small.setTextViewText(R.id.notif_note, note);
        RemoteViews big = new RemoteViews(c.getPackageName(),
                R.layout.notif_class_big);
        big.setTextViewText(R.id.notif_time, time);
        big.setTextViewText(R.id.notif_chip, chip);
        big.setTextViewText(R.id.notif_module, module);
        big.setTextViewText(R.id.notif_note, noteBig);

        Intent open = new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(c, code, open,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Intent snoozeIt = new Intent(it);
        snoozeIt.setClass(c, ClassReminderReceiver.class);
        snoozeIt.setAction(ACTION_SNOOZE);
        snoozeIt.setData(Uri.parse("upp://class/snooze/" + code));
        PendingIntent snoozePi = PendingIntent.getBroadcast(c,
                code + SNOOZE_OFFSET, snoozeIt,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);

        String body = type + " " + module + " " + chip
                + (salle.isEmpty() ? "" : " في " + salle)
                + (time.isEmpty() ? "" : "، " + time
                        + (end.isEmpty() ? "" : "–" + end));
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(module)
                .setContentText(body)
                .setStyle(new Notification.DecoratedCustomViewStyle())
                .setCustomContentView(small)
                .setCustomBigContentView(big)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(
                        R.drawable.ic_notif, "عرض الرزنامة", openPi).build())
                .addAction(new Notification.Action.Builder(
                        R.drawable.ic_notif, "ذكّرني بعد ١٠ دقائق",
                        snoozePi).build())
                .setCategory(Notification.CATEGORY_REMINDER)
                .setPriority(Notification.PRIORITY_HIGH)
                .setWhen(start > 0 ? start - LEAD_MS
                        : System.currentTimeMillis())
                .setShowWhen(true)
                .setAutoCancel(true)
                .build();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(code, n);
    }

    private static String arabicDigits(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray())
            b.append(ch >= '0' && ch <= '9'
                    ? (char) ('٠' + (ch - '0')) : ch);
        return b.toString();
    }
}
