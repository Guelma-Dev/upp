package dz.guelma.upp;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * المواد والمعاملات والمجموعة والفوج (api-map.md §3).
 * oid/nid من بطاقة التسجيل: ouvertureOffreFormationId / niveauId.
 */
public final class Subjects {
    public static void refresh(Context c) {
        JSONObject card = Identity.currentCard(c);
        String oid = Store.pick(card, "ouvertureOffreFormationId");
        String nid = Store.pick(card, "niveauId");
        if (!oid.isEmpty() && !nid.isEmpty())
            Store.fetchAcad(c, "coefficients",
                    "/offreFormation/" + oid + "/niveau/" + nid + "/Coefficients", null);
        String dia = Identity.dia(c);
        if (!dia.isEmpty())
            Store.fetchAcad(c, "groups", "/dia/" + dia + "/groups", dia);
    }

    public static JSONArray coefficients(Context c) {
        return Store.arr(Store.cached(c, "coefficients"));
    }

    public static JSONArray groups(Context c) {
        return Store.arr(Store.cached(c, "groups"));
    }

    /** سطر مجموعة وفوج جاهز للعرض، أو فارغ. */
    public static String groupLine(Context c) {
        JSONArray g = groups(c);
        if (g.length() == 0 || g.optJSONObject(0) == null) return "";
        JSONObject o = g.optJSONObject(0);
        String section = Store.pick(o, "nomSection", "section");
        String groupe = Store.pick(o, "nomGroupePedagogique", "groupe");
        StringBuilder sb = new StringBuilder();
        if (!section.isEmpty()) sb.append("المجموعة ").append(section);
        if (!groupe.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("الفوج ").append(groupe);
        }
        String periode = Store.pick(o, "periodeLibelleLongAr", "periodeLibelleLongLt",
                "periodeLibelle");
        if (!periode.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(periode);
        }
        return sb.toString();
    }
}
