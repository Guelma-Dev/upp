package dz.guelma.upp;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * باقي خدمات الوزارة الأكاديمية (api-map.md §3/§5) من الهاتف مباشرة:
 * إقامة، ديون، عطلة، غيابات، إقصاءات، إبراء، نقل جامعي، SETRAM،
 * رزنامة امتحانات، إعلانات، سنة جارية. كلها بكاش وفشل نظيف.
 */
public final class Services {
    public static void refresh(Context c) {
        String uuid = Session.uuid(c);
        String dia = Identity.dia(c);
        if (uuid.isEmpty()) return;
        // كلها مسارات academic في native.js: إعادة /{uuid} على 404 ما عدا banner،
        // وx-dia-id = dia الطلب (transport/setram) وإلا أول claims.dias.
        Store.fetchAcad(c, "hebergement", "/bac/" + uuid + "/demandesHebregement", null);
        Store.fetchAcad(c, "dettes", "/dettes/" + uuid, null);
        Store.fetchAcad(c, "conges", "/bac/" + uuid + "/conges", null);
        Store.fetchAcad(c, "absences", "/bac/" + uuid + "/absences", null);
        Store.fetchAcad(c, "exclusions", "/bac/" + uuid + "/exclusions", null);
        Store.fetchAcad(c, "quitus", "/bac/" + uuid + "/quitus", null);
        Store.fetchAcad(c, "annee", "/AnneeAcademiqueEncours", null);
        if (!dia.isEmpty()) {
            Store.fetchAcad(c, "transportReq", "/demandeTransport/" + uuid + "/" + dia, dia);
            Store.fetchAcad(c, "setram", "/getCardeTransportSetram/" + uuid + "/" + dia, dia);
            // wilaya خطوة GS داخلية في native.js (_gsWilaya): بلا إعادة uuid
            Store.fetch(c, "wilaya", "/wilayaInscription/" + dia, dia, false);
        }
        JSONObject card = Identity.currentCard(c);
        String oid = Store.pick(card, "ouvertureOffreFormationId");
        String nid = Store.pick(card, "niveauId");
        if (!oid.isEmpty() && !nid.isEmpty())
            Store.fetchAcad(c, "examplan",
                    "/Examens/" + oid + "/niveau/" + nid + "/examens", null);
        if (!nid.isEmpty())
            Store.fetchAcad(c, "periodes", "/niveau/" + nid + "/periodes", null);
    }

    public static JSONArray rows(Context c, String name) {
        return Store.arr(Store.cached(c, name));
    }

    public static JSONObject obj(Context c, String name) {
        return Store.obj(Store.cached(c, name));
    }

    public static boolean has(Context c, String name) {
        String b = Store.cached(c, name);
        return b != null && !b.trim().isEmpty()
                && !"[]".equals(b.trim()) && !"{}".equals(b.trim())
                && !"null".equals(b.trim());
    }

    /** طلب الإقامة الحالي: أول عنصر فيه اسم إقامة، وإلا آخر عنصر (كيما الأصلي). */
    public static JSONObject residence(Context c) {
        JSONArray a = rows(c, "hebergement");
        JSONObject last = null;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            last = o;
            // أول عنصر فيه اسم إقامة بالحقول الأربعة الأصلية (sec-profile loadCards)
            if (!Store.pick(o, "llResidanceArabe", "llResidanceLatin",
                    "residenceName", "residence").isEmpty()) return o;
        }
        if (last != null) return last;
        return obj(c, "hebergement");
    }

    public static String residenceName(JSONObject o) {
        return Store.pick(o, "llResidanceArabe", "llResidanceLatin", "residenceName",
                "residenceNomAr", "nomResidence", "residenceAr", "residence",
                "libelle", "cite", "citeAr", "citeUniversitaire");
    }

    public static String residenceId(JSONObject o) {
        return Store.pick(o, "idResidance", "residenceId", "residence_id",
                "idResidence", "id");
    }

    /** الجناح والغرفة من llAffectation أو pavillon/chambre (كيما الأصلي). */
    public static String affectation(JSONObject o) {
        String aff = Store.pick(o, "llAffectation");
        if (!aff.isEmpty()) return aff;
        String pav = Store.pick(o, "pavillon", "pav", "pavNum", "bloc")
                .replaceFirst("(?i)^pav[-_]?", "").trim();
        String room = Store.pick(o, "chambre", "room", "numChambre",
                "noChambre", "nChambre");
        StringBuilder sb = new StringBuilder();
        if (!pav.isEmpty()) sb.append("الجناح ").append(pav);
        if (!room.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("الغرفة ").append(room);
        }
        return sb.toString();
    }

    public static String room(JSONObject o) {
        return Store.pick(o, "chambre", "room", "numChambre", "noChambre", "nChambre");
    }

    public static String pavillon(JSONObject o) {
        return Store.pick(o, "pavillon", "pav", "pavNum", "bloc")
                .replaceFirst("(?i)^pav[-_]?", "").trim();
    }

    /** مديرية الخدمات الجامعية إن وردت في الرد. */
    public static String dou(JSONObject o) {
        return Store.pick(o, "llDouArabe", "llDouLatin", "dou", "direction",
                "llDirectionArabe", "nomDou");
    }

    /** تجديد الإقامة: POST كيما الأصلي. يرجع كود HTTP أو -1. */
    public static int renewResidence(Context c) {
        Net.Result r = renewResidenceResult(c);
        return r == null ? -1 : r.code;
    }

    /** POST /demanderRenouvellementHebregement/{uuid}/{residenceId} — residenceId رقمي ≤20. */
    public static Net.Result renewResidenceResult(Context c) {
        String rid = residenceId(residence(c)).trim();
        if (!rid.matches("\\d+") || rid.length() > 20) return null;
        try {
            return Net.postApi(c,
                    "/demanderRenouvellementHebregement/" + Session.uuid(c) + "/" + rid);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * طعن في علامة (native.js _routeRecours حرفيا):
     * POST /noteExamens/dia/{dia}/{mcId}/recours/{motif} أو /noteCC/...
     * kind ∈ {exam,cc}، motif ∈ {1=عدم ظهور النقطة, 2=خطأ في الرصد}، بلا body.
     */
    public static Net.Result recours(Context c, String kind, long mcId, int motif) {
        String dia = Identity.dia(c);
        if (dia.isEmpty() || dia.length() > 40 || mcId <= 0
                || (motif != 1 && motif != 2)
                || (!"exam".equals(kind) && !"cc".equals(kind))) return null;
        String seg = "exam".equals(kind) ? "noteExamens" : "noteCC";
        try {
            return Net.postApi(c, "/" + seg + "/dia/" + dia + "/" + mcId
                    + "/recours/" + motif, dia);
        } catch (Exception e) {
            return null;
        }
    }

    /** وصل التسجيل (app.js openQuittance): يفتح في المتصفح. */
    public static String quittanceUrl(Context c) {
        String uuid = Session.uuid(c);
        return "https://quittance.mesrs.dz/api/qitus"
                + (uuid.isEmpty() ? "" : "?uuid=" + uuid);
    }

    /** نسبة إبراء الذمة كما native.js: sit_* بحالة validee من خمسة. -1 إن غابت. */
    public static int quitusPercent(Context c) {
        JSONObject d = obj(c, "quitus");
        String[] keys = {"sit_dep", "sit_bf", "sit_bc", "sit_ru", "sit_brs"};
        boolean any = false;
        int valid = 0;
        for (String k : keys) {
            JSONObject item = d.optJSONObject(k);
            if (item != null) {
                any = true;
                if ("validee".equalsIgnoreCase(item.optString("statut"))) valid++;
            } else if (!d.optString(k).isEmpty()) {
                any = true;
                if ("validee".equalsIgnoreCase(d.optString(k))) valid++;
            }
        }
        return any ? Math.round(valid * 100f / keys.length) : -1;
    }

    /** حالة طلب النقل مترجمة (TRANSPORT_STATUS_MAP في native.js). */
    public static String transportStatus(Context c) {
        JSONObject d = obj(c, "transportReq");
        String st = Store.pick(d, "statut", "traitement", "status", "etat");
        String low = st.toLowerCase(java.util.Locale.ROOT);
        if (low.equals("traitement")) return "قيد الدراسة";
        if (low.equals("approuvee")) return "مقبولة";
        if (low.equals("nonapprouvee")) return "غير مقبولة";
        return st;
    }
}
