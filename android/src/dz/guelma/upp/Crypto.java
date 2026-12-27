package dz.guelma.upp;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * تشفير AES-GCM بمفاتيح Android Keystore (لا تغادر الجهاز أبدا).
 * الصيغة المخزنة: "v1:<iv base64>:<data base64>".
 * فشل التشفير/فك التشفير يرجع null، ولا يخزن نص صريح بديلا أبدا.
 */
final class Crypto {
    private static final Map<String, SecretKey> KEYS = new HashMap<>();

    private Crypto() { }

    static synchronized SecretKey key(String alias) throws Exception {
        SecretKey hit = KEYS.get(alias);
        if (hit != null) return hit;
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey k;
        if (ks.containsAlias(alias)) {
            k = (SecretKey) ks.getKey(alias, null);
        } else {
            KeyGenerator gen = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder(alias,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            k = gen.generateKey();
        }
        KEYS.put(alias, k);
        return k;
    }

    /** يرجع النص المشفر بصيغة v1، أو null عند الفشل. */
    static String encrypt(String alias, String plain) {
        if (plain == null) return null;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(alias));
            byte[] iv = cipher.getIV();
            byte[] data = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return "v1:" + Base64.encodeToString(iv, Base64.NO_WRAP)
                    + ":" + Base64.encodeToString(data, Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        }
    }

    /** يرجع النص الأصلي، أو null إن لم يكن مشفرا بصيغة v1 أو فشل الفك. */
    static String decrypt(String alias, String stored) {
        if (stored == null || !stored.startsWith("v1:")) return null;
        try {
            int sep = stored.indexOf(':', 3);
            if (sep < 0) return null;
            byte[] iv = Base64.decode(stored.substring(3, sep), Base64.NO_WRAP);
            byte[] data = Base64.decode(stored.substring(sep + 1), Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(alias),
                    new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(data), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    static boolean isEncrypted(String stored) {
        return stored != null && stored.startsWith("v1:");
    }

    static String sha256Hex(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest((s == null ? "" : s).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte v : d) sb.append(String.format("%02x", v & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
