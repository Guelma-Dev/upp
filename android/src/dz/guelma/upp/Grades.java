package dz.guelma.upp;

import android.content.Context;

import org.json.JSONArray;

/**
 * النقاط (api-map.md §2): كشوف الفترات، علامات الامتحانات، التقييم المستمر.
 * كل سنة جامعية عندها dia تاع بطاقة تسجيلها (من /dias)، ونقاطها
 * تجلب وتخزن وحدها بمفتاح فيه dia فلا تختلط سنة بسنة.
 */
public final class Grades {
    private static String key(String name, String dia) {
        return name + "_" + dia;
    }

    /** جلب نقاط سنة واحدة بـdia تاعها. ينادى في الخلفية. */
    public static void refreshYear(Context c, String dia) {
        String uuid = Session.uuid(c);
        if (uuid.isEmpty() || dia == null || dia.isEmpty()) return;
        Store.fetch(c, key("bilans", dia),
                "/bac/" + uuid + "/dias/" + dia + "/periode/bilans");
        Store.fetch(c, key("examens", dia),
                "/planningSession/dia/" + dia + "/noteExamens");
        Store.fetch(c, key("cc", dia),
                "/controleContinue/dia/" + dia + "/notesCC");
        Store.fetch(c, key("annual", dia),
                "/bac/" + uuid + "/dia/" + dia + "/annuel/bilan");
    }

    /** السنة الحالية كيما قبل. */
    public static void refresh(Context c) {
        refreshYear(c, Identity.dia(c));
    }

    private static String cachedYear(Context c, String name, String dia) {
        String body = Store.cached(c, key(name, dia));
        // كاش النسخ قبل اختيار السنة: مفاتيح بلا dia للسنة الحالية برك
        if (body == null && dia.equals(Identity.dia(c)))
            body = Store.cached(c, name);
        return body;
    }

    public static JSONArray bilans(Context c, String dia) {
        return Store.arr(cachedYear(c, "bilans", dia));
    }
    public static JSONArray examens(Context c, String dia) {
        return Store.arr(cachedYear(c, "examens", dia));
    }
    public static JSONArray cc(Context c, String dia) {
        return Store.arr(cachedYear(c, "cc", dia));
    }
    public static org.json.JSONObject annual(Context c, String dia) {
        return Store.obj(cachedYear(c, "annual", dia));
    }

    public static JSONArray bilans(Context c) { return bilans(c, Identity.dia(c)); }
    public static JSONArray examens(Context c) { return examens(c, Identity.dia(c)); }
    public static JSONArray cc(Context c) { return cc(c, Identity.dia(c)); }
    public static org.json.JSONObject annual(Context c) {
        return annual(c, Identity.dia(c));
    }

    public static boolean hasAny(Context c, String dia) {
        return bilans(c, dia).length() > 0 || examens(c, dia).length() > 0
                || cc(c, dia).length() > 0;
    }

    public static boolean hasAny(Context c) {
        return hasAny(c, Identity.dia(c));
    }
}
