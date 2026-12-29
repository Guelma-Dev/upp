package dz.guelma.upp;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * جامعتي قالمة PMS + النقل الحي + مكتبة DSpace (api-map.md §7/§8/§9)
 * من الهاتف مباشرة، بكاش وفشل نظيف.
 * فصل صارم (تصحيح محمد 2026-12-27): جامعتي = PMS فقط، منفصلة كليا
 * عن بروغرس — تخصص/فوج/غيابات/رزنامة/موديولات/امتحانات/أخبار/قاعات/
 * مشرف/تربص/مناقشة/تنبيهات/ملفي كلها من PMS، صفر بروغرس فيها.
 * حساب PMS هو حساب بروغرس نفسه بكلمة السر نفسها، ورقم التسجيل
 * يتحول: 2025... تصير 2525... (سنة التسجيل مكررة، كيما مثال
 * الموقع الرسمي 2424...). الربط اليدوي يبقى احتياطا.
 * مكتبة Moodle بتوكن مضمن في الأصلي لا تنقل؛ DSpace العام هو المسار.
 */
public final class Campus {
    private static final String PMS = "https://vp.univ-guelma.dz/pms/endpoints";
    private static final String BUS = "https://mybus.mesrs.dz";
    public static final String[] PMS_ENDPOINTS = {
            "get_dashboard_data", "api_student_profile", "get_student_modules",
            "get_group_schedule", "get_student_absences", "get_student_exams",
            "get_tutoring", "get_student_stage", "get_student_defense",
            "get_occupancy_data", "get_news", "get_announcements",
            "get_all_notifications"
    };

    private static String enc(String s) {
        try {
            // encodeURIComponent في الأصلي: المسافة %20 لا + (مهم في مسار searchlines)
            return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8.name())
                    .replace("+", "%20");
        } catch (Exception e) { return ""; }
    }

    /** آخر سبب فشل جامعتي الحقيقي، يظهر للمستخدم بدل «تعذر» عامة. */
    public static String pmsError(Context c) {
        String e = Store.cached(c, "pmsError");
        return e == null ? "" : e.trim();
    }

    private static void setPmsError(Context c, String msg) {
        Store.put(c, "pmsError", msg == null ? "" : msg);
    }

    /**
     * محلل رد دخول PMS كيما sec-campus حرفيا:
     * النجاح {status:"success", data:{Id|student_id}} فقط.
     */
    static String parseLogin(JSONObject j) {
        if (j == null || !"success".equalsIgnoreCase(j.optString("status").trim()))
            return "";
        JSONObject data = j.optJSONObject("data");
        String sid = data == null ? "" : Store.pick(data, "Id", "student_id");
        return sid.matches("\\d+") ? sid : "";
    }

    /**
     * رقم تسجيل بروغرس إلى اسم مستخدم PMS: سنة التسجيل مكررة.
     * 2025... ← 2525...، و2424... تبقى كما هي (تحويل ثابت لا يتغير
     * بتكراره). غير الرقمي أو القصير يرجع كما هو.
     */
    public static String pmsUsername(String progres) {
        String u = progres == null ? "" : progres.trim();
        if (u.length() >= 5 && u.matches("\\d+")) {
            String yy = u.substring(2, 4);
            return yy + yy + u.substring(4);
        }
        return u;
    }

    /** دخول صريح برقم وكلمة سر PMS. يرجع student_id أو فارغا مع سبب محفوظ. */
    public static String pmsLoginWith(Context c, String user, String pass, boolean save) {
        String u = pmsUsername(user);
        if (u.isEmpty() || pass == null || pass.isEmpty()) {
            setPmsError(c, "أدخل رقم التسجيل وكلمة سر PMS");
            return "";
        }
        Net.Result r = null;
        Exception fail = null;
        // خادم الجامعة يعلق كثيرا (تعليق الأصلي نفسه): محاولتان بمهلات طويلة.
        for (int attempt = 0; attempt < 2 && r == null; attempt++) {
            try {
                r = Net.postFormSlow(PMS + "/auth_router.php",
                        "username=" + enc(u) + "&password=" + enc(pass));
            } catch (Exception e) {
                fail = e;
            }
        }
        if (r == null) {
            setPmsError(c, netReason(fail));
            return "";
        }
        if (r.code != 200) {
            setPmsError(c, "خادم PMS رد بخطأ " + r.code + "، حاول لاحقا");
            return "";
        }
        JSONObject j = r.json();
        String sid = parseLogin(j);
        if (sid.isEmpty()) {
            String msg = j.optString("message").trim();
            setPmsError(c, !msg.isEmpty() ? msg
                    : "رفض الدخول: تأكد من رقم التسجيل وكلمة السر");
            return "";
        }
        Store.put(c, "pmsStudentId", sid);
        setPmsError(c, "");
        if (save) Session.savePmsVault(c, u, pass);
        return sid;
    }

    /** سبب شبكي دقيق بدل «تعذر» العامة. */
    static String netReason(Exception e) {
        if (e instanceof java.net.SocketTimeoutException)
            return "خادم PMS بطيء: انتهت المهلة، أعد المحاولة";
        if (e instanceof java.net.UnknownHostException)
            return "تعذر إيجاد خادم PMS (DNS)، تحقق من الاتصال";
        if (e instanceof javax.net.ssl.SSLException)
            return "تعذر الاتصال الآمن بخادم PMS، حاول لاحقا";
        if (e instanceof java.net.ConnectException)
            return "رفض خادم PMS الاتصال، حاول لاحقا";
return "تعذر الوصول إلى خادم PMS، حاول لاحقا";
    }

    /**
     * دخول PMS: جلسة محفوظة، ثم خزنة جامعتي اليدوية، ثم خزنة
     * «تذكرني» بروغرس برقم محول (2025←2525) وكلمة السر نفسها —
     * حساب واحد عند محمد، والربط التلقائي هو الأصل.
     */
    /** مسجل PMS فعلا: جلسة محفوظة أو بياناته موجودة، وبلا خروج صريح. */
    public static boolean pmsLinked(Context c) {
        if (pmsLoggedOut(c)) return false;
        String sid = Store.cached(c, "pmsStudentId");
        if (sid != null && sid.trim().matches("\\d+")) return true;
        return pmsHas(c, "get_dashboard_data") || pmsHas(c, "api_student_profile")
                || pmsHas(c, "get_student_modules") || pmsHas(c, "get_group_schedule");
    }

    public static boolean pmsLoggedOut(Context c) {
        return "1".equals(Store.cached(c, "pmsLoggedOut"));
    }

    /** تسجيل خروج PMS برك: جلسة وخزنة وكاش PMS، بلا مس جلسة بوابة الطالب. */
    public static void pmsLogout(Context c) {
        Store.put(c, "pmsLoggedOut", "1");
        Store.put(c, "pmsStudentId", "");
        Store.put(c, "pmsError", "");
        for (String ep : PMS_ENDPOINTS) Store.put(c, "pms_" + ep, "");
        Session.clearPmsVault(c);
    }

    public static String pmsLogin(Context c) {
        if (pmsLoggedOut(c)) return "";
        String cached = Store.cached(c, "pmsStudentId");
        if (cached != null && cached.trim().matches("\\d+")) return cached.trim();
        String[] pms = Session.readPmsVault(c);
        if (pms != null) {
            String sid = pmsLoginWith(c, pms[0], pms[1], false);
            if (!sid.isEmpty()) return sid;
        }
        String[] vault = Session.readVault(c);
        if (vault == null) {
            if (pms == null) setPmsError(c, "اربط PMS بكلمة سره لعرض بياناته");
            return "";
        }
        return pmsLoginWith(c, vault[0], vault[1], false);
    }

    /** ربط جامعتي من حقل كلمة السر: دخول + حفظ في خزنتها + جلب البيانات. */
    public static boolean pmsLink(Context c, String user, String pass) {
        Store.put(c, "pmsLoggedOut", "");
        String sid = pmsLoginWith(c, user, pass, true);
        if (sid.isEmpty()) return false;
        refreshPms(c);
        return true;
    }

    public static boolean pmsNeedsVault(Context c) {
        String cached = Store.cached(c, "pmsStudentId");
        boolean hasSid = cached != null && cached.trim().matches("\\d+");
        return !hasSid && Session.readPmsVault(c) == null
                && Session.readVault(c) == null;
    }

    /** جلب كل نقاط PMS المقروءة + إعلانات الكلية RSS (ثلاثة فروع كما native.js). */
    private static int fetchPmsAll(Context c, String sid) {
        int ok = 0;
        for (String ep : PMS_ENDPOINTS) {
            try {
                String form = "student_id=" + enc(sid);
                if ("get_occupancy_data".equals(ep))
                    form += "&day=" + occupancyDay();
                Net.Result r = Net.postForm(PMS + "/" + ep + ".php", form);
                if (r.code == 200 && r.body != null && !r.body.trim().isEmpty()) {
                    Store.put(c, "pms_" + ep, r.body);
                    ok++;
                }
            } catch (Exception ignored) { }
        }
        return ok;
    }

    public static void refreshPms(Context c) {
        String sid = pmsLogin(c);
        if (!sid.isEmpty() && fetchPmsAll(c, sid) == 0) {
            // جلسة محفوظة ميتة: امسحها وعاود الدخول مرة، لا تعلق للأبد
            Store.put(c, "pmsStudentId", "");
            String sid2 = pmsLogin(c);
            if (!sid2.isEmpty() && fetchPmsAll(c, sid2) == 0
                    && pmsError(c).isEmpty())
                setPmsError(c, "دخلنا PMS بصح خادمه ما ردش ببيانات، حاول لاحقا");
        }
        Store.fetchAbs(c, "facultyRss", "https://fsecg.univ-guelma.dz/ar/rss.xml");
        Store.fetchAbs(c, "facultyFac",
                "https://fsecg.univ-guelma.dz/ar/taxonomy/term/15/feed");
        Store.fetchAbs(c, "facultyCom",
                "https://fsecg.univ-guelma.dz/ar/taxonomy/term/14/feed");
    }

    /** يوم شغل القاعات كما sec-campus: dimanche..jeudi، والجمعة/السبت ترجع dimanche. */
    public static String occupancyDay() {
        String[] days = {"dimanche", "lundi", "mardi", "mercredi", "jeudi"};
        int js = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) - 1;
        return days[js >= 0 && js <= 4 ? js : 0];
    }

    /**
     * منهاج مقياس: POST get_syllabus.php بـ student_id + module_id
     * (النقطة 14 في قائمة native.js البيضاء؛ تحتاج module_id فلا تجلب جماعيا).
     * يرجع كائن data أو فارغا. ينادى في الخلفية.
     */
    public static JSONObject pmsSyllabus(Context c, String moduleId) {
        if (moduleId == null || !moduleId.trim().matches("\\d+")) return new JSONObject();
        String key = "pms_syllabus_" + moduleId.trim();
        String sid = pmsLogin(c);
        if (!sid.isEmpty()) {
            try {
                Net.Result r = Net.postFormSlow(PMS + "/get_syllabus.php",
                        "student_id=" + enc(sid) + "&module_id=" + enc(moduleId.trim()));
                if (r.code == 200 && r.body != null && !r.body.trim().isEmpty())
                    Store.put(c, key, r.body);
            } catch (Exception ignored) { }
        }
        JSONObject o = Store.obj(Store.cached(c, key));
        JSONObject data = o.optJSONObject("data");
        return data != null ? data : o;
    }

    /**
     * إجراءات تنبيهات PMS من التطبيق الرسمي المفكك (2026-12-27):
     * POST action_notifications.php بـ student_id + action
     * (read_single/read_all/delete) + notification_id عند المفرد.
     * الرسمي يحفظ قراءة/حذف محليا أيضا (read_notifs_/deleted_notifs_).
     * ينادى في الخلفية؛ يرجع نجاح الخادم.
     */
    public static boolean pmsNotificationAction(Context c, String action,
                                                String notificationId) {
        String sid = pmsLogin(c);
        if (sid.isEmpty() || action == null) return false;
        try {
            String form = "student_id=" + enc(sid) + "&action=" + enc(action);
            if (notificationId != null && !notificationId.trim().isEmpty())
                form += "&notification_id=" + enc(notificationId.trim());
            Net.Result r = Net.postForm(PMS + "/action_notifications.php", form);
            return r.code == 200;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * استرجاع/تغيير كلمة سر PMS من الرسمي: api_forgot_password.php
     * بحقول username + new_password (من سلاسل libapp.so). لا يستعمل
     * إلا بطلب صريح من محمد داخل التطبيق. ينادى في الخلفية.
     */
    public static boolean pmsForgotPassword(String user, String newPassword) {
        String u = pmsUsername(user);
        if (u.isEmpty() || newPassword == null || newPassword.isEmpty())
            return false;
        try {
            Net.Result r = Net.postFormSlow(PMS + "/api_forgot_password.php",
                    "username=" + enc(u) + "&new_password=" + enc(newPassword));
            return r.code == 200
                    && "success".equalsIgnoreCase(r.json().optString("status").trim());
        } catch (Exception e) {
            return false;
        }
    }

    public static JSONArray pmsRows(Context c, String endpoint) {
        return Store.arr(Store.cached(c, "pms_" + endpoint));
    }

    public static JSONObject pmsObj(Context c, String endpoint) {
        return Store.obj(Store.cached(c, "pms_" + endpoint));
    }

    public static boolean pmsHas(Context c, String endpoint) {
        String b = Store.cached(c, "pms_" + endpoint);
        return b != null && !b.trim().isEmpty() && !"[]".equals(b.trim())
                && !"{}".equals(b.trim()) && !"null".equals(b.trim());
    }

    // ===== رزنامة PMS (get_group_schedule) — مصدر الرزنامة الوحيد =====
    // شكل الرد من sec-campus حرفيا: {schedule:[{semestre,jours,heure,
    // mNameAr|mName,type,nom_salle|salle_id,eNameAr|vNameAr|teacherAr|
    // teacher|eName|vName}], semA, semB}. شبكة لكل سداسي من صفوفه وحدها.
    private static final java.util.Map<String, Integer> FR_DAY = new java.util.HashMap<>();
    static {
        FR_DAY.put("dimanche", 0); FR_DAY.put("lundi", 1); FR_DAY.put("mardi", 2);
        FR_DAY.put("mercredi", 3); FR_DAY.put("jeudi", 4);
        FR_DAY.put("vendredi", 5); FR_DAY.put("samedi", 6);
    }

    /** سداسيات الرزنامة من البيانات نفسها، مرتبة. */
    public static java.util.List<Integer> pmsSemesters(Context c) {
        java.util.TreeSet<Integer> set = new java.util.TreeSet<>();
        JSONObject d = pmsObj(c, "get_group_schedule");
        JSONArray rows = d.optJSONArray("schedule");
        if (rows != null) for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r != null && r.optInt("semestre", 0) > 0) set.add(r.optInt("semestre"));
        }
        if (set.isEmpty()) for (String k : new String[]{"semA", "semB"}) {
            int n = d.optInt(k, 0);
            if (n > 0) set.add(n);
        }
        return new java.util.ArrayList<>(set);
    }

    /** السداسي الجاري كيما sec-campus: سبتمبر–جانفي الأول، فيفري–أوت الثاني. */
    public static int pmsCurrentSemester(Context c) {
        java.util.List<Integer> sems = pmsSemesters(c);
        if (sems.isEmpty()) return 0;
        if (sems.size() == 1) return sems.get(0);
        int m = java.util.Calendar.getInstance().get(java.util.Calendar.MONTH);
        return (m >= 8 || m == 0) ? sems.get(0) : sems.get(sems.size() - 1);
    }

    private static String pmsTypeAr(String t) {
        switch (t == null ? "" : t.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "td": return "أعمال موجهة";
            case "tp": return "أعمال تطبيقية";
            default: return "محاضرة";
        }
    }

    /** كل حصص سداسي PMS (0 = الجاري)، مرتبة باليوم ثم الوقت. */
    public static java.util.List<Schedule.Seance> pmsSchedule(Context c, int semester) {
        java.util.List<Schedule.Seance> out = new java.util.ArrayList<>();
        int sem = semester > 0 ? semester : pmsCurrentSemester(c);
        JSONArray rows = pmsObj(c, "get_group_schedule").optJSONArray("schedule");
        if (rows == null) return out;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            if (sem > 0 && r.optInt("semestre", 0) != sem) continue;
            Integer day = FR_DAY.get(r.optString("jours").trim()
                    .toLowerCase(java.util.Locale.ROOT));
            Schedule.Seance se = new Schedule.Seance();
            se.dayIdx = day == null ? -1 : day;
            se.day = Schedule.dayName(se.dayIdx);
            String[] parts = r.optString("heure").split("-");
            se.time = parts.length > 0 ? parts[0].trim() : "";
            se.end = parts.length > 1 ? parts[1].trim() : "";
            se.module = Store.pick(r, "mNameAr", "mName");
            se.salle = Store.pick(r, "nom_salle", "salle_id");
            se.prof = Store.pick(r, "eNameAr", "vNameAr", "teacherAr",
                    "teacher", "eName", "vName");
            se.type = pmsTypeAr(r.optString("type"));
            if (!se.module.isEmpty()) out.add(se);
        }
        out.sort(java.util.Comparator
                .comparingInt((Schedule.Seance x) -> x.dayIdx < 0 ? 9 : x.dayIdx)
                .thenComparing(x -> x.time));
        return out;
    }

    public static java.util.List<Schedule.Seance> pmsToday(Context c) {
        int today = java.util.Calendar.getInstance()
                .get(java.util.Calendar.DAY_OF_WEEK) - 1;
        java.util.List<Schedule.Seance> out = new java.util.ArrayList<>();
        for (Schedule.Seance se : pmsSchedule(c, 0))
            if (se.dayIdx == today) out.add(se);
        return out;
    }

    /** الحصة القادمة من رزنامة PMS (اليوم ثم الأيام الموالية، أسبوعيا). */
    public static Schedule.Seance pmsNext(Context c) {
        java.util.Calendar now = java.util.Calendar.getInstance();
        int today = now.get(java.util.Calendar.DAY_OF_WEEK) - 1;
        String hm = String.format(java.util.Locale.ROOT, "%02d:%02d",
                now.get(java.util.Calendar.HOUR_OF_DAY),
                now.get(java.util.Calendar.MINUTE));
        Schedule.Seance best = null;
        int bestKey = Integer.MAX_VALUE;
        for (Schedule.Seance se : pmsSchedule(c, 0)) {
            if (se.dayIdx < 0) continue;
            int ahead = (se.dayIdx - today + 7) % 7;
            if (ahead == 0 && !se.time.isEmpty() && se.time.compareTo(hm) < 0)
                ahead = 7;
            int key = ahead * 10000 + (se.time.isEmpty() ? 0
                    : Integer.parseInt(se.time.replace(":", "")));
            if (key < bestKey) { bestKey = key; best = se; }
        }
        return best;
    }

    // ===== النقل الحي mybus بلا توكن (تطبيع native.js حرفيا) =====
    public static void refreshBus(Context c) {
        // إحداثيات قالمة الافتراضية كيما الأصلي
        Store.fetchAbs(c, "busNearby",
                BUS + "/api/nearby-lines?lat=36.4627&lng=7.4350");
    }

    /** فصل "fr | ar" كما _splitFrAr في native.js. */
    private static String[] splitFrAr(String v) {
        String s = v == null ? "" : v.trim();
        int i = s.indexOf('|');
        if (i < 0) return new String[]{s, ""};
        return new String[]{s.substring(0, i).trim(), s.substring(i + 1).trim()};
    }

    private static JSONArray normLines(String body, int limit) {
        JSONArray raw = Store.arr(body);
        java.util.List<JSONObject> lines = new java.util.ArrayList<>();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject o = raw.optJSONObject(i);
            if (o == null) continue;
            try {
                String[] n = splitFrAr(o.optString("name_fr"));
                String[] st = splitFrAr(o.optString("start"));
                String[] en = splitFrAr(o.optString("end"));
                JSONObject row = new JSONObject();
                row.put("id", Store.pick(o, "id"));
                row.put("name_fr", n[0]);
                row.put("name_ar", !n[1].isEmpty() ? n[1] : o.optString("name_ar").trim());
                row.put("start_fr", st[0]);
                row.put("start_ar", st[1]);
                row.put("end_fr", en[0]);
                row.put("end_ar", en[1]);
                row.put("agency_name", o.optString("agency_name").trim());
                row.put("distance", Store.pick(o, "distance"));
                lines.add(row);
            } catch (Exception ignored) { }
        }
        lines.sort((a, b) -> {
            double da = parseDist(a.optString("distance"));
            double db = parseDist(b.optString("distance"));
            return Double.compare(da, db);
        });
        JSONArray out = new JSONArray();
        for (JSONObject l : lines) {
            if (limit > 0 && out.length() >= limit) break;
            out.put(l);
        }
        return out;
    }

    private static double parseDist(String s) {
        try { return Double.parseDouble(s); } catch (Exception e) { return Double.MAX_VALUE; }
    }

    public static JSONArray busNearby(Context c) {
        return normLines(Store.cached(c, "busNearby"), 15);
    }

    /** بحث خطوط حي (2..60 حرفا كما native.js). ينادى في الخلفية. */
    public static JSONArray busSearch(String q) {
        String query = q == null ? "" : q.trim();
        if (query.length() < 2 || query.length() > 60) return new JSONArray();
        try {
            Net.Result r = Net.getAbs(BUS + "/api/searchlines/" + enc(query));
            if (r.code == 200) return normLines(r.body, 0);
        } catch (Exception ignored) { }
        return new JSONArray();
    }

    /** انطلاقات خط حي: {data:[...],meta} أو {data:{data,meta}} كما native.js. */
    public static JSONArray busStarts(String lineId) {
        return busStarts(lineId, 1);
    }

    public static JSONArray busStarts(String lineId, int page) {
        try {
            Net.Result r = Net.getAbs(BUS + "/api/starts/" + enc(lineId)
                    + "?page=" + Math.max(1, page));
            if (r.code != 200) return new JSONArray();
            JSONObject o = Store.obj(r.body);
            JSONArray rows = o.optJSONArray("data");
            if (rows == null) {
                JSONObject inner = o.optJSONObject("data");
                rows = inner == null ? null : inner.optJSONArray("data");
            }
            if (rows == null) rows = Store.arr(r.body);
            JSONArray out = new JSONArray();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject d = rows.optJSONObject(i);
                if (d == null) continue;
                JSONObject row = new JSONObject();
                row.put("time", d.optString("time").trim());
                row.put("bus", d.optString("bus").trim());
                row.put("status", Store.pick(d, "status"));
                row.put("status_ar", busStatusAr(Store.pick(d, "status")));
                JSONArray stops = new JSONArray();
                JSONArray rawStops = d.optJSONArray("stops");
                if (rawStops != null) {
                    for (int j = 0; j < rawStops.length(); j++) {
                        JSONObject s = rawStops.optJSONObject(j);
                        if (s == null) continue;
                        String[] n = splitFrAr(s.optString("name_fr"));
                        JSONObject stop = new JSONObject();
                        stop.put("name_fr", n[0]);
                        stop.put("name_ar", !n[1].isEmpty() ? n[1]
                                : s.optString("name_ar").trim());
                        stop.put("is_station", s.optBoolean("is_station"));
                        stops.put(stop);
                    }
                }
                row.put("stops", stops);
                out.put(row);
            }
            return out;
        } catch (Exception ignored) { }
        return new JSONArray();
    }

    /** STATUS_AR في native.js حرفيا. */
    public static String busStatusAr(String status) {
        String s = status == null ? "" : status.trim().toUpperCase(java.util.Locale.ROOT);
        switch (s) {
            case "AVAILABLE": return "متاح";
            case "SEATED": return "متواجد";
            case "NOT_AVAILABLE": return "غير متاح";
            case "IN_SERVICE": return "في الخدمة";
            case "ON_WAY": return "في الطريق";
            case "CONFIRMED": return "مؤكد";
            case "CANCELED": case "CANCELED_NA": return "ملغي";
            default: return status == null ? "" : status.trim();
        }
    }

    // ===== مكتبة DSpace العامة بلا دخول =====
    private static final String[] DSPACE = {
            "https://dspace.ummto.dz", "https://dspace.ufc.dz"
    };

    /** بحث حي في المستودعين. يرجع عناصر {title, uuid, base}. */
    public static JSONArray librarySearch(String q) {
        JSONArray out = new JSONArray();
        for (String base : DSPACE) {
            try {
                String url = base + "/server/api/discover/search/objects?query="
                        + enc(q) + "&size=20&page=0";
                Net.Result r = Net.getAbs(url);
                if (r.code != 200) continue;
                JSONObject embedded = r.json().optJSONObject("_embedded");
                JSONObject search = embedded == null ? null
                        : embedded.optJSONObject("searchResult");
                JSONObject emb2 = search == null ? null : search.optJSONObject("_embedded");
                JSONArray objects = emb2 == null ? null : emb2.optJSONArray("objects");
                if (objects == null) continue;
                for (int i = 0; i < objects.length(); i++) {
                    JSONObject item = objects.optJSONObject(i);
                    JSONObject idx = item == null ? null
                            : item.optJSONObject("_embedded");
                    JSONObject obj = idx == null ? null
                            : idx.optJSONObject("indexableObject");
                    if (obj == null) continue;
                    JSONObject row = new JSONObject();
                    row.put("title", Store.pick(obj, "name", "title"));
                    row.put("uuid", Store.pick(obj, "uuid", "id"));
                    row.put("base", base);
                    // dc.* كما app.js dsRun
                    JSONObject md = obj.optJSONObject("metadata");
                    row.put("author", dcValue(md, "dc.contributor.author"));
                    String year = dcValue(md, "dc.date.issued");
                    row.put("year", year.length() > 4 ? year.substring(0, 4) : year);
                    row.put("type", dcValue(md, "dc.type"));
                    if (!row.optString("title").isEmpty()) out.put(row);
                }
            } catch (Exception ignored) { }
        }
        return out;
    }

    /** نتيجة بحث سكريبد: نتائج أو رسالة خطأ عربية واضحة. */
    public static final class Scribd {
        public final JSONArray results;
        public final String error;
        Scribd(JSONArray r, String e) { results = r; error = e; }
    }

    private static final String SCRIBD_HOST =
            "https://university-portal-gv78.onrender.com";

    /**
     * إيقاظ خادم بحث سكريبد مبكرا عند فتح المكتبة: خادم البوابة القديم
     * Render مجاني ينام بعد 15 دقيقة، ولا يوقظه إلا هذا البحث نفسه،
     * فأول بحث بعد النوم يتحمل الاستيقاظ كاملا (مجرب حيا 2026-12-29:
     * أول طلب 35.6ث، والمستيقظ 1.6–3ث). نبضة صحة في الخلفية عند فتح
     * المكتبة تجعل الخادم مستيقظا قبل ما يكتب المستخدم أو يضغط مقياسا.
     */
    public static void scribdWake() {
        new Thread(() -> {
            try {
                Net.request("GET", SCRIBD_HOST + "/api/health",
                        null, null, null, 15000, 75000);
            } catch (Exception ignored) { }
        }).start();
    }

    /**
     * بحث سكريبد كيما بوابة الطالب القديمة (app.js scRun): الاكتشاف عبر
     * خادم البوابة القديم نفسه، بلا أي توكن في التطبيق.
     * عطل محمد 2026-12-29 («تعذر إجراء البحث»): الخادم نائم، والاستيقاظ
     * مع شبكة الهاتف قد يفوق مهلة القراءة أو يرجع 502 من حافة Render
     * أثناء الإقلاع، والمحاولة الثانية الفورية في 0.9.31 كانت تصطدم
     * بالإقلاع نفسه فتفشل هي ثاني. دروك: 3 محاولات بانتظار متدرج
     * (5ث ثم 10ث) ومهلة قراءة 75ث، وإيقاظ مبكر عند فتح المكتبة، وكاش
     * محلي 7 أيام لكل عبارة (نفس TTL الخادم) فتكرار البحث فوري وحتى
     * بلا اتصال. 429 (حد الخادم 30 بحثا/ساعة لكل IP) لا يعاد أبدا:
     * الإعادة تستهلك الحد وتطيل الحظر. ينادى في الخلفية.
     */
    public static Scribd scribdSearch(Context c, String q) {
        String cacheKey = "scribd:" + q.trim().toLowerCase(java.util.Locale.ROOT);
        String lastError = "تعذر إجراء البحث";
        for (int attempt = 0; attempt < 3; attempt++) {
            if (attempt > 0) {
                try { Thread.sleep(attempt == 1 ? 5000 : 10000); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            try {
                JSONObject body = new JSONObject();
                body.put("q", q);
                Net.Result r = Net.request("POST",
                        SCRIBD_HOST + "/api/scribd/search",
                        body.toString(), "application/json", null, 20000, 75000);
                if (r.code == 200) {
                    JSONArray results = r.json().optJSONArray("results");
                    if (results == null) results = new JSONArray();
                    if (results.length() > 0 && c != null)
                        Store.put(c, cacheKey, results.toString());
                    return new Scribd(results, "");
                }
                if (r.code == 429) {
                    lastError = "بحثت كثيرا في وقت قصير، انتظر قليلا ثم أعد المحاولة";
                    break;
                }
                lastError = r.code >= 500
                        ? "خادم البحث يستيقظ، أعد المحاولة بعد قليل"
                        : "تعذر إجراء البحث، أعد المحاولة";
                if (r.code < 500) break;
            } catch (java.net.SocketTimeoutException e) {
                lastError = "انتهت مهلة البحث، تحقق من اتصال الإنترنت ثم أعد المحاولة";
            } catch (Exception e) {
                lastError = "تعذر الاتصال بخادم البحث، تحقق من اتصال الإنترنت ثم أعد المحاولة";
            }
        }
        // فشل الشبكة/الخادم ما يمسحش نتيجة سابقة لنفس العبارة
        if (c != null) {
            String hit = Store.cached(c, cacheKey);
            if (hit != null && !hit.isEmpty()) {
                try {
                    JSONArray cached = new JSONArray(hit);
                    if (cached.length() > 0) return new Scribd(cached, "");
                } catch (Exception ignored) { }
            }
        }
        return new Scribd(null, lastError);
    }

    private static String dcValue(JSONObject md, String key) {
        if (md == null) return "";
        JSONArray a = md.optJSONArray(key);
        JSONObject first = a == null ? null : a.optJSONObject(0);
        return first == null ? "" : first.optString("value").trim();
    }

    /**
     * سلسلة DSpace الأصلية (app.js resolveDsBitstream):
     * bundles → ORIGINAL → bitstreams?size=50 → أول PDF → bitstreams/{uuid}/content.
     * يرجع رابط المحتوى أو فارغا. ينادى في الخلفية.
     */
    public static String libraryPdfUrl(String base, String itemUuid) {
        try {
            Net.Result rb = Net.getAbs(base + "/server/api/core/items/"
                    + enc(itemUuid) + "/bundles");
            if (rb.code != 200) return "";
            JSONObject emb = rb.json().optJSONObject("_embedded");
            JSONArray bundles = emb == null ? null : emb.optJSONArray("bundles");
            String bundleUuid = "";
            if (bundles != null) {
                for (int i = 0; i < bundles.length(); i++) {
                    JSONObject b = bundles.optJSONObject(i);
                    if (b != null && "ORIGINAL".equals(b.optString("name"))) {
                        bundleUuid = Store.pick(b, "uuid", "id");
                        break;
                    }
                }
            }
            if (bundleUuid.isEmpty()) return "";
            Net.Result rt = Net.getAbs(base + "/server/api/core/bundles/"
                    + enc(bundleUuid) + "/bitstreams?size=50");
            if (rt.code != 200) return "";
            JSONObject emb2 = rt.json().optJSONObject("_embedded");
            JSONArray bits = emb2 == null ? null : emb2.optJSONArray("bitstreams");
            if (bits == null || bits.length() == 0) return "";
            JSONObject pdf = null;
            for (int i = 0; i < bits.length(); i++) {
                JSONObject b = bits.optJSONObject(i);
                if (b != null && b.optString("name").toLowerCase(java.util.Locale.ROOT)
                        .endsWith(".pdf")) { pdf = b; break; }
            }
            if (pdf == null) pdf = bits.optJSONObject(0);
            String pdfUuid = pdf == null ? "" : Store.pick(pdf, "uuid", "id");
            return pdfUuid.isEmpty() ? ""
                    : base + "/server/api/core/bitstreams/" + pdfUuid + "/content";
        } catch (Exception e) {
            return "";
        }
    }
}
