package dz.guelma.upp;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;


/**
 * وجبات ONOU/GS كاملة من الهاتف مباشرة، كيما الأصلي (native.js §ONOU/GS):
 * ولاية وإقامة من الوزارة (api-webetu)، جلسة GS من loginpwebetu، وكل طلب
 * GS موقّع HMAC-SHA256 بهيدرز X-Timestamp/X-Nonce/X-Signature على
 * "ts|nonce|body" مع Bearer gs token. لا سر في APK: التوقيع يطلب من
 * خادم المسؤول POST /api/gs/sign بجسم {ts,nonce,body} ويرجع {signature}.
 * عند رفض GS (401/403) يمسح التوكن ويعاد الدخول مرة واحدة ثم يعاد الطلب.
 * الكاش لكل طالب: المعروض يبقى، والفشل لا يمسح شيئا.
 */
public final class Meals {
    private static final String GS = "https://gs-api.onou.dz";
    private static final String PREFS = "upp_meals";
    private static final Object LOCK = new Object();
    private static final SecureRandom RAND = new SecureRandom();

    // مدد الكاش كيما الأصلي: ولاية/إقامة 12 سا، جلسة GS ‏20 سا، مطاعم ساعة.
    private static final long TTL_WILAYA = 12L * 3600 * 1000;
    private static final long TTL_RESIDENCE = 12L * 3600 * 1000;
    private static final long TTL_GS = 20L * 3600 * 1000;
    private static final long TTL_DEPOTS = 3600L * 1000;

    /** نتيجة حجز/إلغاء: المطلوب والمؤكد ومفاتيح المؤكد "yyyy-MM-dd|meal". */
    public static final class Outcome {
        public final int wanted;
        public final int confirmed;
        public final java.util.Set<String> confirmedKeys;
        public final String message;

        Outcome(int wanted, java.util.Set<String> confirmedKeys, String message) {
            this.wanted = wanted;
            this.confirmedKeys = confirmedKeys;
            this.confirmed = confirmedKeys.size();
            this.message = message == null ? "" : message;
        }
    }

    private static final class GsFail extends Exception {
        final String kind; // session | net | server
        GsFail(String kind, String message) { super(message); this.kind = kind; }
    }

    private static final class Ctx {
        String uuid, progres, dia, wilaya, residence, gs;
    }

    private interface GsCall {
        Net.Result run(Ctx c) throws Exception;
    }

    // ===== كاش محلي لكل طالب =====
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static final String CACHE_ALIAS = "upp_meals_key";

    private static String legacyKey(Context c, String name) {
        return Session.uuid(c) + ":" + name;
    }

    /** مفاتيح مهشمة وقيم مشفرة AES-GCM: لا uuid ولا توكن GS صريح في التخزين. */
    private static String key(Context c, String name) {
        return "m_" + Crypto.sha256Hex(Session.uuid(c) + ":" + name);
    }

    private static String cached(Context c, String name) {
        SharedPreferences p = prefs(c);
        String enc = p.getString(key(c, name), null);
        if (enc != null) return Crypto.decrypt(CACHE_ALIAS, enc);
        // ترحيل الكاش الصريح القديم: يشفّر ويمسح فورا
        String legacy = p.getString(legacyKey(c, name), null);
        if (legacy == null) return null;
        long at = p.getLong(legacyKey(c, name) + ":at", 0);
        SharedPreferences.Editor e = p.edit()
                .remove(legacyKey(c, name))
                .remove(legacyKey(c, name) + ":at");
        String migrated = Crypto.encrypt(CACHE_ALIAS, legacy);
        if (migrated != null) {
            e.putString(key(c, name), migrated);
            if (at > 0) e.putLong(key(c, name) + ":at", at);
        }
        e.apply();
        return migrated == null ? null : legacy;
    }

    private static boolean fresh(Context c, String name, long ttl) {
        long at = prefs(c).getLong(key(c, name) + ":at", 0);
        if (at == 0) {
            at = prefs(c).getLong(legacyKey(c, name) + ":at", 0);
            if (at > 0) prefs(c).edit().putLong(key(c, name) + ":at", at)
                    .remove(legacyKey(c, name) + ":at").apply();
        }
        return at > 0 && System.currentTimeMillis() - at < ttl;
    }

    private static void put(Context c, String name, String body) {
        if (body == null) return;
        String enc = Crypto.encrypt(CACHE_ALIAS, body);
        if (enc == null) return; // لا نخزن نصا صريحا بديلا
        prefs(c).edit().putString(key(c, name), enc)
                .putLong(key(c, name) + ":at", System.currentTimeMillis())
                .remove(legacyKey(c, name))
                .remove(legacyKey(c, name) + ":at")
                .apply();
    }

    private static void drop(Context c, String name) {
        prefs(c).edit().remove(key(c, name)).remove(key(c, name) + ":at")
                .remove(legacyKey(c, name))
                .remove(legacyKey(c, name) + ":at").apply();
    }

    /** مسح كاش الوجبات كله عند الخروج من الحساب. */
    public static void clear(Context c) {
        prefs(c).edit().clear().apply();
    }

    private static void setError(Context c, String kind) {
        // مشفر كيما باقي الكاش: كتابته صريحا كانت تخلي lastError
        // يقرأه بـcached المشفر فيفشل الفك ويرجع فارغا دائما،
        // فالخطأ يختفي وتظهر «لا مطاعم منشورة» صامتة.
        if (kind == null || kind.isEmpty()) drop(c, "gsErr");
        else put(c, "gsErr", kind);
    }

    /** آخر خطأ: "" أو session أو net أو server. */
    public static String lastError(Context c) {
        String e = cached(c, "gsErr");
        return e == null ? "" : e;
    }

    /** التوقيع من الخادم، فلا سر محلي يلزم: مضبوط دائما. */
    public static boolean configured() {
        return true;
    }

    // ===== ولاية وإقامة من الوزارة =====
    public static String wilaya(Context c) {
        String w = cached(c, "gsWilaya");
        if (w != null && !w.trim().isEmpty()) return w.trim();
        JSONObject o = Services.obj(c, "wilaya");
        w = Store.pick(o, "idWilaya", "wilaya", "idWillaya", "codeWilaya", "code", "id");
        if (!w.isEmpty()) return w;
        String raw = Store.cached(c, "wilaya");
        if (raw != null && raw.trim().matches("\\d+")) return raw.trim();
        return "";
    }

    public static String residenceId(Context c) {
        String r = cached(c, "gsResidence");
        if (r != null && !r.trim().isEmpty()) return r.trim();
        return Services.residenceId(Services.residence(c));
    }

    private static String resolveWilaya(Context c, String dia) {
        String hit = cached(c, "gsWilaya");
        if (hit != null && !hit.isEmpty() && fresh(c, "gsWilaya", TTL_WILAYA)) return hit;
        try {
            Net.Result r = Net.get(c, "/wilayaInscription/" + dia);
            if (r.code == 200) {
                String w = parseWilaya(r.body);
                if (!w.isEmpty()) {
                    put(c, "gsWilaya", w);
                    return w;
                }
            }
        } catch (Exception ignored) { }
        if (hit != null && !hit.isEmpty()) return hit; // كاش قديم خير من لا شيء
        String w = wilaya(c);
        if (!w.isEmpty()) put(c, "gsWilaya", w);
        return w;
    }

    private static String parseWilaya(String body) {
        if (body == null) return "";
        try {
            Object o = new org.json.JSONTokener(body.trim()).nextValue();
            if (o instanceof JSONArray && ((JSONArray) o).length() > 0)
                o = ((JSONArray) o).opt(0);
            if (o instanceof JSONObject)
                return Store.pick((JSONObject) o,
                        "idWilaya", "wilaya", "idWillaya", "codeWilaya", "code", "id");
            if (o != null && o != JSONObject.NULL) return String.valueOf(o).trim();
        } catch (Exception ignored) { }
        return "";
    }

    private static String resolveResidence(Context c, String uuid) {
        String hit = cached(c, "gsResidence");
        if (hit != null && !hit.isEmpty() && fresh(c, "gsResidence", TTL_RESIDENCE)) return hit;
        try {
            Net.Result r = Net.get(c, "/bac/" + uuid + "/demandesHebregement");
            if (r.code == 200) {
                String res = parseResidence(r.body);
                if (!res.isEmpty()) {
                    put(c, "gsResidence", res);
                    return res;
                }
            }
        } catch (Exception ignored) { }
        if (hit != null && !hit.isEmpty()) return hit;
        String res = Services.residenceId(Services.residence(c));
        if (!res.isEmpty()) put(c, "gsResidence", res);
        return res;
    }

    /** طلب السنة الجارية أولا (idAnneeAcademique فيه السنة)، وإلا الأول. */
    private static String parseResidence(String body) {
        JSONArray items = Store.arr(body);
        String year = String.valueOf(Calendar.getInstance().get(Calendar.YEAR));
        JSONObject picked = null;
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            if (Store.pick(it, "idAnneeAcademique").contains(year)) { picked = it; break; }
        }
        if (picked == null && items.length() > 0) picked = items.optJSONObject(0);
        if (picked == null) return "";
        return Store.pick(picked, "idResidance", "idResidence", "residenceId", "id");
    }

    // ===== جلسة GS الموقعة =====
    private static Ctx ctx(Context c) throws GsFail {
        Ctx x = new Ctx();
        x.uuid = Session.uuid(c);
        x.progres = Session.token(c);
        if (x.uuid.isEmpty() || x.progres.isEmpty())
            throw new GsFail("session", "لا جلسة");
        // dia من claims التوكن كيما الأصلي، والبطاقة احتياط.
        x.dia = Net.diaFromToken(x.progres);
        if (x.dia == null || x.dia.trim().isEmpty()) x.dia = Identity.dia(c);
        if (x.dia == null || x.dia.trim().isEmpty())
            throw new GsFail("session", "لا dia");
        x.dia = x.dia.trim();
        x.wilaya = resolveWilaya(c, x.dia);
        x.residence = resolveResidence(c, x.uuid);
        if (x.wilaya.isEmpty() || x.residence.isEmpty())
            throw new GsFail("net", "لا ولاية أو إقامة");
        String hit = cached(c, "gsToken");
        String fp = fingerprint(x.progres);
        if (hit != null && !hit.isEmpty() && fresh(c, "gsToken", TTL_GS)
                && fp.equals(cached(c, "gsFor"))) {
            x.gs = hit;
        } else {
            x.gs = loginFresh(c, x);
        }
        return x;
    }

    private static String loginFresh(Context c, Ctx x) throws GsFail {
        JSONObject body = new JSONObject();
        try {
            body.put("uuid", x.uuid);
            body.put("wilaya", numOrString(x.wilaya));
            body.put("residence", numOrString(x.residence));
            body.put("token", x.progres);
        } catch (Exception e) {
            throw new GsFail("net", "");
        }
        Net.Result r;
        try {
            r = gsFetch(c, "POST", "/api/loginpwebetu", null, body, null);
        } catch (Exception e) {
            throw new GsFail("net", "");
        }
        if (r.code == 401 || r.code == 403) {
            // GS يرفض توكن Progres المنتهي: الحل دخول جديد، لا إعادة محاولة.
            drop(c, "gsToken");
            throw new GsFail("session", serverMessage(r));
        }
        if (r.code < 200 || r.code >= 300)
            throw new GsFail("server", serverMessage(r));
        String gs = Store.pick(r.json(), "token", "access_token");
        if (gs.isEmpty()) throw new GsFail("server", serverMessage(r));
        put(c, "gsToken", gs);
        put(c, "gsFor", fingerprint(x.progres));
        return gs;
    }

    /** تنفيذ طلب GS؛ عند 401/403 مسح التوكن وإعادة دخول مرة واحدة وإعادة الطلب. */
    private static Net.Result withRefresh(Context c, GsCall call) throws Exception {
        Ctx x = ctx(c);
        Net.Result r = call.run(x);
        if (r.code == 401 || r.code == 403) {
            drop(c, "gsToken");
            x.gs = loginFresh(c, x);
            r = call.run(x);
        }
        return r;
    }

    /**
     * طلب GS موقّع بتوقيع الخادم. ينادى من الخلفية فقط: يطلب التوقيع
     * من POST {Stats.serverUrl}/api/gs/sign بجسم {ts,nonce,body}
     * ويرجع {signature}، بلا أي سر محلي في APK.
     */
    private static Net.Result gsFetch(Context c, String method, String path,
                                      Map<String, String> params, JSONObject body,
                                      String gsToken) throws Exception {
        String bodyStr = body == null ? "" : body.toString();
        StringBuilder url = new StringBuilder(GS).append(path);
        if (params != null && !params.isEmpty()) {
            url.append('?');
            boolean first = true;
            for (Map.Entry<String, String> e : params.entrySet()) {
                if (!first) url.append('&');
                first = false;
                url.append(enc(e.getKey())).append('=').append(enc(e.getValue()));
            }
        }
        String ts = String.valueOf(System.currentTimeMillis() / 1000);
        String nonce = hexRand(16);
        Map<String, String> h = new LinkedHashMap<>();
        h.put("X-Timestamp", ts);
        h.put("X-Nonce", nonce);
        h.put("X-Signature", serverSignature(c, ts, nonce, bodyStr));
        if (gsToken != null && !gsToken.isEmpty())
            h.put("Authorization", "Bearer " + gsToken);
        return Net.request(method, url.toString(),
                bodyStr.isEmpty() ? null : bodyStr,
                bodyStr.isEmpty() ? null : "application/json", h);
    }

    private static Map<String, String> ctxParams(Ctx x) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("uuid", x.uuid);
        p.put("wilaya", x.wilaya);
        p.put("residence", x.residence);
        p.put("token", x.gs);
        return p;
    }

    private static JSONObject ctxBody(Ctx x) throws Exception {
        JSONObject b = new JSONObject();
        b.put("uuid", x.uuid);
        b.put("wilaya", numOrString(x.wilaya));
        b.put("residence", numOrString(x.residence));
        b.put("token", x.gs);
        return b;
    }

    /** توقيع GS من خادم المسؤول؛ فشله فشل خادم نظيف بلا طلب GS. */
    private static String serverSignature(Context c, String ts, String nonce,
                                          String bodyStr) throws Exception {
        String base = Stats.serverUrl(c);
        if (base == null || base.isEmpty()) throw new GsFail("server", "");
        JSONObject req = new JSONObject();
        req.put("ts", ts);
        req.put("nonce", nonce);
        req.put("body", bodyStr);
        Net.Result r = Net.request("POST", base + "/api/gs/sign",
                req.toString(), "application/json");
        String sig = r.code >= 200 && r.code < 300
                ? Store.pick(r.json(), "signature") : "";
        if (sig.isEmpty()) throw new GsFail("server", "");
        return sig;
    }

    private static String hexRand(int n) {
        byte[] b = new byte[n];
        RAND.nextBytes(b);
        return hex(b);
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte v : b) sb.append(String.format("%02x", v & 0xff));
        return sb.toString();
    }

    private static String fingerprint(String token) {
        try {
            return hex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }

    private static Object numOrString(String s) {
        if (s != null && s.trim().matches("-?\\d+")) {
            try { return Long.parseLong(s.trim()); } catch (Exception ignored) { }
        }
        return s == null ? "" : s;
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8.name());
    }

    private static String serverMessage(Net.Result r) {
        if (r == null) return "";
        String m = Store.pick(r.json(), "message", "error");
        return m.startsWith("status-") ? "" : m;
    }

    private static String errorKindFor(int code) {
        return (code == 401 || code == 403) ? "session" : "server";
    }

    // ===== المطاعم والحجوزات =====
    public static void refresh(Context c) {
        synchronized (LOCK) {
            if (fetchDepots(c, false)) {
                fetchReservations(c);
            } else {
                String e = lastError(c);
                // جلسة ميتة: لا نكرر نفس الفشل على الحجوزات.
                if (!"session".equals(e)) fetchReservations(c);
            }
        }
    }

    public static void refreshForce(Context c) {
        synchronized (LOCK) {
            fetchDepots(c, true);
            fetchReservations(c);
        }
    }

    private static boolean fetchDepots(Context c, boolean force) {
        if (!force && fresh(c, "depots", TTL_DEPOTS) && depots(c).length() > 0)
            return true;
        try {
            Net.Result r = withRefresh(c, x ->
                    gsFetch(c, "GET", "/api/getdepotres", ctxParams(x), null, x.gs));
            if (r.code >= 200 && r.code < 300) {
                JSONArray out = new JSONArray();
                JSONArray raw = unwrapList(r.body, "depots");
                for (int i = 0; i < raw.length(); i++) {
                    JSONObject d = normDepot(raw.optJSONObject(i));
                    if (d != null) out.put(d);
                }
                put(c, "depots", out.toString());
                setError(c, "");
                return true;
            }
            setError(c, errorKindFor(r.code));
        } catch (GsFail e) {
            setError(c, e.kind);
        } catch (Exception e) {
            setError(c, "net");
        }
        return false;
    }

    private static boolean fetchReservations(Context c) {
        try {
            Net.Result r = withRefresh(c, x -> {
                Map<String, String> p = ctxParams(x);
                p.put("page", "1");
                return gsFetch(c, "GET", "/api/meal-reservations/student", p, null, x.gs);
            });
            if (r.code >= 200 && r.code < 300) {
                List<JSONObject> rows = new ArrayList<>();
                JSONArray raw = unwrapReservations(r.body);
                for (int i = 0; i < raw.length(); i++) {
                    JSONObject o = normReservation(raw.optJSONObject(i));
                    if (o != null) rows.add(o);
                }
                Collections.sort(rows, new Comparator<JSONObject>() {
                    @Override public int compare(JSONObject a, JSONObject b) {
                        return a.optString("date_reserve")
                                .compareTo(b.optString("date_reserve"));
                    }
                });
                JSONArray out = new JSONArray();
                for (JSONObject o : rows) out.put(o);
                put(c, "reservations", out.toString());
                setError(c, "");
                return true;
            }
            setError(c, errorKindFor(r.code));
        } catch (GsFail e) {
            setError(c, e.kind);
        } catch (Exception e) {
            setError(c, "net");
        }
        return false;
    }

    /** قائمة من رد قد يكون مصفوفة أو {data|items|results|depots:[...]}. */
    private static JSONArray unwrapList(String body, String extraKey) {
        if (body == null) return new JSONArray();
        try {
            Object o = new org.json.JSONTokener(body.trim()).nextValue();
            if (o instanceof JSONArray) return (JSONArray) o;
            if (o instanceof JSONObject) {
                JSONObject j = (JSONObject) o;
                String[] keys = {extraKey, "data", "items", "results", "depots"};
                for (String k : keys) {
                    if (k == null) continue;
                    JSONArray a = j.optJSONArray(k);
                    if (a != null) return a;
                }
            }
        } catch (Exception ignored) { }
        return new JSONArray();
    }

    /** حجوزاتي: مصفوفة أو {data:[...]} أو {data:{data:[...]}}. */
    private static JSONArray unwrapReservations(String body) {
        if (body == null) return new JSONArray();
        try {
            Object o = new org.json.JSONTokener(body.trim()).nextValue();
            if (o instanceof JSONArray) return (JSONArray) o;
            if (o instanceof JSONObject) {
                Object inner = ((JSONObject) o).opt("data");
                if (inner instanceof JSONArray) return (JSONArray) inner;
                if (inner instanceof JSONObject) {
                    JSONArray a = ((JSONObject) inner).optJSONArray("data");
                    if (a != null) return a;
                }
            }
        } catch (Exception ignored) { }
        return new JSONArray();
    }

    private static JSONObject normDepot(JSONObject d) {
        if (d == null || d.opt("id") == null || d.opt("id") == JSONObject.NULL) return null;
        JSONObject o = new JSONObject();
        try {
            o.put("id", d.opt("id"));
            o.put("nameAR", Store.pick(d, "nameAR", "name_ar", "name"));
            o.put("nameFR", Store.pick(d, "nameFR", "name_fr"));
            o.put("nameEN", Store.pick(d, "nameEN", "name_en"));
            o.put("isRu", truthy(d.opt("isRu")) ? 1 : 0);
            o.put("breakfast", truthy(d.opt("breakfast")));
            o.put("lunch", truthy(d.opt("lunch")));
            o.put("dinner", truthy(d.opt("dinner")));
        } catch (Exception ignored) { }
        return o;
    }

    private static JSONObject normReservation(JSONObject it) {
        if (it == null) return null;
        JSONObject o = new JSONObject();
        try {
            if (it.opt("id") != null) o.put("id", it.opt("id"));
            String date = Store.pick(it, "date_reserve", "date");
            o.put("date_reserve", date.length() > 10 ? date.substring(0, 10) : date);
            o.put("mealtype_fr", Store.pick(it, "mealtype_fr", "menu_type", "type"));
            if (it.opt("idDepot") != null) o.put("idDepot", it.opt("idDepot"));
            o.put("depot_fr", Store.pick(it, "depot_fr", "depot", "restaurant"));
            Object cd = it.has("candelete") ? it.opt("candelete") : it.opt("canDelete");
            if (cd != null && cd != JSONObject.NULL) o.put("candelete", cd);
        } catch (Exception ignored) { }
        return o;
    }

    private static boolean truthy(Object v) {
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).doubleValue() != 0;
        String s = v == null ? "" : String.valueOf(v).trim();
        return "true".equalsIgnoreCase(s) || "1".equals(s);
    }

    public static JSONArray depots(Context c) {
        JSONArray a = Store.arr(cached(c, "depots"));
        if (a.length() == 0) a = Store.arr(Store.cached(c, "depots")); // كاش النسخة القديمة
        return a;
    }

    public static JSONArray reservations(Context c) {
        JSONArray a = Store.arr(cached(c, "reservations"));
        if (a.length() == 0) a = Store.arr(Store.cached(c, "reservations"));
        return a;
    }

    public static boolean connected(Context c) {
        String t = cached(c, "gsToken");
        return (t != null && !t.trim().isEmpty())
                || depots(c).length() > 0 || reservations(c).length() > 0;
    }

    // ===== الحجز والإلغاء =====
    /**
     * حجز وجبات: selections مفاتيح "yyyy-MM-dd|meal" (meal ‏1 فطور، 2 غداء، 3 عشاء)،
     * التواريخ من غد فصاعدا فقط. يرسل طلبا لكل نوع وجبة (details مصفوفة
     * نصوص JSON كيما الأصلي) ثم يتحقق من قائمة حجوزاتي الحية.
     */
    public static Outcome reserve(Context c, String depotId,
                                  java.util.Set<String> selections) {
        java.util.Set<String> none = new LinkedHashSet<>();
        if (depotId == null || depotId.trim().isEmpty()
                || selections == null || selections.isEmpty())
            return new Outcome(0, none, "");
        String tomorrow = datePlus(1);
        Map<Integer, java.util.Set<String>> byMeal = new TreeMap<>();
        java.util.Set<String> wanted = new LinkedHashSet<>();
        for (String sel : selections) {
            if (sel == null) continue;
            int bar = sel.lastIndexOf('|');
            if (bar < 0) continue;
            String date = sel.substring(0, bar).trim();
            int meal;
            try { meal = Integer.parseInt(sel.substring(bar + 1).trim()); }
            catch (Exception e) { continue; }
            if (meal < 1 || meal > 3) continue;
            if (!date.matches("\\d{4}-\\d{2}-\\d{2}") || date.compareTo(tomorrow) < 0)
                continue; // اليوم والسابق مرفوضان
            if (!byMeal.containsKey(meal)) byMeal.put(meal, new TreeSet<String>());
            if (byMeal.get(meal).add(date)) wanted.add(date + "|" + meal);
        }
        if (wanted.isEmpty()) return new Outcome(0, none, "");

        synchronized (LOCK) {
            String message = "";
            java.util.Set<String> sentOk = new LinkedHashSet<>();
            for (Map.Entry<Integer, java.util.Set<String>> g : byMeal.entrySet()) {
                final int meal = g.getKey();
                final List<String> dates = new ArrayList<>(g.getValue());
                try {
                    Net.Result r = withRefresh(c, x -> {
                        JSONArray details = new JSONArray();
                        for (String d : dates) {
                            JSONObject one = new JSONObject();
                            one.put("date_reserve", d);
                            one.put("menu_type", meal);
                            one.put("idDepot", numOrString(depotId.trim()));
                            details.put(one.toString());
                        }
                        JSONObject body = ctxBody(x);
                        body.put("details", details);
                        return gsFetch(c, "POST", "/api/reservemeal", null, body, x.gs);
                    });
                    if (r.code >= 200 && r.code < 300) {
                        for (String d : dates) sentOk.add(d + "|" + meal);
                    } else {
                        setError(c, errorKindFor(r.code));
                        if (message.isEmpty()) message = serverMessage(r);
                    }
                } catch (GsFail e) {
                    setError(c, e.kind);
                    if (message.isEmpty() && e.getMessage() != null) message = e.getMessage();
                } catch (Exception e) {
                    setError(c, "net");
                }
            }
            // التحقق من قائمة حجوزاتي الحية، لا من شكل رد الحجز.
            java.util.Set<String> confirmed = new LinkedHashSet<>();
            if (fetchReservations(c)) {
                JSONArray fresh = reservations(c);
                for (String w : wanted) {
                    int bar = w.lastIndexOf('|');
                    String date = w.substring(0, bar);
                    int meal = Integer.parseInt(w.substring(bar + 1));
                    for (int i = 0; i < fresh.length(); i++) {
                        JSONObject o = fresh.optJSONObject(i);
                        if (o == null) continue;
                        if (date.equals(o.optString("date_reserve"))
                                && reservationMealId(o) == meal) {
                            confirmed.add(w);
                            break;
                        }
                    }
                }
            } else {
                confirmed.addAll(sentOk);
            }
            if (!confirmed.isEmpty()) setError(c, "");
            return new Outcome(wanted.size(), confirmed, message);
        }
    }

    /** إلغاء حجز واحد (نهائي). يحدث الكاش فورا ثم يعيد جلب حجوزاتي. */
    public static Outcome cancel(Context c, String reservationId) {
        java.util.Set<String> none = new LinkedHashSet<>();
        if (reservationId == null || reservationId.trim().isEmpty())
            return new Outcome(0, none, "");
        synchronized (LOCK) {
            try {
                Net.Result r = withRefresh(c, x -> gsFetch(c, "DELETE",
                        "/api/reservemeal/" + enc(reservationId.trim()),
                        null, ctxBody(x), x.gs));
                if (r.code >= 200 && r.code < 300) {
                    removeFromCache(c, reservationId.trim());
                    fetchReservations(c);
                    setError(c, "");
                    java.util.Set<String> ok = new LinkedHashSet<>();
                    ok.add(reservationId.trim());
                    return new Outcome(1, ok, serverMessage(r));
                }
                setError(c, errorKindFor(r.code));
                return new Outcome(1, none, serverMessage(r));
            } catch (GsFail e) {
                setError(c, e.kind);
                return new Outcome(1, none, e.getMessage() == null ? "" : e.getMessage());
            } catch (Exception e) {
                setError(c, "net");
                return new Outcome(1, none, "");
            }
        }
    }

    private static void removeFromCache(Context c, String id) {
        JSONArray cur = reservations(c);
        JSONArray out = new JSONArray();
        for (int i = 0; i < cur.length(); i++) {
            JSONObject o = cur.optJSONObject(i);
            if (o == null) continue;
            if (id.equals(Store.pick(o, "id"))) continue;
            out.put(o);
        }
        put(c, "reservations", out.toString());
    }

    // ===== مساعدات عرض =====
    public static String mealName(int meal) {
        switch (meal) {
            case 1: return "فطور الصباح";
            case 2: return "الغداء";
            case 3: return "العشاء";
            default: return "وجبة";
        }
    }

    public static String mealSlot(int meal) {
        switch (meal) {
            case 1: return "06:30 – 09:30";
            case 2: return "11:30 – 14:30";
            case 3: return "18:30 – 20:45";
            default: return "";
        }
    }

    /** نوع الوجبة من اسمها الفرنسي في حجوزاتي، أو 0 إن لم يعرف. */
    public static int mealIdFromFr(String fr) {
        String f = fr == null ? "" : fr.toLowerCase(java.util.Locale.ROOT);
        if (f.contains("petit") || f.contains("break") || f.contains("matin")
                || f.contains("فطور")) return 1;
        if (f.contains("déj") || f.contains("dej") || f.contains("lunch")
                || f.contains("midi") || f.contains("غداء")) return 2;
        if (f.contains("dîn") || f.contains("din") || f.contains("supper")
                || f.contains("dinner") || f.contains("soir") || f.contains("عشاء")) return 3;
        return 0;
    }

    public static int reservationMealId(JSONObject o) {
        if (o == null) return 0;
        String fr = Store.pick(o, "mealtype_fr", "menu_type", "type");
        if (fr.matches("[123]")) return Integer.parseInt(fr);
        return mealIdFromFr(fr);
    }

    public static String depotName(JSONObject d) {
        String n = Store.pick(d, "nameAR", "name_ar", "name", "depot_fr", "nom", "libelle");
        if (!n.isEmpty()) return n;
        n = Store.pick(d, "nameFR", "name_fr", "nameEN", "name_en");
        return n.isEmpty() ? "مطعم" : n;
    }

    public static String depotLatin(JSONObject d) {
        String ar = Store.pick(d, "nameAR", "name_ar", "name");
        String fr = Store.pick(d, "nameFR", "name_fr", "nameEN", "name_en");
        return (!ar.isEmpty() && !fr.isEmpty() && !ar.equals(fr)) ? fr : "";
    }

    public static boolean serves(JSONObject d, int meal) {
        if (d == null) return false;
        String k = meal == 1 ? "breakfast" : meal == 2 ? "lunch" : "dinner";
        return truthy(d.opt(k));
    }

    public static boolean isResidenceDepot(JSONObject d) {
        return d != null && truthy(d.opt("isRu"));
    }

    /** قابل للإلغاء ما لم يقل الخادم صراحة لا (كيما الأصلي). */
    public static boolean canDelete(JSONObject o) {
        if (o == null) return false;
        Object v = o.has("candelete") ? o.opt("candelete") : o.opt("canDelete");
        if (v == null || v == JSONObject.NULL) return true;
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).doubleValue() != 0;
        return !"false".equalsIgnoreCase(String.valueOf(v).trim())
                && !"0".equals(String.valueOf(v).trim());
    }

    /** تاريخ بعد n يوم بصيغة yyyy-MM-dd (محلي). */
    public static String datePlus(int days) {
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_YEAR, days);
        return String.format(java.util.Locale.US, "%04d-%02d-%02d",
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH));
    }
}
