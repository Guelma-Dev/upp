package dz.guelma.upp;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.TextView;

/**
 * هوية وجبات الجامعة: ألوان، خط Cairo، بطاقات منحنية.
 * الوضع الليلي: نفس الهوية بأسود دافئ، اللوحة كلها تتبدل من هنا
 * وكل الشاشات تقرأ منها، فلا لون ثابت يبقى باهتا أو مقلوبا.
 * INK هو الحبر/السطح الأساسي (داكن نهارا، فاتح ليلا) وON_INK ما فوقه،
 * وCARD سطح البطاقات (أبيض نهارا، داكن دافئ ليلا).
 */
public final class Ui {
    public static boolean dark = false;
    public static int BG, CARD, INK, ON_INK, MUTED_ON_INK, BEIGE, WAVE_BEIGE;
    public static int MUTED, FAINT, BORDER, EDGE_SOFT, SOFT, LINE, RED, RED_BG;
    public static int TG_BG, TG_NAME, GREEN_BG, GREEN_FG, AMBER_BG, AMBER_FG;

    static { apply(false); }

    public static void apply(boolean night) {
        dark = night;
        if (!night) {
            BG = Color.rgb(240, 239, 234);        // #f0efea
            CARD = Color.WHITE;
            INK = Color.rgb(20, 19, 17);          // #141311
            ON_INK = Color.WHITE;
            MUTED_ON_INK = Color.rgb(183, 178, 163);
            BEIGE = Color.rgb(236, 233, 226);     // #ece9e2
            WAVE_BEIGE = Color.rgb(216, 210, 196);
            MUTED = Color.rgb(78, 75, 70);        // #4e4b46 كيما الوجبات
            FAINT = Color.rgb(95, 91, 84);        // #5f5b54 سطر ثانوي
            BORDER = Color.rgb(185, 179, 166);    // #b9b3a6
            EDGE_SOFT = Color.rgb(201, 194, 178); // #c9c2b2 حد الجرس/الشارات
            SOFT = Color.rgb(246, 245, 240);
            LINE = Color.rgb(231, 227, 219);      // #e7e3db
            RED = Color.rgb(198, 40, 40);
            RED_BG = Color.rgb(253, 240, 239);
            TG_BG = Color.rgb(234, 245, 252);
            TG_NAME = Color.rgb(91, 122, 143);
            GREEN_BG = Color.rgb(230, 242, 232);
            GREEN_FG = Color.rgb(27, 94, 46);
            AMBER_BG = Color.rgb(250, 243, 224);
            AMBER_FG = Color.rgb(154, 106, 0);
        } else {
            BG = Color.rgb(23, 21, 18);           // أسود دافئ
            CARD = Color.rgb(36, 33, 28);
            INK = Color.rgb(240, 239, 234);
            ON_INK = Color.rgb(20, 19, 17);
            MUTED_ON_INK = Color.rgb(95, 91, 84);
            BEIGE = Color.rgb(46, 42, 36);
            WAVE_BEIGE = Color.rgb(58, 53, 44);
            MUTED = Color.rgb(201, 196, 184);
            FAINT = Color.rgb(168, 159, 143);
            BORDER = Color.rgb(74, 69, 60);
            EDGE_SOFT = Color.rgb(85, 79, 68);
            SOFT = Color.rgb(42, 39, 33);
            LINE = Color.rgb(55, 51, 44);
            RED = Color.rgb(239, 83, 80);
            RED_BG = Color.rgb(58, 35, 32);
            TG_BG = Color.rgb(29, 43, 54);
            TG_NAME = Color.rgb(157, 184, 201);
            GREEN_BG = Color.rgb(30, 48, 36);
            GREEN_FG = Color.rgb(129, 199, 132);
            AMBER_BG = Color.rgb(56, 46, 24);
            AMBER_FG = Color.rgb(255, 213, 79);
        }
    }

    /** يقرأ اختيار الوضع الليلي المحفوظ ويطبقه قبل بناء أي شاشة. */
    public static void load(Context c) {
        apply(c.getSharedPreferences("upp_settings", Context.MODE_PRIVATE)
                .getBoolean("night_mode", false));
    }

    public static void save(Context c, boolean night) {
        c.getSharedPreferences("upp_settings", Context.MODE_PRIVATE)
                .edit().putBoolean("night_mode", night).apply();
        apply(night);
    }

    public static int alpha(int color, int a) {
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static Typeface med, bold, black;

    public static Typeface med(Context c) {
        if (med == null) med = Typeface.createFromAsset(c.getAssets(), "fonts/cairo-600.ttf");
        return med;
    }
    public static Typeface bold(Context c) {
        if (bold == null) bold = Typeface.createFromAsset(c.getAssets(), "fonts/cairo-700.ttf");
        return bold;
    }
    public static Typeface black(Context c) {
        if (black == null) black = Typeface.createFromAsset(c.getAssets(), "fonts/cairo-900.ttf");
        return black;
    }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static TextView text(Context c, String s, float sizeSp, Typeface tf, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTypeface(tf);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        return t;
    }

    public static GradientDrawable card(int fill, int stroke, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(c, 1.2f)), stroke);
        return g;
    }

    public static void press(View v) {
        v.setOnTouchListener((view, e) -> {
            if (e.getAction() == android.view.MotionEvent.ACTION_DOWN)
                view.animate().scaleX(0.975f).scaleY(0.975f).setDuration(90).start();
            else if (e.getAction() == android.view.MotionEvent.ACTION_UP
                    || e.getAction() == android.view.MotionEvent.ACTION_CANCEL)
                view.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
            return false;
        });
    }
}
