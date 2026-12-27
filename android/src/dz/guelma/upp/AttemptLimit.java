package dz.guelma.upp;

import android.content.SharedPreferences;

/**
 * حد تخمين متصاعد مشترك (كلمة مرور المسؤول ورمز قفل التطبيق):
 * 5 محاولات فاشلة ثم قفل مؤقت 30 ثانية، ثم دقيقتان، ثم 10 دقائق،
 * ثم 30 دقيقة كحد أقصى. الحالة محفوظة في prefs فلا يصفرها إغلاق
 * التطبيق، والنجاح يصفر العداد والمستوى. أثناء القفل ترفض المحاولة
 * ولا تحسب ولا تمدد القفل.
 */
final class AttemptLimit {
    private static final int MAX_FAILS = 5;
    private static final long[] LOCK_MS = {
            30_000L, 2 * 60_000L, 10 * 60_000L, 30 * 60_000L};

    private AttemptLimit() { }

    /** المتبقي من القفل بالميلي ثانية، أو 0 إن لم يكن مقفلا. */
    static long remainingMs(SharedPreferences p, String prefix) {
        long until = p.getLong(prefix + "_lock_until", 0);
        long left = until - System.currentTimeMillis();
        return left > 0 ? left : 0;
    }

    /** تسجيل محاولة فاشلة؛ عند الخامسة يبدأ القفل المتصاعد. */
    static void recordFailure(SharedPreferences p, String prefix) {
        if (remainingMs(p, prefix) > 0) return;
        int fails = p.getInt(prefix + "_fails", 0) + 1;
        SharedPreferences.Editor e = p.edit();
        if (fails >= MAX_FAILS) {
            int level = p.getInt(prefix + "_lock_level", 0);
            long dur = LOCK_MS[Math.min(level, LOCK_MS.length - 1)];
            e.putLong(prefix + "_lock_until", System.currentTimeMillis() + dur)
                    .putInt(prefix + "_lock_level", level + 1)
                    .putInt(prefix + "_fails", 0);
        } else {
            e.putInt(prefix + "_fails", fails);
        }
        e.apply();
    }

    /** نجاح الدخول يصفر العداد والمستوى والقفل. */
    static void reset(SharedPreferences p, String prefix) {
        p.edit().remove(prefix + "_fails")
                .remove(prefix + "_lock_level")
                .remove(prefix + "_lock_until")
                .apply();
    }

    /** وصف المتبقي بالعربية: ثوانٍ تحت الدقيقة، ودقائق فوقها. */
    static String waitText(long ms) {
        long secs = Math.max(1, (ms + 999) / 1000);
        if (secs < 60) return secs + " ثانية";
        long mins = (secs + 59) / 60;
        if (mins == 1) return "دقيقة";
        if (mins == 2) return "دقيقتين";
        return mins + " دقيقة";
    }
}
