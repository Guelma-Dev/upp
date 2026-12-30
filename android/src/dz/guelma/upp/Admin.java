package dz.guelma.upp;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * قسم المسؤول: يظهر لحساب المسؤول فقط، وكلمة مروره تحدد أول مرة
 * وتخزن بهاش مملح في الجهاز. هاش رقم التسجيل خرج من APK نهائيا
 * (كان قابلا للعكس بالتعداد): الهوية تتحقق عبر خادم المسؤول
 * (هاش مملح عنده، فحص محدود المعدل) والنتيجة تخزن مشفرة هنا.
 * بعد أول دخول/تحديد صحيح تحفظ الجلسة مشفرة AES-GCM بمفتاح
 * Android Keystore وتستعاد تلقائيا، فلا تطلب الكلمة كل مرة.
 * زر «قفل قسم المسؤول» والخروج من الحساب يمسحان الجلسة المحفوظة.
 * التخمين محدود: 5 محاولات فاشلة ثم قفل متصاعد (AttemptLimit).
 * قسم المسؤول لا ينشر في أي سطح عام (قانون محمد).
 */
final class Admin {
    private static final String SESSION_ALIAS = "upp_admin_session";
    private static final String THROTTLE = "pw";

    private static String sessionPassword;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("upp_admin", Context.MODE_PRIVATE);
    }

    /** بصمة حساب الحالي للمقارنة الخادمية، أو "" إن لا رقم معروف. */
    static String identityHash(Context c) {
        JSONArray cards = Identity.cardsCached(c);
        for (int i = 0; i < cards.length(); i++) {
            JSONObject card = cards.optJSONObject(i);
            if (card != null) {
                String h = hashReg(Store.pick(card, "numeroInscription"));
                if (!h.isEmpty()) return h;
            }
        }
        String[] vault = Session.readVault(c);
        return vault == null ? "" : hashReg(vault[0]);
    }

    private static String hashReg(String reg) {
        if (reg == null) return "";
        String digits = reg.replaceAll("\\D", "");
        return digits.isEmpty() ? ""
                : Crypto.sha256Hex("upp-admin-v1:" + digits);
    }

    /**
     * الحساب الحالي هو المسؤول؟ من نتيجة فحص خادمي سابقة مخزنة
     * مشفرة بمفتاح Keystore ومربوطة ببصمة هذا الحساب بالذات،
     * فتبديل الحساب على نفس الهاتف لا يورث الصلاحية.
     */
    static boolean isAdmin(Context c) {
        String h = identityHash(c);
        if (h.isEmpty()) return false;
        String enc = prefs(c).getString("identity_enc", null);
        return h.equals(Crypto.decrypt(SESSION_ALIAS, enc));
    }

    /** تثبيت نتيجة الفحص الخادمي محليا مشفرة. */
    static void cacheIdentity(Context c, boolean admin) {
        if (admin) {
            String enc = Crypto.encrypt(SESSION_ALIAS, identityHash(c));
            if (enc != null)
                prefs(c).edit().putString("identity_enc", enc).apply();
        } else {
            prefs(c).edit().remove("identity_enc").apply();
        }
    }

    /**
     * فحص الهوية عند الخادم وتحديث المخزن. إن لم تسجل الهوية بعد
     * وجلسة المسؤول مفتوحة (ترحيل من نسخة فيها الهاش)، تسجل تلقائيا
     * بكلمة مرور المسؤول المثبتة خادميا، بلا أي خطوة من محمد.
     */
    static void refreshIdentityAsync(Context c, Runnable done) {
        final Context app = c.getApplicationContext();
        if (identityHash(app).isEmpty()) return;
        Stats.checkAdminIdentity(app, (r, err) -> {
            if (err == null && r != null) {
                if (r.optBoolean("admin", false)) {
                    cacheIdentity(app, true);
                } else if (r.optBoolean("registered", false)) {
                    cacheIdentity(app, false);
                } else if (unlocked()) {
                    Stats.registerAdminIdentity(app, (r2, err2) -> {
                        if (err2 == null) cacheIdentity(app, true);
                        if (done != null) done.run();
                    });
                    return;
                }
            }
            if (done != null) done.run();
        });
    }

    static boolean passwordSet(Context c) {
        return prefs(c).contains("hash");
    }

    /** المتبقي من قفل التخمين بالميلي ثانية، أو 0. */
    static long lockRemainingMs(Context c) {
        return AttemptLimit.remainingMs(prefs(c), THROTTLE);
    }

    /** تحديد كلمة مرور المسؤول أول مرة أو تغييرها: 6 أحرف فأكثر. */
    static boolean setPassword(Context c, String password) {
        if (password == null || password.length() < 6) return false;
        // التحديد الأول يثبت خادميا بالمطالبة بعدها مباشرة؛ كلمة
        // خاطئة لا تسجل هوية ولا تفتح أرقاما (claimThenFill).
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        prefs(c).edit()
                .putString("salt", hex(salt))
                .putString("hash", stretched(salt, password))
                .apply();
        sessionPassword = password;
        AttemptLimit.reset(prefs(c), THROTTLE);
        persistSession(c, password);
        return true;
    }

    static boolean unlock(Context c, String password) {
        if (password == null) return false;
        if (lockRemainingMs(c) > 0) return false;
        boolean ok = verify(c, password);
        if (ok) {
            sessionPassword = password;
            AttemptLimit.reset(prefs(c), THROTTLE);
            persistSession(c, password);
        } else {
            AttemptLimit.recordFailure(prefs(c), THROTTLE);
        }
        return ok;
    }

    /**
     * استعادة الجلسة المحفوظة المشفرة عند إنشاء الشاشة الرئيسية
     * وفتح قسم المسؤول. تتحقق من
     * الكلمة المستعادة ضد الهاش قبل قبولها.
     */
    static boolean restore(Context c) {
        if (sessionPassword != null) return true;
        String enc = prefs(c).getString("session_enc", null);
        if (enc == null) return false;
        String password = Crypto.decrypt(SESSION_ALIAS, enc);
        if (password == null || !verify(c, password)) {
            prefs(c).edit().remove("session_enc").apply();
            return false;
        }
        sessionPassword = password;
        AttemptLimit.reset(prefs(c), THROTTLE);
        return true;
    }

    private static boolean verify(Context c, String password) {
        String want = prefs(c).getString("hash", "");
        String salt = prefs(c).getString("salt", "");
        return !want.isEmpty()
                && MessageDigest.isEqual(want.getBytes(),
                        stretched(unhex(salt), password).getBytes());
    }

    private static void persistSession(Context c, String password) {
        String enc = Crypto.encrypt(SESSION_ALIAS, password);
        if (enc != null)
            prefs(c).edit().putString("session_enc", enc).apply();
    }

    static boolean unlocked() {
        return sessionPassword != null;
    }

    /** كلمة المرور في الذاكرة، ترسل لخادم المسؤول عبر HTTPS عند الحاجة. */
    static String sessionPassword() {
        return sessionPassword;
    }

    /** قفل القسم: يمسح الجلسة من الذاكرة والمحفوظة المشفرة معا. */
    static void lock(Context c) {
        sessionPassword = null;
        if (c != null)
            prefs(c).edit().remove("session_enc").apply();
    }

    private static String stretched(byte[] salt, String password) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(salt);
            md.update(password.getBytes("UTF-8"));
            byte[] d = md.digest();
            for (int i = 0; i < 20000; i++) d = md.digest(d);
            return hex(d);
        } catch (Exception e) { return ""; }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static byte[] unhex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++)
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return out;
    }
}
