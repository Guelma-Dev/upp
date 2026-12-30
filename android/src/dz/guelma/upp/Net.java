package dz.guelma.upp;

import android.content.Context;
import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * شبكة أصلية: من الهاتف للوزارة مباشرة (docs/api-map.md).
 * الدخول progres.mesrs.dz، البيانات api-webetu.mesrs.dz/api/infos.
 */
public final class Net {
    private static final String LOGIN_URL = "https://progres.mesrs.dz/api/authentication/v1/";
    private static final String BASE = "https://api-webetu.mesrs.dz/api/infos";
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";

    public static final class Result {
        public final int code;
        public final String body;
        Result(int code, String body) { this.code = code; this.body = body; }
        public JSONObject json() {
            try { return new JSONObject(body); } catch (Exception e) { return new JSONObject(); }
        }
    }

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    /** دخول Progres: يرجع {token, uuid, etablissementId, userName}. */
    public static Result login(String user, String pass) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(LOGIN_URL).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", UA);
        JSONObject body = new JSONObject();
        body.put("username", user);
        body.put("password", pass);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = conn.getResponseCode();
        String text = read(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
        conn.disconnect();
        return new Result(code, text);
    }

    /** جلب بيانات api-webetu بهيدرز الجلسة (api-map.md §0). بلا إعادة uuid. */
    public static Result get(Context c, String path) throws Exception {
        return get(c, path, null, false);
    }

    /**
     * كما native.js حرفيا: مسارات academic فقط تعاود على 404 بإضافة /{uuid}
     * (ما عدا banner)، وx-dia-id هو dia الطلب إن وُجد وإلا أول claims.dias.
     * مسارات progres (cards/bilans/exams/cc/annual/me) بلا إعادة uuid.
     */
    public static Result get(Context c, String path, String dia, boolean uuidRetry)
            throws Exception {
        Result r = rawGet(c, path, dia);
        if (r.code == 401 && relogin(c)) r = rawGet(c, path, dia);
        if (uuidRetry && r.code == 404) {
            Result retry = rawGet(c, path + "/" + Session.uuid(c), dia);
            if (retry.code == 200) return retry;
            return retry.code == 404 ? r : retry;
        }
        return r;
    }

    private static Result rawGet(Context c, String path, String dia) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(BASE + path).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", UA);
        String token = Session.token(c);
        conn.setRequestProperty("Authorization", token);
        JSONObject claims = claims(token);
        String ind = claims.optString("idIndividu", "");
        if (!ind.isEmpty()) conn.setRequestProperty("x-ind-id", ind);
        String d = dia != null && !dia.trim().isEmpty() ? dia.trim() : diaFromToken(token);
        if (!d.isEmpty() && d.length() <= 40) conn.setRequestProperty("x-dia-id", d);
        int code = conn.getResponseCode();
        String text = read(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
        conn.disconnect();
        return new Result(code, text);
    }

    /** إعادة دخول صامتة من خزنة «تذكرني» عند انتهاء الجلسة (بلا refresh token عند الوزارة). */
    public static synchronized boolean relogin(Context c) {
        String[] vault = Session.readVault(c);
        if (vault == null) return false;
        try {
            Result r = login(vault[0], vault[1]);
            if (r.code == 200 && !r.json().optString("token").isEmpty()) {
                Session.save(c, r.json());
                return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    /** أول dia من claims.dias في JWT (قد تكون قائمة أو نصا مفصولا بفواصل). */
    public static String diaFromToken(String token) {
        JSONObject claims = claims(token);
        org.json.JSONArray dias = claims.optJSONArray("dias");
        if (dias != null && dias.length() > 0) {
            JSONObject first = dias.optJSONObject(0);
            return first != null ? first.optString("id", dias.optString(0)) : dias.optString(0);
        }
        Object v = claims.opt("dias");
        String raw = v == null || v == JSONObject.NULL ? "" : String.valueOf(v);
        int comma = raw.indexOf(',');
        return (comma > 0 ? raw.substring(0, comma) : raw).trim();
    }

    public static final class Bytes {
        public final int code;
        public final byte[] data;
        Bytes(int code, byte[] data) { this.code = code; this.data = data; }
    }

    /** صورة الطالب الخام من progres.mesrs.dz (api-map.md §4) مع كود HTTP. */
    public static Bytes photoFetch(Context c) {
        return authBytes(c, "https://progres.mesrs.dz/api/infos/image/" + Session.uuid(c), true);
    }

    public static byte[] photoBytes(Context c) {
        Bytes b = photoFetch(c);
        return b.code >= 200 && b.code < 300 ? b.data : null;
    }

    /** شعار المؤسسة: GET progres/api/infos/logoEtablissement/{etabId} (native.js _routeLogo). */
    public static Bytes logoFetch(Context c) {
        String etab = Session.etab(c);
        if (!etab.matches("\\d+")) return new Bytes(400, null);
        return authBytes(c,
                "https://progres.mesrs.dz/api/infos/logoEtablissement/" + etab, true);
    }

    private static Bytes authBytes(Context c, String url, boolean retry401) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("Authorization", Session.token(c));
            conn.setRequestProperty("User-Agent", UA);
            int code = conn.getResponseCode();
            if (code == 401 && retry401 && relogin(c)) {
                conn.disconnect();
                return authBytes(c, url, false);
            }
            if (code < 200 || code >= 300) { conn.disconnect(); return new Bytes(code, null); }
            try (InputStream in = conn.getInputStream();
                 java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                conn.disconnect();
                return new Bytes(code, out.toByteArray());
            }
        } catch (Exception e) {
            return new Bytes(0, null);
        }
    }

    /** صورة QR تولد محليا (Qr.java): لا uuid يخرج لأي خدمة خارجية. */
    public static byte[] qrBytes(String data) {
        return qrBytes(data, 220);
    }

    public static byte[] qrBytes(String data, int size) {
        return Qr.png(data, size);
    }

    /**
     * سيرفر جامعة قالمة يقدم سلسلة شهادات ناقصة (intermediate غائب):
     * موثق في خلفية الأصلي pms_service.py حيث verify=False لهذا الهوست
     * حصرا. تحقق أندرويد القياسي يرفض الاتصال (SSLHandshakeException)
     * فتفشل جامعتي كلها رغم صحة المسار والحقول. الحل كيما الأصلي:
     * لهذا الهوست فقط، جرّب التحقق القياسي أولا، وإن فشل بسبب السلسلة
     * اقبل فقط شهادة صالحة التاريخ تحمل اسم الهوست وموقعة بمفتاح وسيط Let's Encrypt مثبت،
     * مع بقاء تحقق اسم الهوست الافتراضي كما هو.
     */
    private static javax.net.ssl.SSLSocketFactory pmsTlsFactory;

    /**
     * اسم في الشهادة يطابق الهوست بمطابقة TLS القياسية: حرفيا أو
     * نطاق شامل بمستوى واحد (*.univ-guelma.dz يطابق vp.univ-guelma.dz).
     * شهادة الجامعة بنطاق شامل، والفحص الحرفي وحده كان يرفضها فيفشل
     * الربط بـSSLHandshakeException رغم أن محقق اسم الهوست يقبلها.
     */
    private static boolean hostMatches(String pattern, String host) {
        if (pattern == null || host == null) return false;
        String pat = pattern.trim().toLowerCase(java.util.Locale.ROOT);
        String h = host.trim().toLowerCase(java.util.Locale.ROOT);
        if (pat.equals(h)) return true;
        if (!pat.startsWith("*.")) return false;
        String suffix = pat.substring(1); // .univ-guelma.dz
        if (!h.endsWith(suffix)) return false;
        String label = h.substring(0, h.length() - suffix.length());
        return !label.isEmpty() && label.indexOf('.') < 0;
    }

    /** الشهادة تحمل اسم الهوست في SAN (dNSName) أو CN؟ */
    private static boolean certNamesHost(
            java.security.cert.X509Certificate cert, String host) {
        try {
            java.util.Collection<java.util.List<?>> sans =
                    cert.getSubjectAlternativeNames();
            if (sans != null) {
                for (java.util.List<?> san : sans) {
                    if (san != null && san.size() >= 2
                            && Integer.valueOf(2).equals(san.get(0))
                            && hostMatches(String.valueOf(san.get(1)), host))
                        return true;
                }
            }
        } catch (Exception ignored) { }
        try {
            String dn = cert.getSubjectX500Principal().getName();
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?i)(?:^|,)\\s*CN=([^,]+)").matcher(dn);
            if (m.find()) {
                String cn = m.group(1).trim()
                        .replace("\\,", ",").replace("\\\\", "\\");
                if (hostMatches(cn, host)) return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    /**
     * مفاتيح وسيطات Let's Encrypt الحالية (YR1/YR2/YR3، من
     * letsencrypt.org/certificates، صالحة حتى 2028-09-02): شهادة
     * الجامعة *.univ-guelma.dz تصدر منها وتتجدد كل ~90 يوما بمفتاح
     * ورقة جديد، فتثبيت بصمة الورقة يكسر PMS عند كل تجديد، وتثبيت
     * الوسيط يبقى صالحا ويمنع الشهادة الذاتية المزيفة معا.
     */
    private static final String[][] PMS_INTERMEDIATES = {
        {"YR1", "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAoVi8X2xCYgMXvJxNPKp/oF13UMgmPABB07VCLNDtoXmt9luEZNJSBV10VyT1Pz6LD8Zq1d2gc43WNl1AdRrj4sEnazbOiz0nPpmGBp2hui49oZtDIY6wdKeZAi5BbNU20CH6RSBBMLSQ9cXrH8dxdv4PAJ45ssGML68USE3BsjC2a6cAN9L5CgXVIQi5tfNiTPoFZZ3S0OlXqLmmtdV95udWAb5b6e/F49DiCsH0Y00Ag72BVIb1hzynmKe+X0mERBTtsb3BwmpV9ipeBjMLoR/D9cHxHQCWoi5lTmXwY015J5rGelz1nZjJuxc2kioaX29XJBnhMkP531rSdG5uMwIDAQAB"},
        {"YR2", "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA2dC8cAaaaofOJbqjHq1f3ni/310O5i0EL9S56VimW8rxqcesIegH57JQJxensE5HBwPoEjqAb5tw35tOgLhohfikbreHwHKMKpwEEAlvfPkDz/3jr/8LoOyMpODZDsX9iOoNn+eU+pyaDkyxXLpHkavNCRkBGGp/nTxa/ThlIECtoRioDZFvO6WqabDgLlCXK6GIUbeblIrOKmmYq3orHrt9oMwyTQQIirbL3eh1+L9uW6ZETXEvwfxrXPZFW1KQ/tjyz8XXot04pueZOLXwBF8A9qsoj08a0zaupTfgDK+YNnNXTapDk8I8Xlei+ZaT9axomLy50Wj5TqsmUT1vuQIDAQAB"},
        {"YR3", "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAyUtPkMn62ZvFNJ17oCSoPt562h6MSjfTTrBrx0/TbXHYE4Vro+oIswzKp/VUIpcjyfqiiu644ATP1yt6IMetRD24EGPC4lTZ+J7JkdVBVHWpW/3C/5mLV6N5bt6qKe5OjpfqTi875QSDYZfjKu5fVcVAjO9e1KWLpjSsRjUYwCxoOR9egvd1EJVvCoEaVufH2OQXt3C6r9uG2ykRYrG+0vxzwPeu6VuqwDvwxRSm4t+TXxyhBtIyBqsbbG2Gyvv9KntteO6faFDv0jXLmk/aaCxVipnGPdFEdIVysvqokeir+/3uYAivwRpIy1zNQH19QkQ8DoiDz7CvkSTiI9NIpQIDAQAB"},
    };

    /** الورقة موقعة بمفتاح الوسيط المثبت الذي يدعيه مصدرها؟ */
    private static boolean signedByPinnedIntermediate(
            java.security.cert.X509Certificate leaf) {
        try {
            String issuer = leaf.getIssuerX500Principal().getName();
            for (String[] pin : PMS_INTERMEDIATES) {
                if (!issuer.contains("CN=" + pin[0])) continue;
                java.security.PublicKey key = java.security.KeyFactory
                        .getInstance("RSA").generatePublic(
                                new java.security.spec.X509EncodedKeySpec(
                                        Base64.decode(pin[1], Base64.NO_WRAP)));
                leaf.verify(key);
                return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    private static void relaxPmsTls(HttpURLConnection conn, String url) {
        try {
            java.net.URL u = new URL(url);
            if (!"vp.univ-guelma.dz".equalsIgnoreCase(u.getHost())) return;
            if (!(conn instanceof javax.net.ssl.HttpsURLConnection)) return;
            if (pmsTlsFactory == null) {
                javax.net.ssl.TrustManagerFactory tmf =
                        javax.net.ssl.TrustManagerFactory.getInstance(
                                javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
                tmf.init((java.security.KeyStore) null);
                final javax.net.ssl.X509TrustManager def =
                        (javax.net.ssl.X509TrustManager) tmf.getTrustManagers()[0];
                javax.net.ssl.X509TrustManager tm = new javax.net.ssl.X509TrustManager() {
                    public void checkClientTrusted(java.security.cert.X509Certificate[] c,
                                                   String a) { }
                    public void checkServerTrusted(java.security.cert.X509Certificate[] c,
                                                   String a)
                            throws java.security.cert.CertificateException {
                        try { def.checkServerTrusted(c, a); }
                        catch (java.security.cert.CertificateException e) {
                            // سلسلة الجامعة ناقصة (الوسيط غائب): لا نقبل
                            // أي شهادة باسم الجامعة بعد اليوم. نقبل فقط
                            // ورقة صالحة التاريخ، تحمل اسم الهوست، وموقعة
                            // فعلا بمفتاح وسيط Let's Encrypt مثبت داخل
                            // التطبيق (YR1/YR2/YR3، صالحة حتى 2028).
                            // شهادة ذاتية باسم الجامعة ترفض لأن توقيعها
                            // لا يتحقق بأي مفتاح مثبت.
                            if (c == null || c.length == 0) throw e;
                            c[0].checkValidity();
                            if (!certNamesHost(c[0], "vp.univ-guelma.dz"))
                                throw e;
                            if (!signedByPinnedIntermediate(c[0])) throw e;
                        }
                    }
                    public java.security.cert.X509Certificate[] getAcceptedIssuers() {
                        return def.getAcceptedIssuers();
                    }
                };
                javax.net.ssl.SSLContext ctx =
                        javax.net.ssl.SSLContext.getInstance("TLS");
                ctx.init(null, new javax.net.ssl.TrustManager[]{tm}, null);
                pmsTlsFactory = ctx.getSocketFactory();
            }
            ((javax.net.ssl.HttpsURLConnection) conn)
                    .setSSLSocketFactory(pmsTlsFactory);
        } catch (Exception ignored) { }
    }

    /** طلب عام لأي مضيف (PMS/ONOU/نقل/مكتبة) من الهاتف مباشرة. */
    public static Result request(String method, String url, String body,
                                 String contentType) throws Exception {
        return request(method, url, body, contentType, null);
    }

    /** طلب عام بهيدرز إضافية (توقيع GS: X-Timestamp/X-Nonce/X-Signature + Bearer). */
    public static Result request(String method, String url, String body,
                                 String contentType,
                                 java.util.Map<String, String> headers) throws Exception {
        boolean pms = url.contains("vp.univ-guelma.dz");
        return request(method, url, body, contentType, headers,
                pms ? 30000 : 20000, pms ? 45000 : 30000);
    }

    /** طلب بمهلات صريحة (بحث سكريبد: خادم Render المجاني ينام ويستيقظ ببطء). */
    public static Result request(String method, String url, String body,
                                 String contentType,
                                 java.util.Map<String, String> headers,
                                 int connectMs, int readMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        relaxPmsTls(conn, url);
        conn.setRequestMethod(method);
        conn.setConnectTimeout(connectMs);
        conn.setReadTimeout(readMs);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", UA);
        if (headers != null) {
            for (java.util.Map.Entry<String, String> h : headers.entrySet()) {
                if (h.getKey() != null && h.getValue() != null)
                    conn.setRequestProperty(h.getKey(), h.getValue());
            }
        }
        if (body != null) {
            conn.setDoOutput(true);
            if (contentType != null) conn.setRequestProperty("Content-Type", contentType);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = conn.getResponseCode();
        String text = read(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
        conn.disconnect();
        return new Result(code, text);
    }

    public static Result postForm(String url, String form) throws Exception {
        return request("POST", url, form, "application/x-www-form-urlencoded");
    }

    /** نموذج لخادم بطيء (PMS الجامعة يعلق كثيرا): مهلات الأصلي 30/45 وأطول، وإغلاق الاتصال. */
    public static Result postFormSlow(String url, String form) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        relaxPmsTls(conn, url);
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(30000);
        conn.setReadTimeout(60000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Connection", "close");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(form.getBytes(StandardCharsets.UTF_8));
        }
        int code = conn.getResponseCode();
        String text = read(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
        conn.disconnect();
        return new Result(code, text);
    }

    public static Result postJson(String url, JSONObject body) throws Exception {
        return request("POST", url, body.toString(), "application/json");
    }

    public static Result getAbs(String url) throws Exception {
        return request("GET", url, null, null);
    }

    /** POST على api-webetu بهيدرز الجلسة (تجديد إقامة/طعن). */
    public static Result postApi(Context c, String path) throws Exception {
        return postApi(c, path, null, true);
    }

    public static Result postApi(Context c, String path, String dia) throws Exception {
        return postApi(c, path, dia, true);
    }

    private static Result postApi(Context c, String path, String dia, boolean retry401)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(BASE + path).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", UA);
        String token = Session.token(c);
        conn.setRequestProperty("Authorization", token);
        JSONObject claims = claims(token);
        String ind = claims.optString("idIndividu", "");
        if (!ind.isEmpty()) conn.setRequestProperty("x-ind-id", ind);
        String d = dia != null && !dia.trim().isEmpty() ? dia.trim() : diaFromToken(token);
        if (!d.isEmpty() && d.length() <= 40) conn.setRequestProperty("x-dia-id", d);
        int code = conn.getResponseCode();
        String text = read(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
        conn.disconnect();
        if (code == 401 && retry401 && relogin(c)) return postApi(c, path, dia, false);
        return new Result(code, text);
    }

    private static JSONObject claims(String token) {
        try {
            String[] parts = token.split("\\.");
            String payload = new String(Base64.decode(parts[1],
                    Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP), StandardCharsets.UTF_8);
            return new JSONObject(payload);
        } catch (Exception e) {
            return new JSONObject();
        }
    }
}
