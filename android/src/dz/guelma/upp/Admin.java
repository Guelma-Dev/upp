package dz.guelma.upp;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * قسم المسؤول: يظهر لحساب المسؤول فقط، وكلمة مروره تحدد أول مرة
 * وتخزن بهاش مملح في الجهاز. رقم التسجيل لا يكتب صريحا في الكود:
 * المقارنة بهاش SHA-256 مملح بمجال خاص بالتطبيق.
 * قسم المسؤول لا ينشر في أي سطح عام (قانون محمد).
 */
final class Admin {
    // SHA-256("upp-admin-v1:" + رقم تسجيل المسؤول) — الرقم نفسه غير موجود هنا
    private static final String ADMIN_HASH =
            "4b334f2b5290291fc2b66e836b70cec90a5d7614dcd377f2ac0b2b6cb940e5f2";

    private static String sessionPassword;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("upp_admin", Context.MODE_PRIVATE);
    }

    /** الحساب الحالي هو المسؤول؟ يفحص رقم التسجيل من البطاقة أو خزنة الدخول. */
    static boolean isAdmin(Context c) {
        JSONArray cards = Identity.cardsCached(c);
        for (int i = 0; i < cards.length(); i++) {
            JSONObject card = cards.optJSONObject(i);
            if (card != null && matches(Store.pick(card, "numeroInscription")))
                return true;
        }
        String[] vault = Session.readVault(c);
        return vault != null && matches(vault[0]);
    }

    private static boolean matches(String reg) {
        if (reg == null) return false;
        String digits = reg.replaceAll("\\D", "");
        return !digits.isEmpty()
                && ADMIN_HASH.equals(sha256("upp-admin-v1:" + digits));
    }

    static boolean passwordSet(Context c) {
        return prefs(c).contains("hash");
    }

    /** تحديد كلمة مرور المسؤول أول مرة أو تغييرها: 6 أحرف فأكثر. */
    static boolean setPassword(Context c, String password) {
        if (password == null || password.length() < 6) return false;
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        prefs(c).edit()
                .putString("salt", hex(salt))
                .putString("hash", stretched(salt, password))
                .apply();
        sessionPassword = password;
        return true;
    }

    static boolean unlock(Context c, String password) {
        if (password == null) return false;
        String want = prefs(c).getString("hash", "");
        String salt = prefs(c).getString("salt", "");
        boolean ok = !want.isEmpty()
                && MessageDigest.isEqual(want.getBytes(),
                        stretched(unhex(salt), password).getBytes());
        if (ok) sessionPassword = password;
        return ok;
    }

    static boolean unlocked() {
        return sessionPassword != null;
    }

    /** كلمة المرور في الذاكرة فقط، ترسل لخادم المسؤول عبر HTTPS عند الحاجة. */
    static String sessionPassword() {
        return sessionPassword;
    }

    static void lock() {
        sessionPassword = null;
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

    private static String sha256(String s) {
        try {
            return hex(MessageDigest.getInstance("SHA-256")
                    .digest(s.getBytes("UTF-8")));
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
