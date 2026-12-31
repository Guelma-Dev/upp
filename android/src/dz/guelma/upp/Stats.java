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
 * معرف تثبيت عشوائي، حدث تثبيت/دخول، نسخة التطبيق، والولاية.
 * الإحصائيات بلا اسم ولا رقم تسجيل. الهوية ترسل مع رسالة الدعم
 * فقط إن وافق الطالب صراحة في شاشة الدعم (sendSupport).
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
        // مضيف مثبت: تغيير الرابط كان يوجّه كلمة مرور المسؤول
        // وأسرار الدعم لأي مضيف https. فارغ = الافتراضي.
        if (!u.isEmpty() && !"https://upp-admin.onrender.com".equals(u))
            return false;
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

    private static final java.util.concurrent.atomic.AtomicBoolean reporting =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final java.util.concurrent.atomic.AtomicBoolean reportPending =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /**
     * حدث التثبيت (مرة لكل نسخة) وحدث الدخول (مرة في اليوم) لا
     * يرسلان إلا بعد دخول ناجح وولاية معروفة من بيانات الطالب.
     * قبل الدخول (السبلاش/شاشة الدخول) لا يرسل شيء، فلا تظهر
     * تثبيتات «غير معروفة» الولاية في اللوحة. إن لم تعرف الولاية
     * بعد (أول دخول قبل اكتمال الجلب) يؤجل الإبلاغ بلا تعليم
     * «أرسل»، ويعاد بعد تحديث البيانات وفي كل فتح لاحق حتى يصل
     * بالولاية. نسخة الاختبار بحزمة مختلفة لا تبلغ.
     */
    static void reportAsync(Context c) {
        final Context app = c.getApplicationContext();
        if (serverUrl(app).isEmpty()) return;
        if (!"dz.guelma.upp".equals(app.getPackageName())) return;
        if (!Session.hasAccount(app)) return;
        if (normalizeWilaya(Meals.wilaya(app)).isEmpty()) return;
        if (!reporting.compareAndSet(false, true)) {
            reportPending.set(true);
            return;
        }
        new Thread(() -> {
            try {
                SharedPreferences p = prefs(app);
                int code = Updater.installedCode(app);
                if (p.getInt("install_sent_code", 0) != code) {
                    if (send(app, "install")) p.edit()
                            .putInt("install_sent_code", code).apply();
                    else return;
                }
                String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                        .format(new Date());
                if (!today.equals(p.getString("login_sent_day", ""))) {
                    if (send(app, "login")) p.edit()
                            .putString("login_sent_day", today).apply();
                }
            } finally {
                reporting.set(false);
                if (reportPending.getAndSet(false)) reportAsync(app);
            }
        }).start();
    }

    /** الولاية اختيارية: لا ترسل إلا رقما صحيحا 1-99 مهما كانت صيغة الكاش. */
    private static String normalizeWilaya(String w) {
        if (w == null) return "";
        try {
            double d = Double.parseDouble(w.trim());
            long n = Math.round(d);
            return d == n && n >= 1 && n <= 99 ? String.valueOf(n) : "";
        } catch (Exception e) { return ""; }
    }

    private static boolean send(Context c, String event) {
        try {
            JSONObject body = new JSONObject();
            body.put("installId", installId(c));
            body.put("event", event);
            body.put("version", Updater.installedName(c));
            body.put("versionCode", Updater.installedCode(c));
            String wilaya = normalizeWilaya(Meals.wilaya(c));
            if (wilaya.isEmpty()) return false;
            body.put("wilaya", wilaya);
            // خادم Render المجاني ينام واستيقاظه يفوت مهلة القراءة
            // القديمة (20 ثانية)، فكان أول إبلاغ بعد النوم يضيع ولا
            // يعاد إلا عند إعادة إنشاء الشاشة. مهلة أطول و3 محاولات
            // بانتظار متدرج داخل نفس الجلسة.
            for (int attempt = 0; attempt < 3; attempt++) {
                if (attempt > 0) {
                    try { Thread.sleep(attempt == 1 ? 6000 : 15000); }
                    catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
                JSONObject r = request(c, "POST", "/api/events", body, null,
                        15000, 60000);
                if (r != null && r.optBoolean("ok", false)) return true;
                // رفض صريح من الخادم لا يصلحه التكرار
                if (r != null && !r.optString("error", "").isEmpty()
                        && !"rate_limited".equals(r.optString("error")))
                    return false;
            }
            return false;
        } catch (Exception e) { return false; }
    }

    /** إحصائيات اللوحة من الخادم، بكلمة مرور المسؤول في الترويسة. */
    static void fetchStats(Context c, Done done) {
        call(c, "GET", "/api/admin/stats", null, done);
    }

    /** نشر إعلان شريط من قسم المسؤول (يخزن في الخادم ويدفع FCM إن ربط). */
    static void publishAnnouncement(Context c, String title, String body,
                                    String wilaya, boolean enabled,
                                    Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("title", title);
            b.put("body", body);
            b.put("wilaya", wilaya == null ? "" : wilaya.trim());
            b.put("enabled", enabled);
            b.put("clientId", java.util.UUID.randomUUID().toString());
            call(c, "POST", "/api/admin/announcements", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /** إرسال إشعار من قسم المسؤول عبر الخادم (FCM إن ربط، وإلا يسجل فقط). */
    static void sendNotification(Context c, String title, String body,
                                 long scheduleAtSec, Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("title", title);
            b.put("body", body);
            if (scheduleAtSec > 0) b.put("scheduleAt", scheduleAtSec);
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

    /** فحص هوية المسؤول خادميا: لا هاش رقم تسجيل في APK بعد اليوم. */
    static void checkAdminIdentity(Context c, Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("identityHash", Admin.identityHash(c));
            call(c, "POST", "/api/admin/identity/check", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /** تسجيل هوية المسؤول خادميا بكلمة مروره المثبتة (ترحيل مرة). */
    static void registerAdminIdentity(Context c, Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("identityHash", Admin.identityHash(c));
            call(c, "POST", "/api/admin/identity", b, done);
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

    // ------------------------------------------------ دعم قابل للرد
    // على نمط وجبات الجامعة: كل رسالة بسر محادثة عشوائي يبقى في
    // هذا الهاتف مشفرا (Store)، والخادم يخزن هاشه فقط، وبه وحده
    // يقرأ الطالب رد المسؤول ويرسل متابعة. الهوية ترفق بموافقة
    // الطالب الظاهرة فقط وتظهر للمسؤول وحده.

    private static JSONArray supportThreads(Context c) {
        try {
            String raw = Store.cached(c, "supportThreads");
            return raw == null ? new JSONArray() : new JSONArray(raw);
        } catch (Exception e) { return new JSONArray(); }
    }

    private static void saveSupportThreads(Context c, JSONArray a) {
        Store.put(c, "supportThreads", a.toString());
    }

    private static void rememberThread(Context c, long id, String secret,
                                       boolean identified) {
        JSONArray a = supportThreads(c);
        JSONArray out = new JSONArray();
        try {
            JSONObject t = new JSONObject();
            t.put("id", id);
            t.put("secret", secret);
            t.put("seen", 0);
            t.put("identified", identified);
            out.put(t);
            for (int i = 0; i < a.length() && out.length() < 20; i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && o.optLong("id") != id) out.put(o);
            }
        } catch (Exception ignored) { }
        saveSupportThreads(c, out);
        Push.subscribeSupport(secret);
    }

    static boolean hasSupportThreads(Context c) {
        return supportThreads(c).length() > 0;
    }

    /** اشتراك مواضيع محادثات الدعم حتى يصل تنبيه الرد فورا. */
    static void subscribeSupportTopics(Context c) {
        JSONArray a = supportThreads(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) Push.subscribeSupport(o.optString("secret"));
        }
    }

    /**
     * هوية مرسل الدعم كما تظهر للمسؤول وحده إن وافق الطالب في
     * شاشة الدعم: الاسم ورقم التسجيل والولاية ومعرف التثبيت
     * (لحظر المسيء). لا كلمة سر أبدا، ولا ترسل في الإحصائيات.
     */
    private static void putSupportIdentity(Context c, JSONObject b)
            throws Exception {
        String name = Identity.fullNameAr(c);
        if (name != null) {
            name = name.replaceAll("[\\p{Cc}]", " ").trim();
            if (name.length() > 80) name = name.substring(0, 80).trim();
            if (!name.isEmpty()) b.put("senderName", name);
        }
        String reg = Store.pick(Identity.currentCard(c),
                "numeroInscription");
        if (reg.isEmpty()) {
            String[] vault = Session.readVault(c);
            if (vault != null && vault.length > 0) reg = vault[0];
        }
        reg = reg == null ? "" : reg.replaceAll("\\D", "");
        if (reg.length() > 20) reg = reg.substring(0, 20);
        if (!reg.isEmpty()) b.put("senderReg", reg);
        String wilaya = normalizeWilaya(Meals.wilaya(c));
        if (!wilaya.isEmpty()) b.put("senderWilaya", wilaya);
        b.put("installId", installId(c));
    }

    /**
     * رسالة دعم من الطالب، بسر محادثة ومعرف إرسال للمنع من
     * التكرار. identified=true فقط بموافقة ظاهرة في شاشة الدعم:
     * عندها ترفق الهوية للمسؤول وحده. false = مجهولة كيما قبل.
     */
    static void sendSupport(Context c, String text, boolean identified,
                            Done done) {
        try {
            final String secret = UUID.randomUUID().toString();
            JSONObject b = new JSONObject();
            b.put("text", text);
            b.put("threadId", secret);
            b.put("clientId", UUID.randomUUID().toString());
            b.put("version", Updater.installedName(c));
            if (identified) putSupportIdentity(c, b);
            call(c, "POST", "/api/support", b, (r, err) -> {
                if (err == null && r != null && r.optLong("id") > 0)
                    rememberThread(c, r.optLong("id"), secret, identified);
                done.onDone(r, err);
            });
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /** محادثاتي وردود المسؤول عليها، بأسرار هذا الهاتف فقط. */
    static void fetchMySupport(Context c, Done done) {
        try {
            JSONArray threads = supportThreads(c);
            JSONArray list = new JSONArray();
            for (int i = 0; i < threads.length(); i++) {
                JSONObject o = threads.optJSONObject(i);
                if (o == null) continue;
                JSONObject t = new JSONObject();
                t.put("id", o.optLong("id"));
                t.put("threadId", o.optString("secret"));
                list.put(t);
            }
            if (list.length() == 0) {
                done.onDone(new JSONObject()
                        .put("ok", true)
                        .put("conversations", new JSONArray()), null);
                return;
            }
            JSONObject b = new JSONObject();
            b.put("threads", list);
            call(c, "POST", "/api/support/replies", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /**
     * متابعة الطالب في محادثته نفسها. الهوية تحدث فقط إن كانت
     * المحادثة مرفقة الهوية بموافقته من أول رسالة.
     */
    static void followUpSupport(Context c, long id, String text, Done done) {
        try {
            String secret = "";
            boolean identified = false;
            JSONArray a = supportThreads(c);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && o.optLong("id") == id) {
                    secret = o.optString("secret");
                    identified = o.optBoolean("identified", false);
                }
            }
            if (secret.isEmpty()) { done.onDone(null, "error"); return; }
            JSONObject b = new JSONObject();
            b.put("id", id);
            b.put("threadId", secret);
            b.put("text", text);
            b.put("clientId", UUID.randomUUID().toString());
            if (identified) putSupportIdentity(c, b);
            call(c, "POST", "/api/support/followup", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /**
     * عند فتح التطبيق: جلب ردود الدعم، وتنبيه محلي مرة واحدة لكل
     * رد جديد (نفس معرف sup-N الذي يحمله دفع FCM، فلا تكرار).
     */
    static void checkSupportRepliesAsync(Context c) {
        final Context app = c.getApplicationContext();
        if (!hasSupportThreads(app)) return;
        subscribeSupportTopics(app);
        SharedPreferences p = prefs(app);
        long now = System.currentTimeMillis();
        if (now - p.getLong("support_check_at", 0) < 60000) return;
        p.edit().putLong("support_check_at", now).apply();
        fetchMySupport(app, (r, err) -> {
            if (err != null || r == null) return;
            JSONArray convs = r.optJSONArray("conversations");
            if (convs == null) return;
            JSONArray threads = supportThreads(app);
            boolean changed = false;
            for (int i = 0; i < convs.length(); i++) {
                JSONObject conv = convs.optJSONObject(i);
                if (conv == null) continue;
                JSONArray replies = conv.optJSONArray("replies");
                int adminCount = 0;
                long lastAdminId = 0;
                if (replies != null)
                    for (int j = 0; j < replies.length(); j++) {
                        JSONObject rep = replies.optJSONObject(j);
                        if (rep != null && "admin".equals(rep.optString("from"))) {
                            adminCount++;
                            lastAdminId = rep.optLong("id");
                        }
                    }
                for (int k = 0; k < threads.length(); k++) {
                    JSONObject t = threads.optJSONObject(k);
                    if (t == null || t.optLong("id") != conv.optLong("id"))
                        continue;
                    if (adminCount > t.optInt("seen", 0)) {
                        Notify.showPushOnce(app, "sup-" + lastAdminId,
                                "رد على رسالة الدعم",
                                "وصلك رد من المسؤول، افتح قسم الدعم");
                        try { t.put("seen", adminCount); } catch (Exception ignored) { }
                        changed = true;
                    }
                }
            }
            if (changed) saveSupportThreads(app, threads);
        });
    }

    /** رسائل الدعم الواردة للمسؤول، صفحة صفحة كيما وجبات الجامعة. */
    static void fetchSupport(Context c, Done done) {
        fetchSupportPage(c, 0, done);
    }

    static void fetchSupportPage(Context c, long offset, Done done) {
        call(c, "GET", "/api/admin/support?limit=50&offset=" + offset,
                null, done);
    }

    /** رد المسؤول على رسالة دعم: يصل صاحبها في محادثته وينبهه. */
    static void replySupport(Context c, long id, String text, Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("id", id);
            b.put("text", text);
            b.put("replyId", UUID.randomUUID().toString());
            call(c, "POST", "/api/admin/support/reply", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    static void supportRead(Context c, long id, boolean read, Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("id", id);
            b.put("read", read);
            call(c, "POST", "/api/admin/support/read", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    static void supportDelete(Context c, long id, Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("id", id);
            call(c, "POST", "/api/admin/support/delete", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /** عملية جماعية: تعليم الكل كمقروءة، حذف المقروءة، حذف الكل. */
    static void supportBulk(Context c, String action, String scope,
                            Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("action", action);
            b.put("scope", scope);
            call(c, "POST", "/api/admin/support/bulk", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /** حظر مرسل رسالة دعم مسيء (برقم تسجيله/جهازه) أو رفع الحظر. */
    static void supportBlock(Context c, long id, boolean blocked,
                             Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("id", id);
            b.put("blocked", blocked);
            call(c, "POST", "/api/admin/support/block", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /** سجل الإشعارات والإعلانات المرسلة، للحذف كيما وجبات الجامعة. */
    static void fetchHistory(Context c, Done done) {
        call(c, "GET", "/api/admin/history", null, done);
    }

    static void deleteHistory(Context c, String kind, long id, Done done) {
        try {
            JSONObject b = new JSONObject();
            b.put("kind", kind);
            b.put("id", id);
            call(c, "POST", "/api/admin/history/delete", b, done);
        } catch (Exception e) { done.onDone(null, "error"); }
    }

    /** إعلانات الخادم لشريط الرئيسية (تكمل announcements.json من القناة). */
    static void fetchAnnouncements(Context c, Done done) {
        call(c, "GET", "/api/announcements", null, done);
    }

    private static void call(Context c, String method, String path,
                             JSONObject body, Done done) {
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            // كلمة مرور المسؤول لمسارات المسؤول فقط، لا العامة.
            String pw = path.startsWith("/api/admin/")
                    && !path.equals("/api/admin/identity/check")
                    ? Admin.sessionPassword() : null;
            // الإحصائيات: مهلة طويلة ومحاولة ثانية، خادم Render
            // النائم استيقاظه يفوت مهلة القراءة العادية (20 ثانية)
            // فكانت اللوحة تعلق على «تعذر جلب الإحصائيات».
            JSONObject r = "/api/admin/stats".equals(path)
                    ? request(app, method, path, body, pw, 15000, 60000)
                    : request(app, method, path, body, pw);
            if (r == null && "/api/admin/stats".equals(path)) {
                try { Thread.sleep(6000); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                r = request(app, method, path, body, pw, 15000, 60000);
            }
            final JSONObject result = r;
            String error = result == null ? "unreachable"
                    : (result.optBoolean("ok", false) ? null
                            : result.optString("error", "error"));
            if (c instanceof android.app.Activity)
                ((android.app.Activity) c).runOnUiThread(
                        () -> done.onDone(result, error));
            else done.onDone(result, error);
        }).start();
    }

    private static JSONObject request(Context c, String method, String path,
                                      JSONObject body, String adminPassword) {
        return request(c, method, path, body, adminPassword, 12000, 20000);
    }

    private static JSONObject request(Context c, String method, String path,
                                      JSONObject body, String adminPassword,
                                      int connectMs, int readMs) {
        String base = serverUrl(c);
        if (base.isEmpty()) return null;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(base + path).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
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
