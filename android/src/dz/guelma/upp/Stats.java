package dz.guelma.upp;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

/**
 * إبلاغ إحصائيات مجهول خفيف لخادم المسؤول (server/ على نمط وجبات الجامعة):
 * معرف تثبيت عشوائي، حدث تثبيت/دخول، نسخة التطبيق، والولاية إن عرفت.
 * لا اسم ولا رقم تسجيل ولا أي معرف شخصي يرسل أبدا.
 * بلا خادم مضبوط لا يرسل شيء، واللوحة تقول ذلك صراحة.
 */
final class Stats {
    interface Done { void onDone(JSONObject result, String error); }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("upp_stats", Context.MODE_PRIVATE);
    }

    /** رابط خادم المسؤول كما ضبطه المسؤول في قسمه (HTTPS فقط). */
    static String serverUrl(Context c) {
        String u = prefs(c).getString("server_url", "");
        return u.isEmpty() ? "https://upp-admin.onrender.com" : u;
    }

    static boolean setServerUrl(Context c, String url) {
        String u = url == null ? "" : url.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (!u.isEmpty() && !u.startsWith("https://")) return false;
        prefs(c).edit().putString("server_url", u).apply();
        return true;
    }

    private static String installId(Context c) {
        String id = prefs(c).getString("install_id", "");
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString();
            prefs(c).edit().putString("install_id", id).apply();
        }
        return id;
    }

    /** عند فتح التطبيق بجلسة صالحة: تثبيت مرة لكل نسخة، ودخول مرة في اليوم. */
    static void reportAsync(Context c) {
        final Context app = c.getApplicationContext();
        if (serverUrl(app).isEmpty()) return;
        new Thread(() -> {
            SharedPreferences p = prefs(app);
            int code = Updater.installedCode(app);
            if (p.getInt("install_sent_code", 0) != code) {
                if (send(app, "install")) p.edit()
                        .putInt("install_sent_code", code).apply();
            }
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                    .format(new Date());
            if (!today.equals(p.getString("login_sent_day", ""))) {
                if (send(app, "login")) p.edit()
                        .putString("login_sent_day", today).apply();
            }
        }).start();
    }

    private static boolean send(Context c, String event) {
        try {
            JSONObject body = new JSONObject();
            body.put("installId", installId(c));
            body.put("event", event);
            body.put("version", Updater.installedName(c));
            body.put("versionCode", Updater.installedCode(c));
            String wilaya = Meals.wilaya(c);
            if (!wilaya.isEmpty()) body.put("wilaya", wilaya);
            JSONObject r = request(c, "POST", "/api/events", body, null);
            return r != null && r.optBoolean("ok", false);
        } catch (Exception e) { return false; }
    }

    /** إحصائيات اللوحة من الخادم، بكلمة مرور المسؤول في الترويسة. */
    static void fetchStats(Context c, Done done) {
        call(c, "GET", "/api/admin/stats", null, done);
    }

    /** نشر إعلان شريط من قسم المسؤول (يخزن في الخادم ويدفع FCM إن ربط). */
    static void publishAnnouncement(Context c, String title, String body,
                                    Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("title", title);
            b.put("body", body);
            b.put("clientId", java.util.UUID.randomUUID().toString());
            call(c, "POST", "/api/admin/announcements", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /** إرسال إشعار من قسم المسؤول عبر الخادم (FCM إن ربط، وإلا يسجل فقط). */
    static void sendNotification(Context c, String title, String body,
                                 Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("title", title);
            b.put("body", body);
            b.put("clientId", java.util.UUID.randomUUID().toString());
            call(c, "POST", "/api/admin/notifications", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /**
     * مطالبة مرة واحدة: تثبيت كلمة مرور المسؤول على الخادم بهاش في Neon.
     * كلمة المرور فقط، بلا أي سر مضمن في APK.
     */
    static void claimAdmin(Context c, Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("password", Admin.sessionPassword());
            call(c, "POST", "/api/admin/claim", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /** تغيير كلمة مرور المسؤول على الخادم بعد إثبات الحالية. */
    static void changeAdminPassword(Context c, String next, Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("password", next);
            call(c, "POST", "/api/admin/password", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /** إشعارات المسؤول من الخادم: تصل داخل التطبيق ولو غاب FCM. */
    static void fetchNotifications(Context c, Done done) {
        call(c, "GET", "/api/notifications", null, done);
    }

    /** رسالة دعم من الطالب تصل لقسم المسؤول عبر الخادم. */
    static void sendSupport(Context c, String text, Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("installId", installId(c));
            b.put("text", text);
            call(c, "POST", "/api/support", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /** رسائل الدعم الواردة للمسؤول من الخادم. */
    static void fetchSupport(Context c, Done done) {
        call(c, "GET", "/api/admin/support", null, done);
    }

    /** إعلانات الخادم لشريط الرئيسية (تكمل announcements.json من القناة). */
    static void fetchAnnouncements(Context c, Done done) {
        call(c, "GET", "/api/announcements", null, done);
    }

    private static void call(Context c, String method, String path,
                             JSONObject body, Done done) {
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            JSONObject r = request(app, method, path, body,
                    Admin.sessionPassword());
            String error = r == null ? "unreachable"
                    : (r.optBoolean("ok", false) ? null
                            : r.optString("error", "error"));
            if (c instanceof android.app.Activity)
                ((android.app.Activity) c).runOnUiThread(
                        () -> done.onDone(r, error));
            else done.onDone(r, error);
        }).start();
    }

    private static JSONObject request(Context c, String method, String path,
                                      JSONObject body, String adminPassword) {
        String base = serverUrl(c);
        if (base.isEmpty()) return null;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(base + path).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(false);
            if (adminPassword != null && !adminPassword.isEmpty())
                conn.setRequestProperty("X-Admin-Password", adminPassword);
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type",
                        "application/json; charset=utf-8");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes("UTF-8"));
                }
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            if (in == null) return null;
            java.io.ByteArrayOutputStream bos =
                    new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > 512 * 1024) return null;
            }
            return new JSONObject(bos.toString("UTF-8"));
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** قائمة إعلانات الخادم كـJSONArray لشريط الرئيسية، أو فارغة. */
    static JSONArray announcementsOf(JSONObject r) {
        if (r == null) return new JSONArray();
        JSONArray a = r.optJSONArray("announcements");
        return a == null ? new JSONArray() : a;
    }
}
