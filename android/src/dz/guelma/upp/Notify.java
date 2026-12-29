package dz.guelma.upp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

/**
 * إشعارات محلية بلا Firebase: تنبيهات جامعتي الجديدة بعد كل جلب،
 * مع شارة العدد داخل التطبيق. الجديد يعرف بمقارنة مفاتيح التنبيهات بالمشاهدة.
 */
final class Notify {
    private static final String CHANNEL = "upp_notifs";

    static final String CH_ANN = "announcements";

    static final String ACTION_DISMISS = "dz.guelma.upp.NOTIF_DISMISS";

    static void ensureChannel(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,
                    "تنبيهات PMS", NotificationManager.IMPORTANCE_DEFAULT));
        if (nm.getNotificationChannel(CH_ANN) == null)
            nm.createNotificationChannel(new NotificationChannel(CH_ANN,
                    "الإعلانات", NotificationManager.IMPORTANCE_DEFAULT));
    }

    /**
     * عرض إشعار مسؤول مرة واحدة فقط بمعرفه الثابت (srv-N/ann-N):
     * FCM وجلب الخادم مساران لنفس الإشعار، فأيهما وصل أولا يعرض
     * والثاني يسكت. يرجع true إن عرض فعلا الآن.
     */
    static synchronized boolean showPushOnce(Context c, String key,
                                             String title, String body) {
        if (key != null && !key.isEmpty()) {
            SharedPreferences p = c.getSharedPreferences(
                    "upp_notify", Context.MODE_PRIVATE);
            Set<String> shown = new HashSet<>(
                    p.getStringSet("srv_shown", new HashSet<>()));
            if (shown.contains(key)) return false;
            shown.add(key);
            // commit لا apply: العلامة لازم تثبت قبل أي مسار ثان.
            p.edit().putStringSet("srv_shown", shown).commit();
        }
        showPush(c, title, body, key);
        return true;
    }

    /** إشعار FCM وارد من المسؤول. */
    static void showPush(Context c, String title, String body) {
        showPush(c, title, body, "");
    }

    private static void showPush(Context c, String title, String body,
                                 String key) {
        boolean on = c.getSharedPreferences("upp_settings", Context.MODE_PRIVATE)
                .getBoolean("notifications", true);
        if (!on) return;
        ensureChannel(c);
        String shownTitle = title.isEmpty() ? "بوابة الطالب" : title;
        // معرف ثابت من مفتاح الإشعار: أي عرض مكرر يستبدل نفسه
        // بدل ما يتراكم إشعارا ثانيا في الدرج.
        int id = key == null || key.isEmpty()
                ? (int) (System.currentTimeMillis() & 0xffff)
                : 100000 + (key.hashCode() & 0x3fffff);
        Intent open = new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, id, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent dismiss = new Intent(c, NotifyReceiver.class)
                .setAction(ACTION_DISMISS)
                .setData(Uri.parse("upp://notif/dismiss/" + id))
                .putExtra("notif_id", id);
        PendingIntent dismissPi = PendingIntent.getBroadcast(c, id, dismiss,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        // الشكل 4 «البطاقة الكبيرة» باعتماد محمد: غير الموسع عنوان ونص
        // مقصوص، والموسع النص ولوحة سوداء/بنية بشعار التطبيق،
        // مع زري قراءة الإعلان وإغلاق. هذا أقصى ما يسمح به أندرويد.
        RemoteViews small = new RemoteViews(c.getPackageName(),
                R.layout.notif_admin);
        small.setTextViewText(R.id.notif_admin_title, shownTitle);
        small.setTextViewText(R.id.notif_admin_body, body);
        RemoteViews big = new RemoteViews(c.getPackageName(),
                R.layout.notif_admin_big);
        big.setTextViewText(R.id.notif_admin_title, shownTitle);
        big.setTextViewText(R.id.notif_admin_body, body);
        String readLabel = key != null && key.startsWith("sup-")
                ? "فتح الرد" : "قراءة الإعلان";
        Notification n = new Notification.Builder(c, CH_ANN)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(shownTitle)
                .setContentText(body)
                .setStyle(new Notification.DecoratedCustomViewStyle())
                .setCustomContentView(small)
                .setCustomBigContentView(big)
                .setContentIntent(pi)
                .addAction(new Notification.Action.Builder(
                        R.drawable.ic_notif, readLabel, pi).build())
                .addAction(new Notification.Action.Builder(
                        R.drawable.ic_notif, "إغلاق", dismissPi).build())
                .setAutoCancel(true)
                .build();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(id, n);
    }

    /** إشعارات خادم المسؤول: الجديد منها إشعار محلي وشارة، ولو غاب FCM. */
    static void scanServer(Context c, JSONArray rows) {
        if (rows == null) return;
        SharedPreferences p = c.getSharedPreferences(
                "upp_notify", Context.MODE_PRIVATE);
        Set<String> seen = new HashSet<>(
                p.getStringSet("srv_seen", new HashSet<>()));
        boolean first = !p.getBoolean("srv_seeded", false);
        int fresh = 0;
        for (int i = rows.length() - 1; i >= 0; i--) {
            JSONObject o = rows.optJSONObject(i);
            if (o == null) continue;
            String key = "srv-" + o.optLong("id");
            if (seen.contains(key)) continue;
            seen.add(key);
            if (!first && showPushOnce(c, key,
                    o.optString("title"), o.optString("body"))) {
                fresh++;
            }
        }
        p.edit().putStringSet("srv_seen", seen)
                .putBoolean("srv_seeded", true)
                .putInt("srv_unseen", p.getInt("srv_unseen", 0) + fresh)
                .apply();
    }

    static int serverUnseen(Context c) {
        return c.getSharedPreferences("upp_notify", Context.MODE_PRIVATE)
                .getInt("srv_unseen", 0);
    }

    static void clearServerUnseen(Context c) {
        c.getSharedPreferences("upp_notify", Context.MODE_PRIVATE)
                .edit().putInt("srv_unseen", 0).apply();
    }

    /** بعد جلب PMS: إشعار محلي لكل تنبيه جديد لم يشاهد من قبل. */
    static void scanPms(Context c) {
        boolean on = c.getSharedPreferences("upp_settings", Context.MODE_PRIVATE)
                .getBoolean("notifications", true);
        JSONArray rows = Campus.pmsRows(c, "get_all_notifications");
        SharedPreferences p = c.getSharedPreferences("upp_notify", Context.MODE_PRIVATE);
        Set<String> seen = new HashSet<>(p.getStringSet("seen", new HashSet<>()));
        boolean first = !p.getBoolean("seeded", false);
        int fresh = 0;
        String freshTitle = "";
        for (int i = 0; i < rows.length(); i++) {
            JSONObject o = rows.optJSONObject(i);
            if (o == null) continue;
            String key = keyOf(o);
            if (key.isEmpty() || seen.contains(key)) continue;
            seen.add(key);
            if (!first) {
                fresh++;
                if (freshTitle.isEmpty())
                    freshTitle = Store.pick(o, "titleAr", "titre", "title", "sujet");
            }
        }
        p.edit().putStringSet("seen", seen).putBoolean("seeded", true).apply();
        if (!on || fresh == 0) return;
        ensureChannel(c);
        Intent open = new Intent(c, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(c, 7, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(fresh == 1 && !freshTitle.isEmpty()
                        ? freshTitle : "تنبيهات جديدة في PMS")
                .setContentText(fresh == 1 ? "تنبيه جديد" : fresh + " تنبيهات جديدة")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(7001, n);
    }

    private static String keyOf(JSONObject o) {
        String id = Store.pick(o, "id", "id_notif", "notification_id");
        if (!id.isEmpty()) return "id:" + id;
        String t = Store.pick(o, "titleAr", "titre", "title");
        String d = Store.pick(o, "date", "created_at", "date_creation");
        return t.isEmpty() ? "" : t + "|" + d;
    }
}
