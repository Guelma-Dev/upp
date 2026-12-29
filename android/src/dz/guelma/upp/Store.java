package dz.guelma.upp;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * كاش محلي للبيانات الحية: المعروض يبقى بلا اتصال،
 * والجلب الناجح يحدثه، والفاشل ما يمسحش شي.
 * القيم مشفرة AES-GCM بمفتاح Android Keystore والمفاتيح مهشمة
 * SHA-256 فلا يظهر uuid ولا اسم البيانات في التخزين. الكاش الصريح
 * من النسخ القديمة يرحل للمشفر ويمسح عند أول قراءة أو كتابة.
 */
public final class Store {
    private static final String ALIAS = "upp_cache_key";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("upp_cache", Context.MODE_PRIVATE);
    }

    private static String legacyKey(Context c, String name) {
        return Session.uuid(c) + ":" + name;
    }

    private static String key(Context c, String name) {
        return "c_" + Crypto.sha256Hex(Session.uuid(c) + ":" + name);
    }

    public static String cached(Context c, String name) {
        SharedPreferences p = prefs(c);
        String enc = p.getString(key(c, name), null);
        if (enc != null) return Crypto.decrypt(ALIAS, enc);
        // ترحيل الكاش الصريح القديم: يشفّر ويمسح فورا
        String legacy = p.getString(legacyKey(c, name), null);
        if (legacy == null) return null;
        long at = p.getLong(legacyKey(c, name) + ":at", 0);
        SharedPreferences.Editor e = p.edit()
                .remove(legacyKey(c, name))
                .remove(legacyKey(c, name) + ":at");
        String migrated = Crypto.encrypt(ALIAS, legacy);
        if (migrated != null) {
            e.putString(key(c, name), migrated);
            if (at > 0) e.putLong(key(c, name) + ":at", at);
        }
        e.apply();
        return migrated == null ? null : legacy;
    }

    public static void put(Context c, String name, String body) {
        // قيمة فارغة = حذف صريح. كانت ترجع صامتة فبقي علم
        // pmsLoggedOut بعد ربط ناجح وعاد نموذج الدخول (عطل 2026-12-29).
        if (body == null || body.isEmpty()) { remove(c, name); return; }
        String enc = Crypto.encrypt(ALIAS, body);
        if (enc == null) return; // لا نخزن نصا صريحا بديلا
        prefs(c).edit().putString(key(c, name), enc)
                .putLong(key(c, name) + ":at", System.currentTimeMillis())
                .remove(legacyKey(c, name))
                .remove(legacyKey(c, name) + ":at")
                .apply();
    }

    public static void remove(Context c, String name) {
        prefs(c).edit().remove(key(c, name))
                .remove(key(c, name) + ":at")
                .remove(legacyKey(c, name))
                .remove(legacyKey(c, name) + ":at")
                .apply();
    }

    public static void clear(Context c) {
        prefs(c).edit().clear().apply();
    }

    /**
     * جلب من api-webetu مع كاش: نجاح = رد جديد يتخزن ويرجع،
     * فشل = الكاش القديم إن وجد، وإلا null.
     */
    public static String fetch(Context c, String name, String path) {
        return fetch(c, name, path, null, false);
    }

    /** مسار academic: إعادة /{uuid} على 404 كما native.js (ما عدا banner). */
    public static String fetchAcad(Context c, String name, String path, String dia) {
        return fetch(c, name, path, dia, true);
    }

    public static String fetch(Context c, String name, String path, String dia,
                               boolean uuidRetry) {
        try {
            Net.Result r = Net.get(c, path, dia, uuidRetry);
            if (r.code == 200 && r.body != null && !r.body.trim().isEmpty()) {
                put(c, name, r.body);
                return r.body;
            }
        } catch (Exception ignored) { }
        return cached(c, name);
    }

    /** جلب من مضيف خارجي مع كاش بنفس قاعدة عدم المسح. */
    public static String fetchAbs(Context c, String name, String url) {
        try {
            Net.Result r = Net.getAbs(url);
            if (r.code == 200 && r.body != null && !r.body.trim().isEmpty()) {
                put(c, name, r.body);
                return r.body;
            }
        } catch (Exception ignored) { }
        return cached(c, name);
    }

    // ===== مساعدات JSON: أشكال الردود مستنتجة من التطبيق القديم =====
    public static JSONArray arr(String body) {
        if (body == null) return new JSONArray();
        try {
            Object o = new org.json.JSONTokener(body).nextValue();
            if (o instanceof JSONArray) return (JSONArray) o;
            if (o instanceof JSONObject) {
                JSONObject j = (JSONObject) o;
                String[] keys = {"data", "items", "content", "results", "seances", "emploi",
                        "list", "modules", "notifications", "notices", "depots", "banners",
                        "annonces", "conges", "congeList", "leaveList"};
                for (String k : keys) {
                    JSONArray a = j.optJSONArray(k);
                    if (a != null) return a;
                }
                JSONArray one = new JSONArray();
                one.put(j);
                return one;
            }
        } catch (Exception ignored) { }
        return new JSONArray();
    }

    public static JSONObject obj(String body) {
        if (body == null) return new JSONObject();
        try {
            Object o = new org.json.JSONTokener(body).nextValue();
            if (o instanceof JSONObject) return (JSONObject) o;
            if (o instanceof JSONArray && ((JSONArray) o).length() > 0)
                return ((JSONArray) o).optJSONObject(0) != null
                        ? ((JSONArray) o).optJSONObject(0) : new JSONObject();
        } catch (Exception ignored) { }
        return new JSONObject();
    }

    /** أول قيمة غير فارغة من مفاتيح بديلة. */
    public static String pick(JSONObject o, String... keys) {
        if (o == null) return "";
        for (String k : keys) {
            Object v = o.opt(k);
            if (v != null && v != JSONObject.NULL) {
                String s = String.valueOf(v).trim();
                if (!s.isEmpty() && !"null".equals(s)) return s;
            }
        }
        return "";
    }

    public static String num(JSONObject o, String... keys) {
        String s = pick(o, keys);
        if (s.isEmpty()) return "";
        try {
            double d = Double.parseDouble(s);
            if (d == Math.floor(d)) return String.valueOf((long) d);
            return String.format(java.util.Locale.US, "%.2f", d);
        } catch (Exception e) {
            return s;
        }
    }
}
