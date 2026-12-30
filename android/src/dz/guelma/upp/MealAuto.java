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

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * نسخة وجبات الجامعة داخل بوابة الطالب (طلب محمد 2026-12-30):
 * حجز تلقائي بنفس منطق الأصلي بلا مساس بتطبيقه ولا مستخدميه.
 * تسجيل واحد: جلسة Progres نفسها (وخزنتها عند انتهاء التوكن)،
 * لا حساب ثانٍ ولا كلمة سر ثانية. أول مرة: لا حجز أبدا حتى يختار
 * الطالب المطعم والوجبات والأيام ويحفظ (بوابة الاختيار).
 * الجولات 07:30/13:30/19:30 (+اهتزاز ثابت لكل حساب 0..20 دقيقة
 * كيما الأصلي حتى لا تضرب كل الهواتف الخادم في نفس الثانية)،
 * النافذة غدا..+3 أيام (اليوم والسابق مرفوضان من الوزارة)،
 * الإلغاء اليدوي يحترم (skip) ولا يعاد حجزه إلا بتغيير الاختيار
 * أو «تحديث الحجز الآن»، «إيقاف الكل» يوقف الجولات ويبقي الاختيار.
 * الحالة لكل حساب بمفتاح مهشم: حساب ثانٍ يبدأ من أول مرة نظيفا.
 */
final class MealAuto {
    static final String ACTION_RUN = "dz.guelma.upp.MEAL_AUTO_RUN";
    static final String ACTION_RETRY = "dz.guelma.upp.MEAL_AUTO_RETRY";
    private static final String PREFS = "upp_meals_auto";
    private static final String CHANNEL = "meal_booking";
    private static final int REQ = 3101;
    private static final int REQ_RETRY = 3102;
    private static final int NOTIF_ID = 3103;
    private static final int[][] SLOTS = {{7, 30}, {13, 30}, {19, 30}};
    private static final long[] RETRY_MIN = {5, 10, 20, 40, 60};
    private static final Object LOCK = new Object();

    private MealAuto() { }

    // ===== حالة لكل حساب =====
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String p(Context c) {
        return "a_" + Crypto.sha256Hex(Session.uuid(c)) + "_";
    }

    static boolean confirmed(Context c) {
        return !Session.uuid(c).isEmpty()
                && prefs(c).getBoolean(p(c) + "confirmed", false);
    }

    static boolean enabled(Context c) {
        return prefs(c).getBoolean(p(c) + "enabled", true);
    }

    static boolean paused(Context c) {
        return prefs(c).getBoolean(p(c) + "paused", false);
    }

    static boolean active(Context c) {
        return Session.hasAccount(c) && confirmed(c) && enabled(c) && !paused(c);
    }

    static String depotId(Context c) {
        return prefs(c).getString(p(c) + "depot", "");
    }

    /** اختيار يوم×وجبة؛ قبل أول حفظ الافتراضي الكل مختار للعرض برك. */
    static boolean wanted(Context c, int dow, int meal) {
        return prefs(c).getBoolean(p(c) + "m_" + dow + "_" + meal, true);
    }

    static String lastResult(Context c) {
        return prefs(c).getString(p(c) + "last_result", "");
    }

    static long lastRunAt(Context c) {
        return prefs(c).getLong(p(c) + "last_run", 0);
    }

    static long nextRunAt(Context c) {
        return prefs(c).getLong(p(c) + "next_run", 0);
    }

    /**
     * حفظ الاختيار (أول مرة أو تعديل): يفتح البوابة، يثبت المطعم،
     * ويمسح إلغاءات يدوية قديمة فتغيير الاختيار يعيد الحجز كيما
     * الأصلي. commit واحد حتى لا يتقطع الحفظ بموت العملية.
     */
    static boolean save(Context c, String depotId, boolean[][] wanted) {
        if (Session.uuid(c).isEmpty() || depotId == null
                || depotId.trim().isEmpty()) return false;
        SharedPreferences.Editor e = prefs(c).edit();
        String p = p(c);
        for (int dow = 1; dow <= 7; dow++)
            for (int m = 1; m <= 3; m++)
                e.putBoolean(p + "m_" + dow + "_" + m, wanted[dow][m]);
        e.putString(p + "depot", depotId.trim());
        e.putBoolean(p + "confirmed", true);
        // أول حفظ يفعّل، وتعديل لاحق لا يلغي إيقافا مقصودا
        if (!confirmed(c)) e.putBoolean(p + "enabled", true);
        e.remove(p + "skips");
        e.putInt(p + "retries", 0);
        boolean ok = e.commit();
        if (ok) schedule(c);
        return ok;
    }

    static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean(p(c) + "enabled", on).apply();
        schedule(c);
    }

    static void setPaused(Context c, boolean on) {
        prefs(c).edit().putBoolean(p(c) + "paused", on).apply();
        schedule(c);
    }

    /** إلغاء يدوي: الجولات التلقائية تحترمه ولا تعيد حجزه. */
    static void noteManualCancel(Context c, String date, int meal) {
        if (date == null || meal < 1 || meal > 3) return;
        synchronized (LOCK) {
            Set<String> skips = skips(c);
            skips.add(date + "|" + meal);
            // تنظيف الماضي حتى لا تكبر المجموعة بلا حد
            String today = Meals.datePlus(0);
            skips.removeIf(k -> k.substring(0, Math.min(10, k.length()))
                    .compareTo(today) < 0);
            prefs(c).edit().putStringSet(p(c) + "skips", skips).apply();
        }
    }

    private static Set<String> skips(Context c) {
        Set<String> s = prefs(c).getStringSet(p(c) + "skips", null);
        return s == null ? new LinkedHashSet<>() : new LinkedHashSet<>(s);
    }

    // ===== الجدولة =====
    /** اهتزاز ثابت من بصمة الحساب: 0..20 دقيقة، لا ينحرف عند إعادة التسليح. */
    private static long jitterMs(Context c, int slotMinute) {
        long h = Crypto.sha256Hex(Session.uuid(c) + ":" + slotMinute).hashCode();
        return Math.floorMod(h, 21) * 60000L;
    }

    private static long nextSlot(Context c, long now) {
        long best = Long.MAX_VALUE;
        for (int[] s : SLOTS) {
            int minute = s[0] * 60 + s[1];
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.HOUR_OF_DAY, s[0]);
            cal.set(Calendar.MINUTE, s[1]);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            long at = cal.getTimeInMillis() + jitterMs(c, minute);
            if (at <= now) at += 24L * 3600 * 1000;
            if (at < best) best = at;
        }
        return best;
    }

    private static PendingIntent pending(Context c, int req, String action) {
        Intent it = new Intent(c, MealAutoReceiver.class)
                .setAction(action)
                .setData(Uri.parse("upp://meal-auto/" + req));
        return PendingIntent.getBroadcast(c, req, it,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void setAlarm(Context c, long at, int req, String action) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        PendingIntent pi = pending(c, req, action);
        boolean exact = android.os.Build.VERSION.SDK_INT < 31
                || am.canScheduleExactAlarms();
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
    }

    private static void cancelAlarm(Context c, int req, String action) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(pending(c, req, action));
    }

    /** تسليح الجولة القادمة إن كان الحجز التلقائي فعّالا، وإلا إلغاء الكل. */
    static void schedule(Context c) {
        if (!active(c)) {
            cancelAlarm(c, REQ, ACTION_RUN);
            cancelAlarm(c, REQ_RETRY, ACTION_RETRY);
            prefs(c).edit().remove(p(c) + "next_run").apply();
            return;
        }
        long at = nextSlot(c, System.currentTimeMillis());
        setAlarm(c, at, REQ, ACTION_RUN);
        prefs(c).edit().putLong(p(c) + "next_run", at).apply();
    }

    /** عند الخروج: لا منبه يطلق على حساب خرج صاحبه. */
    static void onLogout(Context c) {
        cancelAlarm(c, REQ, ACTION_RUN);
        cancelAlarm(c, REQ_RETRY, ACTION_RETRY);
    }

    /**
     * تعويض جولة فائتة عند فتح التطبيق: آخر موعد مرّ قبل أقل من
     * 3 ساعات ولم تجرِ جولة بعده (الهاتف كان مطفأ/التطبيق مقتولا).
     */
    static boolean missedSlot(Context c) {
        if (!active(c)) return false;
        long now = System.currentTimeMillis();
        long last = lastRunAt(c);
        for (int[] s : SLOTS) {
            int minute = s[0] * 60 + s[1];
            for (int back = 0; back <= 1; back++) {
                Calendar cal = Calendar.getInstance();
                cal.add(Calendar.DAY_OF_YEAR, -back);
                cal.set(Calendar.HOUR_OF_DAY, s[0]);
                cal.set(Calendar.MINUTE, s[1]);
                cal.set(Calendar.SECOND, 0);
                cal.set(Calendar.MILLISECOND, 0);
                long at = cal.getTimeInMillis() + jitterMs(c, minute);
                if (at <= now && now - at < 3L * 3600 * 1000 && last < at)
                    return true;
            }
        }
        return false;
    }

    // ===== الجولة =====
    static final class Result {
        final boolean ok;
        final int bookedNew;
        final String message;
        Result(boolean ok, int bookedNew, String message) {
            this.ok = ok;
            this.bookedNew = bookedNew;
            this.message = message;
        }
    }

    /**
     * جولة حجز واحدة (خلفية فقط). manualUpdate = «تحديث الحجز الآن»
     * أو حفظ اختيار: تتجاهل الإلغاءات اليدوية هذه الجولة وتمسحها
     * عند النجاح الكامل برك، فالفشل يبقي احترام الإلغاء.
     */
    static Result run(Context c, boolean manualUpdate) {
        synchronized (LOCK) {
            Result r = runLocked(c, manualUpdate);
            prefs(c).edit()
                    .putLong(p(c) + "last_run", System.currentTimeMillis())
                    .putString(p(c) + "last_result", r.message)
                    .apply();
            if (r.ok) {
                prefs(c).edit().putInt(p(c) + "retries", 0).apply();
                cancelAlarm(c, REQ_RETRY, ACTION_RETRY);
                if (r.bookedNew > 0) notify(c, r.message);
            } else if (active(c)) {
                int retries = prefs(c).getInt(p(c) + "retries", 0);
                if (retries < RETRY_MIN.length) {
                    prefs(c).edit().putInt(p(c) + "retries", retries + 1).apply();
                    setAlarm(c, System.currentTimeMillis()
                            + RETRY_MIN[retries] * 60000L, REQ_RETRY, ACTION_RETRY);
                }
                notifyFailure(c, r.message, manualUpdate);
            }
            schedule(c);
            return r;
        }
    }

    private static Result runLocked(Context c, boolean manualUpdate) {
        if (!Session.hasAccount(c))
            return new Result(false, 0, "سجل الدخول ليبدأ الحجز");
        if (!confirmed(c))
            return new Result(false, 0,
                    "اختر مطعمك ووجباتك وأيامك واحفظ ليبدأ الحجز");
        if (!enabled(c))
            return new Result(false, 0, "الحجز التلقائي متوقف");
        if (paused(c))
            return new Result(false, 0, "الحجز موقوف — فعّله من قسم الوجبات");
        // تسجيل واحد: توكن منتهٍ يجدد من خزنة «تذكرني» بلا طلب كلمة سر
        if (!Session.valid(c)) Net.relogin(c);
        if (Session.token(c).isEmpty())
            return new Result(false, 0, "انتهت الجلسة، سجل الدخول من جديد");

        Meals.refresh(c);
        JSONArray depots = Meals.depots(c);
        JSONObject depot = null;
        String wantId = depotId(c);
        for (int i = 0; i < depots.length(); i++) {
            JSONObject d = depots.optJSONObject(i);
            if (d != null && wantId.equals(Store.pick(d, "id"))) { depot = d; break; }
        }
        if (depot == null) {
            String err = Meals.lastError(c);
            if ("session".equals(err))
                return new Result(false, 0,
                        "انتهت جلسة الوجبات، سجل الخروج وادخل من جديد");
            if (!err.isEmpty() || depots.length() == 0)
                return new Result(false, 0,
                        "تعذر الاتصال بخدمة الوجبات، ستعاد المحاولة");
            return new Result(false, 0,
                    "المطعم المختار لم يعد متاحا — اختر مطعما آخر واحفظ");
        }

        // المحجوز فعلا من حجوزاتي الحية (أي مطعم: المحجوزة لا تحجز ثانية)
        Set<String> booked = new LinkedHashSet<>();
        JSONArray res = Meals.reservations(c);
        for (int i = 0; i < res.length(); i++) {
            JSONObject o = res.optJSONObject(i);
            if (o == null) continue;
            int meal = Meals.reservationMealId(o);
            if (meal > 0) booked.add(o.optString("date_reserve") + "|" + meal);
        }
        Set<String> skips = manualUpdate ? new LinkedHashSet<>() : skips(c);

        Set<String> wanted = new LinkedHashSet<>();
        for (int ahead = 1; ahead <= 3; ahead++) {
            Calendar cal = Calendar.getInstance();
            cal.add(Calendar.DAY_OF_YEAR, ahead);
            int dow = cal.get(Calendar.DAY_OF_WEEK);
            String date = Meals.datePlus(ahead);
            for (int meal = 1; meal <= 3; meal++) {
                if (!wanted(c, dow, meal)) continue;
                if (!Meals.serves(depot, meal)) continue;
                String k = date + "|" + meal;
                if (booked.contains(k) || skips.contains(k)) continue;
                wanted.add(k);
            }
        }
        if (wanted.isEmpty()) {
            if (manualUpdate) clearSkips(c);
            return new Result(true, 0,
                    "النافذة مكتملة — كل وجبات الأيام الثلاثة محجوزة");
        }
        // إعادة فحص البوابات قبل الحجز مباشرة: إيقاف/خروج أثناء الجلب يوقف الجديد
        if (!active(c))
            return new Result(false, 0, "الحجز موقوف — فعّله من قسم الوجبات");
        Meals.Outcome out = Meals.reserve(c, wantId, wanted);
        if (out.confirmed >= out.wanted && out.wanted > 0) {
            if (manualUpdate) clearSkips(c);
            return new Result(true, out.confirmed,
                    "اكتملت النافذة — حجزت " + out.confirmed + " وجبة جديدة");
        }
        int gaps = out.wanted - out.confirmed;
        String msg = "بقيت " + gaps + " وجبة غير محجوزة"
                + (out.message.isEmpty() ? "" : " — " + out.message)
                + " — ستعاد المحاولة";
        return new Result(false, out.confirmed, msg);
    }

    private static void clearSkips(Context c) {
        prefs(c).edit().remove(p(c) + "skips").apply();
    }

    // ===== إشعار النتيجة =====
    private static boolean notificationsOn(Context c) {
        return c.getSharedPreferences("upp_settings", Context.MODE_PRIVATE)
                .getBoolean("notifications", true);
    }

    private static void notify(Context c, String message) {
        if (!notificationsOn(c)) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,
                    "حجز الوجبات", NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, NOTIF_ID, open,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("حجز الوجبات")
                .setContentText(message)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        nm.notify(NOTIF_ID, n);
    }

    /** فشل: إشعار واحد كل 6 ساعات كحد أقصى، واليدوي يبلغ دائما. */
    private static void notifyFailure(Context c, String message, boolean force) {
        long now = System.currentTimeMillis();
        long last = prefs(c).getLong(p(c) + "fail_notified", 0);
        if (!force && now - last < 6L * 3600 * 1000) return;
        prefs(c).edit().putLong(p(c) + "fail_notified", now).apply();
        notify(c, message);
    }
}
