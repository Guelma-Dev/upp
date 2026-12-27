package dz.guelma.upp;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.TextView;

/** هوية وجبات الجامعة: ألوان، خط Cairo، بطاقات منحنية. */
public final class Ui {
    public static final int BG = Color.rgb(240, 239, 234);      // #f0efea
    public static final int INK = Color.rgb(20, 19, 17);        // #141311
    public static final int BEIGE = Color.rgb(236, 233, 226);   // #ece9e2
    public static final int WAVE_BEIGE = Color.rgb(216, 210, 196);
    public static final int MUTED = Color.rgb(78, 75, 70);      // #4e4b46 كيما الوجبات
    public static final int FAINT = Color.rgb(95, 91, 84);      // #5f5b54 سطر ثانوي
    public static final int BORDER = Color.rgb(185, 179, 166);  // #b9b3a6
    public static final int EDGE_SOFT = Color.rgb(201, 194, 178); // #c9c2b2 حد الجرس/الشارات
    public static final int SOFT = Color.rgb(246, 245, 240);    // دائرة أيقونة خفيفة
    public static final int LINE = Color.rgb(231, 227, 219);    // #e7e3db
    public static final int RED = Color.rgb(198, 40, 40);
    public static final int RED_BG = Color.rgb(253, 240, 239);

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
