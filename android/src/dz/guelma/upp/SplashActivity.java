package dz.guelma.upp;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * سبلاش الشعار يترسم.
 * مسجل: وسط ثم رئيسية. غير مسجل: موجة ثم دخول.
 */
public class SplashActivity extends Activity {
    private WaveView wave;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Ui.load(this);
        getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Ui.BG));
        Session.migrateLegacy(this);
        // لا حدث تثبيت من السبلاش: التثبيت يحسب بعد أول دخول ناجح
        // وولاية معروفة فقط (Stats.reportAsync في الرئيسية).
        boolean loggedIn = Session.hasAccount(this);
        // إيقاظ خادم بحث سكريبد من أول فتح: يستيقظ في الخلفية
        // أثناء تصفح الرئيسية، فالبحث في المكتبة يلقاه جاهزا.
        if (loggedIn) Campus.scribdWake();

        // غير مسجل: موجة سوداء فوق، شريط حالة أسود بأيقونات فاتحة.
        // مسجل: خلفية فاتحة، أيقونات داكنة. السفلي فاتح دائما بلا فراغ أسود.
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | (Ui.dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)
                        | (loggedIn && !Ui.dark
                                ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        if (!loggedIn) {
            wave = new WaveView(this);
            root.addView(wave, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 306)));
            wave.start();
        }

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);

        LogoView logo = new LogoView(this);
        logo.setDarkTile(loggedIn);
        logo.setElevation(Ui.dp(this, 10));
        int logoSize = Ui.dp(this, loggedIn ? 96 : 84);
        center.addView(logo, new LinearLayout.LayoutParams(logoSize, logoSize));

        TextView name = Ui.text(this, "بوابة الطالب", 28, Ui.black(this), Ui.INK);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        np.topMargin = Ui.dp(this, 18);
        center.addView(name, np);
        name.setAlpha(0f);
        name.setTranslationY(Ui.dp(this, 14));

        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        cp.gravity = Gravity.CENTER;
        root.addView(center, cp);
        setContentView(root);

        logo.setProgress(0f);
        logo.animateDraw(900, 150);
        name.animate().alpha(1f).translationY(0).setStartDelay(750).setDuration(450).start();

        long total = loggedIn ? 1500 : 1750;
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            startActivity(new Intent(this, loggedIn ? MainActivity.class : LoginActivity.class));
            overridePendingTransition(0, 0);
            finish();
        }, total);
    }

    @Override protected void onDestroy() {
        if (wave != null) wave.stop();
        super.onDestroy();
    }
}
