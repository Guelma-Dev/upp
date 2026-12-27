package dz.guelma.upp;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** جلسة Progres + خزنة «تذكرني» بمفتاح Android Keystore. */
public final class Session {
    private static final String PREFS = "upp_session";
    private static final String ALIAS = "upp_vault";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static void save(Context c, JSONObject login) {
        prefs(c).edit()
                .putString("token", login.optString("token"))
                .putString("uuid", login.optString("uuid"))
                .putString("etab", login.optString("etablissementId"))
                .putString("name", login.optString("userName"))
                .putBoolean("logged_out", false)
                .apply();
    }

    public static String token(Context c) { return prefs(c).getString("token", ""); }
    public static String etab(Context c) { return prefs(c).getString("etab", ""); }
    public static String uuid(Context c) { return prefs(c).getString("uuid", ""); }
    public static String name(Context c) { return prefs(c).getString("name", ""); }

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

    public static void logout(Context c) {
        Photo.clear(c);
        Store.clear(c);
        prefs(c).edit().clear().putBoolean("logged_out", true).apply();
        clearVault(c);
    }

    // ===== خزنة تذكرني =====
    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return gen.generateKey();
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

    public static void clearVault(Context c) {
        prefs(c).edit().remove("vault_iv").remove("vault_data").apply();
    }
}
