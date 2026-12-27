package dz.guelma.upp;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.List;

/**
 * الرزنامة (api-map.md §3): GET /seanceEmploi/inscription/{dia}
 * حقول الحصة مستنتجة من استهلاك التطبيق القديم (sec-profile.js loadEmploi).
 */
public final class Schedule {
    public static final class Seance {
        public int dayIdx;          // 0=الأحد .. 6=السبت، -1 مجهول
        public String day = "", time = "", end = "", module = "", salle = "", type = "", prof = "";
    }

    private static final String[] DAY_NAMES = {
            "الأحد", "الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت"};

    public static void refresh(Context c) {
        String dia = Identity.dia(c);
        if (dia.isEmpty()) return;
        Store.fetchAcad(c, "emploi", "/seanceEmploi/inscription/" + dia, dia);
    }

    /** فك تداخل الرد كيما unwrapToRows في التطبيق القديم: بحث عميق عن قائمة الحصص. */
    private static JSONArray unwrap(Object node, int depth) {
        if (node instanceof JSONArray) return (JSONArray) node;
        if (!(node instanceof JSONObject) || depth > 4) return new JSONArray();
        JSONObject j = (JSONObject) node;
        String[] keys = {"data", "emploi", "timetable", "planning", "schedule",
                "items", "result", "rows", "list", "seances", "content"};
        for (String k : keys) {
            Object v = j.opt(k);
            if (v != null && v != JSONObject.NULL) {
                JSONArray a = unwrap(v, depth + 1);
                if (a.length() > 0) return a;
            }
        }
        java.util.Iterator<String> it = j.keys();
        while (it.hasNext()) {
            Object v = j.opt(it.next());
            if (v instanceof JSONArray && ((JSONArray) v).length() > 0
                    && ((JSONArray) v).optJSONObject(0) != null) return (JSONArray) v;
            if (v instanceof JSONObject) {
                JSONArray a = unwrap(v, depth + 1);
                if (a.length() > 0) return a;
            }
        }
        return new JSONArray();
    }

    public static List<Seance> all(Context c) {
        List<Seance> out = new ArrayList<>();
        JSONArray rows;
        try {
            rows = unwrap(new org.json.JSONTokener(
                    Store.cached(c, "emploi") == null ? "[]" : Store.cached(c, "emploi")).nextValue(), 0);
        } catch (Exception e) { rows = new JSONArray(); }
        for (int i = 0; i < rows.length(); i++) {
            JSONObject o = rows.optJSONObject(i);
            if (o == null) continue;
            Seance s = new Seance();
            // ترتيب الحقول الأصلي أولا (sec-profile loadEmploi) ثم بدائل إضافية
            s.day = Store.pick(o, "jour", "day", "jourSemaine", "dayName", "leJour",
                    "jourLibelleAr", "jourLibelle", "libelleJour");
            s.dayIdx = dayIndex(s.day, o);
            s.time = time(Store.pick(o, "heure", "horaire", "heureDebut", "hDebut", "time", "startHeure", "debut"));
            s.end = time(Store.pick(o, "heureFin", "hFin", "endTime", "fin"));
            s.module = Store.pick(o, "module", "matiere", "libelle", "intitule", "subject",
                    "designation", "nom", "mcLibelleAr", "mcLibelleFr", "matiereLibelleAr",
                    "apLibelleAr", "rattachementMcMcLibelleAr");
            s.salle = Store.pick(o, "salle", "room", "local", "site", "emplacement", "salleLibelle", "lieu", "salleCode");
            s.type = type(Store.pick(o, "seance", "typeSeance", "nature", "apCode", "typeAp", "codeAp"));
            s.prof = Store.pick(o, "enseignant", "prof", "professeur", "enseignantNom", "nomEnseignant", "enseignantLibelle", "nomProf");
            if (!s.module.isEmpty() || !s.time.isEmpty() || !s.salle.isEmpty()) out.add(s);
        }
        out.sort(Comparator.comparingInt((Seance s) -> s.dayIdx < 0 ? 9 : s.dayIdx)
                .thenComparing(s -> s.time));
        return out;
    }

    /** حصص اليوم الحالي مرتبة بالوقت. */
    public static List<Seance> today(Context c) {
        int today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1; // الأحد=0
        List<Seance> out = new ArrayList<>();
        for (Seance s : all(c)) if (s.dayIdx == today) out.add(s);
        return out;
    }

    /** الحصة القادمة: أول حصة لم تبدأ بعد اليوم، وإلا أول حصة في يوم تال. */
    public static Seance next(Context c) {
        Calendar now = Calendar.getInstance();
        int today = now.get(Calendar.DAY_OF_WEEK) - 1;
        String nowT = String.format(java.util.Locale.US, "%02d:%02d",
                now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE));
        Seance best = null;
        int bestDist = Integer.MAX_VALUE;
        for (Seance s : all(c)) {
            if (s.dayIdx < 0) continue;
            int dist = (s.dayIdx - today + 7) % 7;
            if (dist == 0 && !s.time.isEmpty() && s.time.compareTo(nowT) <= 0) dist = 7;
            int score = dist * 10000 + minutes(s.time);
            if (score < bestDist) { bestDist = score; best = s; }
        }
        return best;
    }

    public static String dayName(int idx) {
        return idx >= 0 && idx < 7 ? DAY_NAMES[idx] : "";
    }

    private static int minutes(String t) {
        try {
            String[] p = t.split(":");
            return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
        } catch (Exception e) { return 0; }
    }

    private static String time(String t) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d{1,2})[:hH](\\d{2})").matcher(t == null ? "" : t);
        if (m.find()) return String.format(java.util.Locale.US, "%02d:%s",
                Integer.parseInt(m.group(1)), m.group(2));
        return t == null ? "" : t.trim();
    }

    private static String type(String raw) {
        String t = raw == null ? "" : raw.trim();
        String low = t.toLowerCase(java.util.Locale.ROOT);
        if (low.contains("cours") || low.equals("cm") || t.contains("محاضرة")) return "محاضرة";
        if (low.contains("td") || t.contains("موجهة")) return "موجهة";
        if (low.contains("tp") || t.contains("تطبيقي")) return "تطبيقي";
        return t.length() > 18 ? "" : t;
    }

    private static int dayIndex(String day, JSONObject o) {
        // DAY_ALIASES في sec-profile حرفيا: 0=الأحد..6=السبت + أسماء FR/EN/نقحرة
        String[][] aliases = {
                {"0", "sun", "dim", "dimanche", "ahad", "احد", "أحد", "الأحد"},
                {"1", "mon", "lun", "lundi", "ithnayn", "اثنين", "الاثنين", "الإثنين"},
                {"2", "tue", "mar", "mardi", "thulatha", "ثلاثاء", "الثلاثاء"},
                {"3", "wed", "mer", "mercredi", "arbiaa", "أربعاء", "الأربعاء"},
                {"4", "thu", "jeu", "jeudi", "khamees", "خميس", "الخميس"},
                {"5", "fri", "ven", "vendredi", "joumaa", "جمعة", "الجمعة"},
                {"6", "sat", "sam", "samedi", "sabt", "سبت", "السبت"}};
        String d = day == null ? "" : day.trim().toLowerCase(java.util.Locale.ROOT);
        for (int i = 0; i < aliases.length; i++)
            for (String a : aliases[i]) if (d.equals(a)) return i;
        for (int i = 0; i < DAY_NAMES.length; i++)
            if (d.contains(DAY_NAMES[i])) return i;
        String n = Store.pick(o, "jourId", "idJour", "numeroJour", "dayId");
        try {
            int v = Integer.parseInt(n.trim());
            if (v >= 0 && v <= 6) return v;
        } catch (Exception ignored) { }
        return -1;
    }
}
