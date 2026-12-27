package dz.guelma.upp;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * قناة التحديث كيما وجبات الجامعة (docs/updates.md):
 * update.json على GitHub Pages يقود كل شيء، يولد من APK الموقع بـtools/release.py.
 * stable = update.json، trial = update-trial.json (إجباري مفروض إيقافه فيها).
 * قبول صارم: versionCode أكبر فقط، sha256 وsize إجباريان، رابط HTTPS على المضيف المثبت فقط.
 * إعلانات announcements.json من نفس القناة.
 */
final class Updater {
    static final String HOST = "guelma-dev.github.io";
    static final String BASE = "https://" + HOST + "/upp/";
    private static final long MAX_APK = 60L * 1024 * 1024;

    interface Callback {
        void onUpdate(JSONObject info, boolean mandatory);
        void onAnnouncements(JSONArray list);
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("upp_update", Context.MODE_PRIVATE);
    }

    static boolean trialChannel(Context c) {
        return prefs(c).getBoolean("trial", false);
    }

    static int installedCode(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (Exception e) { return 0; }
    }

    static String installedName(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) { return ""; }
    }

    /** فحص عند الفتح بأرضية 60 ثانية ضد الحلقات، صامت عند الفشل. */
    static void check(Activity act, Callback cb) {
        SharedPreferences p = prefs(act);
        long now = System.currentTimeMillis();
        if (now - p.getLong("last_check", 0) < 60_000) {
            emitCached(act, cb);
            return;
        }
        p.edit().putLong("last_check", now).apply();
        new Thread(() -> {
            String file = trialChannel(act) ? "update-trial.json" : "update.json";
            String body = fetch(BASE + file + "?v=" + installedCode(act));
            if (body != null) p.edit().putString("cached_update", body).apply();
            String ann = fetch(BASE + "announcements.json?v=" + installedCode(act));
            if (ann != null) p.edit().putString("cached_ann", ann).apply();
            act.runOnUiThread(() -> { if (!act.isFinishing()) emitCached(act, cb); });
        }).start();
    }

    /** فحص يدوي من الإعدادات بلا أرضية، يرجع النتيجة في خيط الواجهة. */
    static void checkNow(Activity act, Callback cb, Runnable none) {
        prefs(act).edit().putLong("last_check", 0).apply();
        new Thread(() -> {
            String file = trialChannel(act) ? "update-trial.json" : "update.json";
            String body = fetch(BASE + file + "?t=" + System.currentTimeMillis());
            if (body != null) prefs(act).edit().putString("cached_update", body).apply();
            act.runOnUiThread(() -> {
                if (act.isFinishing()) return;
                JSONObject info = valid(act, body);
                if (info != null) cb.onUpdate(info, mandatoryOf(act, info));
                else if (none != null) none.run();
            });
        }).start();
    }

    private static void emitCached(Activity act, Callback cb) {
        SharedPreferences p = prefs(act);
        JSONObject info = valid(act, p.getString("cached_update", null));
        if (info != null) cb.onUpdate(info, mandatoryOf(act, info));
        try {
            String ann = p.getString("cached_ann", null);
            if (ann != null) {
                JSONArray list = new JSONObject(ann).optJSONArray("announcements");
                if (list != null && list.length() > 0) cb.onAnnouncements(list);
            }
        } catch (Exception ignored) { }
    }

    /** تحقق صارم مغلق عند الشك، null إن أي شرط سقط. */
    static JSONObject valid(Context c, String body) {
        if (body == null) return null;
        try {
            JSONObject o = new JSONObject(body);
            int code = o.optInt("versionCode", 0);
            if (code <= installedCode(c)) return null;
            String sha = o.optString("sha256", "");
            long size = o.optLong("size", 0);
            String url = o.optString("apkUrl", "");
            if (!sha.matches("[0-9a-fA-F]{64}") || size <= 0 || size > MAX_APK) return null;
            URL u = new URL(url);
            if (!"https".equals(u.getProtocol()) || !HOST.equals(u.getHost())) return null;
            return o;
        } catch (Exception e) { return null; }
    }

    /**
     * إجباري مع مخارج أمان: فشل تنزيل/تحقق حقيقي لنفس الإصدار يفتح الإغلاق،
     * وإجباري مخزن أكثر من يوم يهبط لقابل للإغلاق. trial إجباريه مطفي دائما.
     */
    static boolean mandatoryOf(Context c, JSONObject info) {
        if (trialChannel(c) || !info.optBoolean("mandatory", false)) return false;
        SharedPreferences p = prefs(c);
        int code = info.optInt("versionCode");
        if (p.getInt("failed_code", -1) == code) return false;
        long since = p.getLong("mandatory_since_" + code, 0);
        if (since == 0) {
            p.edit().putLong("mandatory_since_" + code, System.currentTimeMillis()).apply();
            return true;
        }
        return System.currentTimeMillis() - since < 24L * 3600 * 1000;
    }

    static void markFailed(Context c, int code) {
        prefs(c).edit().putInt("failed_code", code).apply();
    }

    interface Progress {
        void onDone(File apk, String error);
        default void onProgress(long done, long total) { }
        default void onVerifying() { }
    }

    /** تنزيل + تحقق حجم وSHA-256، ثم ملف جاهز لحوار تثبيت النظام. */
    static void download(Context c, JSONObject info, Progress cb) {
        new Thread(() -> {
            File out = new File(c.getCacheDir(),
                    "update-" + info.optInt("versionCode") + ".apk");
            String error = null;
            try {
                HttpURLConnection conn = open(info.optString("apkUrl"));
                if (conn == null) throw new Exception("redirect");
                long total = info.optLong("size");
                long done = 0;
                int lastPct = -1;
                try (InputStream in = conn.getInputStream();
                     FileOutputStream fos = new FileOutputStream(out)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        done += n;
                        int pct = total > 0 ? (int) (done * 100 / total) : 0;
                        if (pct != lastPct) {
                            lastPct = pct;
                            long d = done;
                            if (c instanceof Activity)
                                ((Activity) c).runOnUiThread(() -> cb.onProgress(d, total));
                            else cb.onProgress(d, total);
                        }
                    }
                }
                if (c instanceof Activity)
                    ((Activity) c).runOnUiThread(cb::onVerifying);
                else cb.onVerifying();
                if (out.length() != total) throw new Exception("size");
                if (!sha256(out).equalsIgnoreCase(info.optString("sha256")))
                    throw new Exception("sha");
            } catch (Exception e) {
                error = e.getMessage();
                out.delete();
            }
            final File apk = error == null ? out : null;
            final String err = error;
            if (c instanceof Activity)
                ((Activity) c).runOnUiThread(() -> cb.onDone(apk, err));
            else cb.onDone(apk, err);
        }).start();
    }

    /** فتح مع بقاء إعادة التوجيه على نفس المضيف المثبت، بحد 5. */
    private static HttpURLConnection open(String url) throws Exception {
        String cur = url;
        for (int i = 0; i < 6; i++) {
            URL u = new URL(cur);
            if (!"https".equals(u.getProtocol()) || !HOST.equals(u.getHost())) return null;
            HttpURLConnection conn = (HttpURLConnection) u.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null) return null;
                cur = new URL(u, loc).toString();
                continue;
            }
            if (code != 200) { conn.disconnect(); return null; }
            return conn;
        }
        return null;
    }

    private static String fetch(String url) {
        try {
            HttpURLConnection conn = open(url);
            if (conn == null) return null;
            try (InputStream in = conn.getInputStream()) {
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                    if (bos.size() > 256 * 1024) return null;
                }
                return bos.toString("UTF-8");
            }
        } catch (Exception e) { return null; }
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /** حوار تثبيت النظام عبر مزود ملفات داخلي، بلا تثبيت صامت. */
    static void install(Activity act, File apk) {
        if (Build.VERSION.SDK_INT >= 26
                && !act.getPackageManager().canRequestPackageInstalls()) {
            act.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + act.getPackageName())));
            return;
        }
        Uri uri = Uri.parse("content://dz.guelma.upp.files/" + apk.getName());
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_ACTIVITY_NEW_TASK);
        act.startActivity(i);
    }
}
