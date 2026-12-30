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

    /** الاسم العربي الكامل من الهوية أو البطاقة، وإلا اسم الدخول. */
    public static String fullNameAr(Context c) {
        JSONObject me = meCached(c);
        String nom = Store.pick(me, "nomArabe", "nomAr", "nom", "individuNomArabe", "nomLatin", "individuNomLatin");
        String prenom = Store.pick(me, "prenomArabe", "prenomAr", "prenom", "individuPrenomArabe", "prenomLatin", "individuPrenomLatin");
        if (nom.isEmpty() || prenom.isEmpty()) {
            JSONObject card = currentCard(c);
            if (nom.isEmpty()) nom = Store.pick(card, "individuNomArabe", "individuNomLatin");
            if (prenom.isEmpty()) prenom = Store.pick(card, "individuPrenomArabe", "individuPrenomLatin");
        }
        String full = (prenom + " " + nom).trim();
        if (!full.isEmpty()) return full;
        String s = Session.name(c);
        return s == null ? "" : s;
    }

    public static String firstNameAr(Context c) {
        String p = Store.pick(meCached(c), "prenomArabe", "prenomAr", "prenom", "individuPrenomArabe");
        if (p.isEmpty()) p = Store.pick(currentCard(c), "individuPrenomArabe");
        if (!p.isEmpty()) return p;
        String full = fullNameAr(c);
        int sp = full.indexOf(' ');
        return sp > 0 ? full.substring(0, sp) : full;
    }
}
