package dz.guelma.upp;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * جلسة Progres + خزنة «تذكرني» بمفاتيح Android Keystore.
 * التوكن وuuid ومعرف المؤسسة والاسم مشفرة AES-GCM في التخزين؛
 * النص الصريح من النسخ القديمة يرحل للمشفر ويمسح عند أول قراءة.
 * الخزنة بصيغتها القديمة نفسها (vault_iv/vault_data) لا تمس.
 */
public final class Session {
    private static final String PREFS = "upp_session";
    private static final String ALIAS = "upp_vault";
    private static final String SESSION_ALIAS = "upp_session_key";
    private static final String[] FIELDS = {"token", "uuid", "etab", "name"};

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static void save(Context c, JSONObject login) {
        SharedPreferences.Editor e = prefs(c).edit();
        putField(e, "token", login.optString("token"));
        putField(e, "uuid", login.optString("uuid"));
        putField(e, "etab", login.optString("etablissementId"));
        putField(e, "name", login.optString("userName"));
        e.putBoolean("logged_out", false).apply();
    }

    private static void putField(SharedPreferences.Editor e, String field,
                                 String value) {
        String enc = Crypto.encrypt(SESSION_ALIAS, value == null ? "" : value);
        if (enc != null) e.putString(field + "_enc", enc);
        else e.remove(field + "_enc");
        e.remove(field); // لا نص صريح أبدا
    }

    private static String field(Context c, String field) {
        SharedPreferences p = prefs(c);
        String enc = p.getString(field + "_enc", null);
        if (enc != null) {
            String plain = Crypto.decrypt(SESSION_ALIAS, enc);
            return plain == null ? "" : plain;
        }
        // ترحيل النسخ القديمة: نص صريح يشفّر ويمسح فورا
        String legacy = p.getString(field, null);
        if (legacy == null) return "";
        SharedPreferences.Editor e = p.edit().remove(field);
        String migrated = Crypto.encrypt(SESSION_ALIAS, legacy);
        if (migrated != null) e.putString(field + "_enc", migrated);
        e.apply();
        return migrated == null ? "" : legacy;
    }

    /** ترحيل كل الحقول الصريحة القديمة دفعة واحدة إن وجدت. */
    public static void migrateLegacy(Context c) {
        for (String f : FIELDS) field(c, f);
    }

    public static String token(Context c) { return field(c, "token"); }
    public static String etab(Context c) { return field(c, "etab"); }
    public static String uuid(Context c) { return field(c, "uuid"); }
    public static String name(Context c) { return field(c, "name"); }

    /** جلسة صالحة: توكن موجود وما انتهاش (exp في JWT) وبلا خروج صريح. */
    public static boolean valid(Context c) {
        if (prefs(c).getBoolean("logged_out", false)) return false;
        String t = token(c);
        if (t.isEmpty()) return false;
        try {
            String[] parts = t.split("\\.");
            if (parts.length < 2) return false;
            String payload = new String(Base64.decode(parts[1],
                    Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP), StandardCharsets.UTF_8);
            long exp = new JSONObject(payload).optLong("exp", 0);
            return exp == 0 || exp * 1000L > System.currentTimeMillis();
        } catch (Exception e) {
            return false;
        }
    }

    /** حساب محفوظ: جلسة أو خزنة، وبلا خروج صريح بالزر. انتهاء التوكن لا يخرج. */
    public static boolean hasAccount(Context c) {
        if (prefs(c).getBoolean("logged_out", false)) return false;
        return !token(c).isEmpty() || readVault(c) != null;
    }

    public static void logout(Context c) {
        MealAuto.onLogout(c);
        Admin.lock(c);
        Photo.clear(c);
        Store.clear(c);
        Meals.clear(c);
        prefs(c).edit().clear().putBoolean("logged_out", true).apply();
        clearVault(c);
    }

    // ===== خزنة تذكرني (صيغة قديمة ثابتة، لا ترحل ولا تمس) =====
    private static SecretKey key() throws Exception {
        return Crypto.key(ALIAS);
    }

    public static void saveVault(Context c, String user, String pass) {
        saveVaultAs(c, "vault", user, pass);
    }

    /** خزنة جامعتي PMS منفصلة: كلمة سرها قد تختلف عن بروغرس. */
    public static void savePmsVault(Context c, String user, String pass) {
        saveVaultAs(c, "pms_vault", user, pass);
    }

    private static void saveVaultAs(Context c, String prefix, String user, String pass) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            byte[] data = cipher.doFinal((user + "\n" + pass).getBytes(StandardCharsets.UTF_8));
            prefs(c).edit()
                    .putString(prefix + "_iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                    .putString(prefix + "_data", Base64.encodeToString(data, Base64.NO_WRAP))
                    .apply();
        } catch (Exception ignored) { }
    }

    /** يرجع {user, pass} أو null. */
    public static String[] readVault(Context c) { return readVaultAs(c, "vault"); }

    public static String[] readPmsVault(Context c) { return readVaultAs(c, "pms_vault"); }

    private static String[] readVaultAs(Context c, String prefix) {
        try {
            String iv = prefs(c).getString(prefix + "_iv", null);
            String data = prefs(c).getString(prefix + "_data", null);
            if (iv == null || data == null) return null;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(),
                    new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            String plain = new String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)),
                    StandardCharsets.UTF_8);
            int nl = plain.indexOf('\n');
            if (nl < 0) return null;
            return new String[]{plain.substring(0, nl), plain.substring(nl + 1)};
        } catch (Exception e) {
            return null;
        }
    }

    public static void clearPmsVault(Context c) {
        prefs(c).edit().remove("pms_vault_iv").remove("pms_vault_data").apply();
    }

    public static void clearVault(Context c) {
        prefs(c).edit().remove("vault_iv").remove("vault_data").apply();
    }
}
