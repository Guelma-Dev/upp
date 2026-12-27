package dz.guelma.upp;

import android.content.Context;

import org.json.JSONArray;

/**
 * النقاط (api-map.md §2): كشوف الفترات، علامات الامتحانات، التقييم المستمر.
 */
public final class Grades {
    public static void refresh(Context c) {
        String uuid = Session.uuid(c);
        String dia = Identity.dia(c);
        if (uuid.isEmpty() || dia.isEmpty()) return;
        Store.fetch(c, "bilans", "/bac/" + uuid + "/dias/" + dia + "/periode/bilans");
        Store.fetch(c, "examens", "/planningSession/dia/" + dia + "/noteExamens");
        Store.fetch(c, "cc", "/controleContinue/dia/" + dia + "/notesCC");
        Store.fetch(c, "annual", "/bac/" + uuid + "/dia/" + dia + "/annuel/bilan");
    }

    public static JSONArray bilans(Context c) { return Store.arr(Store.cached(c, "bilans")); }
    public static JSONArray examens(Context c) { return Store.arr(Store.cached(c, "examens")); }
    public static JSONArray cc(Context c) { return Store.arr(Store.cached(c, "cc")); }
    public static org.json.JSONObject annual(Context c) {
        return Store.obj(Store.cached(c, "annual"));
    }

    public static boolean hasAny(Context c) {
        return bilans(c).length() > 0 || examens(c).length() > 0 || cc(c).length() > 0;
    }
}
