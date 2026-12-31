package dz.guelma.upp;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * الهوية وبطاقات التسجيل (api-map.md §2/§4):
 * GET /bac/{uuid}/individu و GET /bac/{uuid}/dias
 */
public final class Identity {
    public static JSONObject meCached(Context c) {
        return Store.obj(Store.cached(c, "me"));
    }

    public static JSONArray cardsCached(Context c) {
        return Store.arr(Store.cached(c, "cards"));
    }

    /** جلب حي مع كاش احتياطي. ينادى في الخلفية. */
    public static void refresh(Context c) {
        String uuid = Session.uuid(c);
        if (uuid.isEmpty()) return;
        Store.fetch(c, "me", "/bac/" + uuid + "/individu");
        Store.fetch(c, "cards", "/bac/" + uuid + "/dias");
    }

    /** بطاقة السنة الحالية: الأولى كما في التطبيق القديم. */
    public static JSONObject currentCard(Context c) {
        JSONArray cards = cardsCached(c);
        return cards.length() > 0 && cards.optJSONObject(0) != null
                ? cards.optJSONObject(0) : new JSONObject();
    }

    public static String dia(Context c) {
        String id = Store.pick(currentCard(c), "id");
        if (!id.isEmpty()) return id;
        return Net.diaFromToken(Session.token(c));
    }

    /** سنة جامعية كما في بطاقة تسجيلها، مثلا 2026/2027. */
    public static String yearLabel(JSONObject card) {
        return Store.pick(card, "anneeAcademiqueCode", "anneeAcademique",
                "codeAnneeAcademique", "anneeAcademiqueLibelle");
    }

    /**
     * بطاقات التسجيل كلها مرتبة بالأحدث أولا: كل بطاقة سنة جامعية
     * وid تاعها هو dia نقاطها. بلا id أو بلا سنة تسقط.
     */
    public static java.util.List<JSONObject> years(Context c) {
        JSONArray cards = cardsCached(c);
        java.util.List<JSONObject> out = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < cards.length(); i++) {
            JSONObject card = cards.optJSONObject(i);
            if (card == null) continue;
            String id = Store.pick(card, "id");
            if (id.isEmpty() || yearLabel(card).isEmpty() || !seen.add(id))
                continue;
            out.add(card);
        }
        out.sort((a, b) -> yearLabel(b).compareTo(yearLabel(a)));
        return out;
    }

    /**
     * مسح مفاتيح كائن بحثا عن حقل اسم: أي مفتاح فيه مقطع اللقب أو
     * الاسم مع عربي/لاتيني، مهما كانت تسمية الوزارة الدقيقة
     * (nomArabe/individuNomArabe/llNomArabe...). العربي أولا.
     */
    private static String scanName(JSONObject o, String part) {
        if (o == null) return "";
        String latin = "";
        JSONArray keys = o.names();
        if (keys == null) return "";
        for (int i = 0; i < keys.length(); i++) {
            String k = keys.optString(i);
            String low = k.toLowerCase(java.util.Locale.US);
            // prenom فيه مقطع nom: اللقب لا يأخذ حقل الاسم أبدا
            if (!low.contains(part) || low.contains("lieu")
                    || low.contains("naissance")
                    || low.contains("etab") || low.contains("domaine")
                    || low.contains("filiere") || low.contains("resid")
                    || low.contains("wilaya") || low.contains("commune")
                    || low.contains("niveau") || low.contains("special")
                    || ("nom".equals(part) && low.contains("prenom")))
                continue;
            Object v = o.opt(k);
            if (!(v instanceof String)) continue;
            String s = ((String) v).trim();
            if (s.isEmpty() || "null".equals(s)) continue;
            if (low.contains("arab") || low.endsWith("ar")) return s;
            if (latin.isEmpty()) latin = s;
        }
        return latin;
    }

    private static String namePart(JSONObject o, String part,
                                   String... keys) {
        String s = Store.pick(o, keys);
        return s.isEmpty() ? scanName(o, part) : s;
    }

    /** الاسم العربي الكامل من الهوية أو أي بطاقة، وإلا اسم الدخول. */
    public static String fullNameAr(Context c) {
        JSONObject me = meCached(c);
        String nom = namePart(me, "nom", "nomArabe", "nomAr", "nom",
                "individuNomArabe", "nomLatin", "individuNomLatin");
        String prenom = namePart(me, "prenom", "prenomArabe", "prenomAr",
                "prenom", "individuPrenomArabe", "prenomLatin",
                "individuPrenomLatin");
        // رد individu قد يأتي مغلفا في كائن داخلي
        if (nom.isEmpty() || prenom.isEmpty()) {
            JSONArray keys = me.names();
            for (int i = 0; keys != null && i < keys.length(); i++) {
                JSONObject inner = me.optJSONObject(keys.optString(i));
                if (inner == null) continue;
                if (nom.isEmpty()) nom = scanName(inner, "nom");
                if (prenom.isEmpty()) prenom = scanName(inner, "prenom");
            }
        }
        // كل البطاقات لا الحالية فقط: بطاقة سنة سابقة تحمل الاسم نفسه
        // إن نقصت الحالية حقوله (عطل كشف هوية الدعم 0.9.46).
        JSONArray cards = cardsCached(c);
        for (int i = 0; i < cards.length()
                && (nom.isEmpty() || prenom.isEmpty()); i++) {
            JSONObject card = cards.optJSONObject(i);
            if (card == null) continue;
            if (nom.isEmpty()) nom = namePart(card, "nom",
                    "individuNomArabe", "individuNomLatin");
            if (prenom.isEmpty()) prenom = namePart(card, "prenom",
                    "individuPrenomArabe", "individuPrenomLatin");
        }
        String full = (prenom + " " + nom).trim();
        if (!full.isEmpty()) return full;
        String s = Session.name(c);
        return s == null ? "" : s;
    }

    public static String firstNameAr(Context c) {
        String p = namePart(meCached(c), "prenom", "prenomArabe",
                "prenomAr", "prenom", "individuPrenomArabe");
        if (p.isEmpty()) p = namePart(currentCard(c), "prenom",
                "individuPrenomArabe");
        if (!p.isEmpty()) return p;
        String full = fullNameAr(c);
        int sp = full.indexOf(' ');
        return sp > 0 ? full.substring(0, sp) : full;
    }
}
