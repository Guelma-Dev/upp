package dz.guelma.upp;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.biometrics.BiometricManager;
import android.os.Build;

import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * قفل التطبيق الاختياري: PIN من 4-6 أرقام محفوظ كهاش مملح،
 * وبصمة إطار النظام إن توفرت (بلا مكتبات). يقفل عند الخروج والرجوع.
 */
final class AppLock {
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("upp_lock", Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) {
        return prefs(c).getBoolean("enabled", false)
                && prefs(c).contains("hash");
    }

    static boolean setPin(Context c, String pin) {
        if (pin == null || !pin.matches("\\d{4,6}")) return false;
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        prefs(c).edit()
                .putString("salt", hex(salt))
                .putString("hash", hash(salt, pin))
                .putBoolean("enabled", true)
                .apply();
        return true;
    }

    static boolean check(Context c, String pin) {
        if (pin == null) return false;
        String saltHex = prefs(c).getString("salt", "");
        String want = prefs(c).getString("hash", "");
        return !want.isEmpty() && want.equals(hash(unhex(saltHex), pin));
    }

    static void disable(Context c) {
        prefs(c).edit().clear().apply();
    }

    static boolean biometricAvailable(Context c) {
        if (Build.VERSION.SDK_INT < 29) return false;
        try {
            BiometricManager bm = c.getSystemService(BiometricManager.class);
            return bm != null && bm.canAuthenticate(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK)
                    == BiometricManager.BIOMETRIC_SUCCESS;
        } catch (Exception e) { return false; }
    }

    private static String hash(byte[] salt, String pin) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(salt);
            md.update(pin.getBytes("UTF-8"));
            byte[] d = md.digest();
            for (int i = 0; i < 10000; i++) d = md.digest(d);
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
