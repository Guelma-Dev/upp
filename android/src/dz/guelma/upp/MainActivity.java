package dz.guelma.upp;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * الشاشات الأصلية بالبيانات الحية، تصميم بمستوى وجبات الجامعة:
 * أيقونات خطية، بطاقات بيضاء مدورة، مسافات مضغوطة، فصحى قصيرة.
 * العرض من الكاش أولا، والتحديث في الخلفية بلا مسح المعروض.
 */
public class MainActivity extends Activity {
    private FrameLayout content;
    private LinearLayout nav;
    private final String[] tabs = {"الرئيسية", "النقاط", "البطاقة", "المكتبة", "حسابي"};
    private final int[] tabIcons = {Icons.HOME, Icons.POINTS, Icons.CARD, Icons.BOOK, Icons.USER};
    private int current = 0;
    // مكدس تنقل حقيقي: الرجوع للقسم/التبويب السابق، والرئيسية آخر محطة
    private final java.util.Deque<View> backStack = new java.util.ArrayDeque<>();
    private View currentView;
    private FrameLayout shellRef;
    private LinearLayout rootRef;
    private View lockOverlay;
    private View updateOverlay;
    private boolean wasStopped = false;
    private org.json.JSONArray announcements;
    private int statusInset = 0;
    private View topScrim;
    private boolean refreshing = false;
    // جلب النقاط وحدها: يطفى كي تكمل طلبات النقاط، ماشي كي يكمل كلش
    private volatile boolean gradesLoading = false;
    private boolean suppressAnim = false;
    private WebView scribdWeb;
    private boolean adminBootstrap = false;
    // نبض إبقاء خادم بحث سكريبد مستيقظا ما دام التطبيق في الواجهة:
    // كل 10 دقائق (ينام بعد 15)، ويوقف عند الخروج من الواجهة.
    private final Handler scribdPulse = new Handler(Looper.getMainLooper());
    private final Runnable scribdPulseRun = new Runnable() {
        @Override public void run() {
            Campus.scribdWake();
            scribdPulse.postDelayed(this, 10 * 60 * 1000L);
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Ui.load(this);
        getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Ui.BG));
        Session.migrateLegacy(this);
        Admin.restore(this);
        // هوية المسؤول تتحقق خادميا (لا هاش في APK): عند وصول
        // النتيجة يعاد بناء التبويب الحالي إن ظهر مدخل المسؤول.
        Admin.refreshIdentityAsync(this, () -> runOnUiThread(() -> {
            if (!isFinishing() && Admin.isAdmin(this)) refreshInPlace();
        }));
        LinearLayout root = new LinearLayout(this);
        rootRef = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackground(Ui.card(Ui.INK, 0, 26, this));
        nav.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        LinearLayout.LayoutParams navP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        navP.setMargins(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        root.addView(nav, navP);
        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 5));
            Icons icon = new Icons(this, tabIcons[i], Ui.MUTED_ON_INK, 1.9f);
            item.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 21), Ui.dp(this, 21)));
            TextView label = Ui.text(this, tabs[i], 10.5f, Ui.bold(this), Ui.MUTED_ON_INK);
            label.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(this, 2);
            item.addView(label, lp);
            item.setOnClickListener(v -> {
                select(idx);
                // كشف فارغ بلا جلب جار: عاود الجلب بدل «جاري الجلب» معلقة
                if (idx == 1 && !refreshing && !Grades.hasAny(this)) refreshAll();
            });
            Ui.press(item);
            nav.addView(item, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        // شريط الحالة مدمج: شفاف والمحتوى يمر تحته بسلاسة،
        // تدرج خفيف بلون الخلفية فوقه يخلي الأيقونات الداكنة مقروءة
        // والبطاقات ما تتقصش بحواف مربعة عند التمرير
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        applySystemBars();
        FrameLayout shell = new FrameLayout(this);
        shellRef = shell;
        shell.setBackgroundColor(Ui.BG);
        shell.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        topScrim = new View(this);
        topScrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Ui.BG, Color.TRANSPARENT}));
        topScrim.setClickable(false);
        shell.addView(topScrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 28)));
        getWindow().getDecorView().setOnApplyWindowInsetsListener((v, insets) -> {
            int top = insets.getSystemWindowInsetTop();
            int bottom = insets.getSystemWindowInsetBottom();
            root.setPadding(0, 0, 0, bottom);
            FrameLayout.LayoutParams sp = (FrameLayout.LayoutParams) topScrim.getLayoutParams();
            sp.height = top + Ui.dp(this, 14);
            topScrim.setLayoutParams(sp);
            if (top != statusInset) {
                statusInset = top;
                if (content.getChildCount() > 0) refreshInPlace();
            }
            return insets;
        });
        setContentView(shell);
        // أول عرض بلا حركة دخول: alpha 0 فوق الخلفية كان اللمعة البيضاء
        suppressAnim = true;
        try { select(0); } finally { suppressAnim = false; }
        refreshAll();
        Notify.ensureChannel(this);
        ClassReminder.scheduleAll(this);
        // وجبات الجامعة داخل بوابة الطالب: تسليح الحجز التلقائي،
        // وتعويض جولة فائتة قريبة عند الفتح إن وجدت.
        MealAuto.schedule(this);
        if (MealAuto.missedSlot(this))
            new Thread(() -> MealAuto.run(this, false)).start();
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{
                    android.Manifest.permission.POST_NOTIFICATIONS}, 41);
        Updater.check(this, updateCallback());
        Stats.reportAsync(this);
        Push.init(this);
        Stats.checkSupportRepliesAsync(this);
        fetchServerNotifications();
        Stats.fetchAnnouncements(this, (r, err) -> {
            org.json.JSONArray srv = Stats.announcementsOf(r);
            if (srv.length() > 0) {
                announcements = srv;
                if (current == 0) refreshInPlace();
            }
        });
        maybeLock();
    }

    private void refreshAll() {
        if (refreshing) return;
        refreshing = true;
        gradesLoading = true;
        new Thread(() -> {
            try {
                if (!Session.valid(this)) Net.relogin(this);
                Identity.refresh(this);
                Grades.refresh(this);
                Subjects.refresh(this);
            } catch (Exception ignored) {
            } finally {
                // النقاط وصلت (أو فشلت): حدّث الشاشة دروك، ما تستناش
                // PMS والصور والباص (عشرات الطلبات بمهلات طويلة)
                gradesLoading = false;
                runOnUiThread(this::refreshInPlace);
            }
            try {
                Services.refresh(this);
                Meals.refresh(this);
                Campus.refreshPms(this);
                Campus.refreshBus(this);
                Photo.refresh(this);
                Photo.refreshLogo(this);
                Notify.scanPms(this);
                ClassReminder.scheduleAll(this);
            } catch (Exception ignored) {
            } finally {
                refreshing = false;
                gradesLoading = false;
                // الولاية وصلت مع تحديث الخدمات/الوجبات: دروك يرسل
                // حدث التثبيت/الدخول بها، لا قبلها بولاية مجهولة.
                Stats.reportAsync(this);
                runOnUiThread(this::refreshInPlace);
            }
        }).start();
    }

    private static final int REQ_PHOTO = 77;

    /** اختيار صورة محلية من الهاتف بديلا لصورة الوزارة. */
    private void pickLocalPhoto() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(
                    Intent.createChooser(intent, "صورة الطالب"), REQ_PHOTO);
        } catch (Exception e) {
            Toast.makeText(this, "تعذر فتح الصور", Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode,
                                              Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PHOTO || resultCode != RESULT_OK
                || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        new Thread(() -> {
            boolean ok = Photo.saveLocal(this, uri);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                Toast.makeText(this, ok ? "حفظت الصورة" : "تعذر حفظ الصورة",
                        Toast.LENGTH_SHORT).show();
                if (ok) refreshInPlace();
            });
        }).start();
    }

    /**
     * تحديث المحتوى بعد وصول البيانات بلا قفزة: نفس التبويب يعاد
     * بناؤه بلا حركة دخول، وموضع التمرير يرجع كما كان.
     */
    private void refreshInPlace() {
        if (isFinishing() || !backStack.isEmpty() || currentView == null) return;
        ScrollView old = findScroll(currentView);
        final int y = old == null ? 0 : old.getScrollY();
        suppressAnim = true;
        try {
            select(current);
        } finally {
            suppressAnim = false;
        }
        if (y > 0) {
            ScrollView fresh = findScroll(currentView);
            if (fresh != null) fresh.post(() -> fresh.scrollTo(0, y));
        }
    }

    private static ScrollView findScroll(View v) {
        if (v instanceof ScrollView) return (ScrollView) v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ScrollView f = findScroll(g.getChildAt(i));
                if (f != null) return f;
            }
        }
        return null;
    }

    private void select(int idx) {
        destroyScribd();
        backStack.clear();
        current = idx;
        for (int i = 0; i < nav.getChildCount(); i++) {
            LinearLayout item = (LinearLayout) nav.getChildAt(i);
            boolean active = i == idx;
            item.setBackground(active ? Ui.card(Ui.ON_INK, 0, 999, this) : null);
            ((Icons) item.getChildAt(0)).setColor(active ? Ui.INK : Ui.MUTED_ON_INK);
            ((TextView) item.getChildAt(1)).setTextColor(active ? Ui.INK : Ui.MUTED_ON_INK);
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) item.getLayoutParams();
            p.weight = active ? 1.35f : 1f;
            item.setLayoutParams(p);
        }
        View screen;
        switch (idx) {
            case 1: screen = grades(); break;
            case 2: screen = cardScreen(); break;
            case 3: screen = library(); break;
            case 4: screen = account(); break;
            default: screen = home();
        }
        showScreen(screen);
    }

    private void showScreen(View screen) {
        currentView = screen;
        content.removeAllViews();
        content.addView(screen, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        if (!suppressAnim) {
            screen.setAlpha(0f);
            screen.setTranslationY(Ui.dp(this, 10));
            screen.animate().alpha(1f).translationY(0).setDuration(220).start();
        }
    }

    private void subScreen(String title, View body) {
        showSub(title, body, true);
    }

    private void showSub(String title, View body, boolean push) {
        if (push && currentView != null) backStack.push(currentView);
        // دخول PMS موجة كاملة العرض كيما اللوكال: بلا حشو جانبي يقصها
        // عارض سكريبد كامل الشاشة كيما القديمة: بلا تمرير خارجي يخنق المشغل
        boolean viewer = "scribdViewer".equals(body.getTag());
        boolean fullBleed = viewer || "pmsLogin".equals(body.getTag());
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(fullBleed ? 0 : Ui.dp(this, 18),
                statusInset + Ui.dp(this, 16),
                fullBleed ? 0 : Ui.dp(this, 18), Ui.dp(this, 8));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        if (fullBleed) head.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 18), 0);
        head.addView(Ui.text(this, title, 24, Ui.black(this), Ui.INK),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        FrameLayout back = circleBtn(Icons.BACK);
        back.setContentDescription("رجوع");
        back.setOnClickListener(v -> goBack());
        head.addView(back);
        col.addView(head);
        if (viewer) {
            LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
            vp.topMargin = Ui.dp(this, 10);
            col.addView(body, vp);
            showScreen(col);
            return;
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(0, fullBleed ? Ui.dp(this, 10) : Ui.dp(this, 6),
                0, Ui.dp(this, 16));
        inner.addView(body);
        scroll.addView(inner);
        col.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        showScreen(col);
    }

    private FrameLayout circleBtn(int iconKind) {
        FrameLayout box = new FrameLayout(this);
        Icons icon = new Icons(this, iconKind, Ui.INK, 1.9f);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20));
        ip.gravity = Gravity.CENTER;
        box.addView(icon, ip);
        box.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        Ui.press(box);
        return box;
    }

    private void destroyScribd() {
        if (scribdWeb == null) return;
        WebView w = scribdWeb;
        scribdWeb = null;
        try {
            w.stopLoading();
            w.loadUrl("about:blank");
            w.clearHistory();
            android.view.ViewGroup parent = (android.view.ViewGroup) w.getParent();
            if (parent != null) parent.removeView(w);
            w.destroy();
        } catch (Exception ignored) { }
    }

    private void goBack() {
        // الرجوع من العارض يرجع لنتائج سكريبد مباشرة كيما غلق نافذة القديمة
        destroyScribd();
        if (!backStack.isEmpty()) {
            showScreen(backStack.pop());
        } else if (current != 0) {
            select(0);
        } else {
            finish();
        }
    }

    @Override public void onBackPressed() {
        if (lockOverlay != null) return;
        if (updateOverlay != null
                && !Boolean.TRUE.equals(updateOverlay.getTag())) {
            shellRef.removeView(updateOverlay);
            updateOverlay = null;
            return;
        }
        goBack();
    }

    @Override protected void onStop() {
        super.onStop();
        wasStopped = true;
        // قسم المسؤول لا يقفل عند الخروج: جلسته المحفوظة المشفرة تبقى،
        // ولا تمسح إلا بزر القفل أو الخروج من الحساب.
    }

    @Override protected void onResume() {
        super.onResume();
        scribdPulse.removeCallbacks(scribdPulseRun);
        scribdPulseRun.run();
        if (wasStopped) {
            wasStopped = false;
            maybeLock();
        }
    }

    @Override protected void onPause() {
        scribdPulse.removeCallbacks(scribdPulseRun);
        super.onPause();
    }

    // ================= قفل التطبيق =================
    private void maybeLock() {
        if (!AppLock.enabled(this) || lockOverlay != null || shellRef == null) return;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setBackgroundColor(Ui.BG);
        col.setClickable(true);
        col.setFocusable(true);
        col.setPadding(Ui.dp(this, 36), Ui.dp(this, 24), Ui.dp(this, 36), Ui.dp(this, 24));
        LogoView logo = new LogoView(this);
        LinearLayout.LayoutParams logoP = new LinearLayout.LayoutParams(
                Ui.dp(this, 84), Ui.dp(this, 84));
        logoP.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(logo, logoP);
        TextView title = Ui.text(this, "بوابة الطالب مقفلة", 20, Ui.black(this), Ui.INK);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.topMargin = Ui.dp(this, 18);
        col.addView(title, tp);
        EditText pin = new EditText(this);
        pin.setHint("رمز القفل");
        pin.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setGravity(Gravity.CENTER);
        pin.setTextSize(20);
        pin.setTypeface(Ui.bold(this));
        pin.setTextColor(Ui.INK);
        pin.setHintTextColor(Ui.MUTED);
        pin.setBackground(Ui.card(Ui.CARD, Ui.LINE, 18, this));
        pin.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        LinearLayout.LayoutParams pinP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        pinP.topMargin = Ui.dp(this, 20);
        col.addView(pin, pinP);
        TextView lockMsg = Ui.text(this, "", 13.5f, Ui.bold(this), Ui.MUTED);
        lockMsg.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lmP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lmP.topMargin = Ui.dp(this, 10);
        long pinWait = AppLock.lockRemainingMs(this);
        if (pinWait > 0)
            lockMsg.setText("محاولات كثيرة، حاول بعد "
                    + AttemptLimit.waitText(pinWait));
        col.addView(lockMsg, lmP);
        TextView open = Ui.text(this, "فتح", 15, Ui.bold(this), Ui.ON_INK);
        open.setGravity(Gravity.CENTER);
        open.setBackground(Ui.card(Ui.INK, 0, 999, this));
        open.setPadding(Ui.dp(this, 22), Ui.dp(this, 13), Ui.dp(this, 22), Ui.dp(this, 13));
        LinearLayout.LayoutParams openP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        openP.topMargin = Ui.dp(this, 14);
        open.setOnClickListener(v -> {
            long wait = AppLock.lockRemainingMs(this);
            if (wait > 0) {
                pin.setText("");
                lockMsg.setText("محاولات كثيرة، حاول بعد "
                        + AttemptLimit.waitText(wait));
                Toast.makeText(this, "محاولات كثيرة، حاول بعد "
                        + AttemptLimit.waitText(wait),
                        Toast.LENGTH_LONG).show();
                return;
            }
            if (AppLock.check(this, pin.getText().toString().trim())) {
                shellRef.removeView(lockOverlay);
                lockOverlay = null;
            } else {
                pin.setText("");
                long left = AppLock.lockRemainingMs(this);
                if (left > 0) {
                    lockMsg.setText("محاولات كثيرة، حاول بعد "
                            + AttemptLimit.waitText(left));
                    Toast.makeText(this, "محاولات كثيرة، حاول بعد "
                            + AttemptLimit.waitText(left),
                            Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, "رمز غير صحيح",
                            Toast.LENGTH_SHORT).show();
                }
            }
        });
        Ui.press(open);
        col.addView(open, openP);
        if (AppLock.biometricAvailable(this)) {
            TextView bio = Ui.text(this, "فتح بالبصمة", 14, Ui.bold(this), Ui.INK);
            bio.setGravity(Gravity.CENTER);
            bio.setBackground(Ui.card(Ui.CARD, Ui.LINE, 999, this));
            bio.setPadding(Ui.dp(this, 22), Ui.dp(this, 12), Ui.dp(this, 22), Ui.dp(this, 12));
            LinearLayout.LayoutParams bioP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            bioP.topMargin = Ui.dp(this, 10);
            bio.setOnClickListener(v -> promptBiometric());
            Ui.press(bio);
            col.addView(bio, bioP);
        }
        lockOverlay = col;
        shellRef.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void promptBiometric() {
        if (android.os.Build.VERSION.SDK_INT < 28) return;
        android.hardware.biometrics.BiometricPrompt prompt =
                new android.hardware.biometrics.BiometricPrompt.Builder(this)
                        .setTitle("فتح بوابة الطالب")
                        .setNegativeButton("رمز القفل", getMainExecutor(),
                                (d, w) -> { })
                        .build();
        prompt.authenticate(new android.os.CancellationSignal(), getMainExecutor(),
                new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(
                            android.hardware.biometrics.BiometricPrompt
                                    .AuthenticationResult result) {
                        AppLock.onBiometricSuccess(MainActivity.this);
                        if (lockOverlay != null) {
                            shellRef.removeView(lockOverlay);
                            lockOverlay = null;
                        }
                    }
                });
    }

    // ================= قناة التحديث والإعلانات =================
    private Updater.Callback updateCallback() {
        return new Updater.Callback() {
            @Override public void onUpdate(JSONObject info, boolean mandatory) {
                showUpdateCard(info, mandatory);
            }
            @Override public void onAnnouncements(org.json.JSONArray list) {
                announcements = list;
                if (backStack.isEmpty() && current == 0) select(0);
            }
        };
    }

    private static String mb(long bytes) {
        return String.format(Locale.US, "%.1f", bytes / 1048576.0);
    }

    private void showUpdateCard(JSONObject info, boolean mandatory) {
        if (updateOverlay != null || shellRef == null) return;
        FrameLayout dim = new FrameLayout(this);
        dim.setBackgroundColor(Color.argb(120, 20, 19, 17));
        dim.setClickable(true);
        dim.setFocusable(true);
        dim.setTag(mandatory);
        LinearLayout card = mealsCard();
        card.setPadding(Ui.dp(this, 24), Ui.dp(this, 26), Ui.dp(this, 24), Ui.dp(this, 22));
        card.setGravity(Gravity.CENTER_HORIZONTAL);

        LogoView logo = new LogoView(this);
        LinearLayout.LayoutParams logoP = new LinearLayout.LayoutParams(
                Ui.dp(this, 76), Ui.dp(this, 76));
        logoP.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(logo, logoP);
        logo.animateDraw(900, 120);

        TextView title = Ui.text(this, "تحديث متوفر", 22, Ui.black(this), Ui.INK);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        titleP.topMargin = Ui.dp(this, 16);
        card.addView(title, titleP);

        String ver = info.optString("versionName", "");
        if (!ver.isEmpty()) {
            TextView pill = Ui.text(this, "الإصدار " + ver, 13.5f, Ui.bold(this), Ui.INK);
            pill.setGravity(Gravity.CENTER);
            pill.setBackground(Ui.card(Ui.BEIGE, 0, 999, this));
            pill.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 6));
            LinearLayout.LayoutParams pillP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            pillP.gravity = Gravity.CENTER_HORIZONTAL;
            pillP.topMargin = Ui.dp(this, 10);
            card.addView(pill, pillP);
        }
        String notes = info.optString("notes", "");
        if (!notes.isEmpty()) {
            TextView nv = Ui.text(this, notes, 14, Ui.med(this), Ui.MUTED);
            nv.setGravity(Gravity.CENTER);
            nv.setLineSpacing(0, 1.5f);
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            np.topMargin = Ui.dp(this, 12);
            card.addView(nv, np);
        }

        // دائرة نسبة التنزيل
        FrameLayout ringBox = new FrameLayout(this);
        DownloadRing ring = new DownloadRing(this);
        ringBox.addView(ring, new FrameLayout.LayoutParams(
                Ui.dp(this, 138), Ui.dp(this, 138), Gravity.CENTER));
        TextView pct = Ui.text(this, "0%", 30, Ui.black(this), Ui.INK);
        pct.setGravity(Gravity.CENTER);
        ringBox.addView(pct, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        LinearLayout.LayoutParams ringP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 146));
        ringP.topMargin = Ui.dp(this, 18);
        ringBox.setVisibility(View.GONE);
        card.addView(ringBox, ringP);

        TextView status = Ui.text(this, "", 14.5f, Ui.bold(this), Ui.INK);
        status.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams statusP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusP.topMargin = Ui.dp(this, 10);
        status.setVisibility(View.GONE);
        card.addView(status, statusP);

        TextView sizes = Ui.text(this, "", 13, Ui.med(this), Ui.MUTED);
        sizes.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sizesP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sizesP.topMargin = Ui.dp(this, 4);
        sizes.setVisibility(View.GONE);
        card.addView(sizes, sizesP);

        TextView now = Ui.text(this, "تحديث الآن", 15.5f, Ui.bold(this), Ui.ON_INK);
        now.setGravity(Gravity.CENTER);
        now.setBackground(Ui.card(Ui.INK, 0, 999, this));
        now.setPadding(Ui.dp(this, 22), Ui.dp(this, 15), Ui.dp(this, 22), Ui.dp(this, 15));
        LinearLayout.LayoutParams nowP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nowP.topMargin = Ui.dp(this, 20);
        card.addView(now, nowP);

        TextView later = null;
        if (!mandatory) {
            later = Ui.text(this, "لاحقا", 14.5f, Ui.bold(this), Ui.MUTED);
            later.setGravity(Gravity.CENTER);
            later.setPadding(Ui.dp(this, 22), Ui.dp(this, 12),
                    Ui.dp(this, 22), Ui.dp(this, 6));
            LinearLayout.LayoutParams laterP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            laterP.topMargin = Ui.dp(this, 6);
            later.setOnClickListener(v -> {
                shellRef.removeView(dim);
                updateOverlay = null;
            });
            Ui.press(later);
            card.addView(later, laterP);
        }
        final TextView laterRef = later;
        final long total = info.optLong("size");
        Runnable[] startRef = new Runnable[1];
        Runnable start = () -> {
            now.setVisibility(View.GONE);
            if (laterRef != null) laterRef.setVisibility(View.GONE);
            ringBox.setVisibility(View.VISIBLE);
            status.setVisibility(View.VISIBLE);
            sizes.setVisibility(View.VISIBLE);
            status.setTextColor(Ui.INK);
            status.setText("جاري التنزيل");
            ring.setFraction(0f);
            pct.setText("0%");
            sizes.setText("0.0 / " + mb(total) + " م.ب");
            Updater.download(this, info, new Updater.Progress() {
                @Override public void onProgress(long done, long tot) {
                    float f = tot > 0 ? (float) done / tot : 0f;
                    ring.setFraction(f);
                    pct.setText(Math.round(f * 100) + "%");
                    sizes.setText(mb(done) + " / " + mb(tot) + " م.ب");
                }
                @Override public void onVerifying() {
                    ring.setFraction(1f);
                    pct.setText("100%");
                    status.setText("جاري التحقق");
                }
                @Override public void onDone(java.io.File apk, String error) {
                    if (apk != null) {
                        status.setText("جاهز للتثبيت");
                        sizes.setText(mb(total) + " م.ب");
                        now.setText("تثبيت");
                        now.setVisibility(View.VISIBLE);
                        now.setOnClickListener(v -> Updater.install(MainActivity.this, apk));
                        Updater.install(MainActivity.this, apk);
                    } else {
                        Updater.markFailed(MainActivity.this, info.optInt("versionCode"));
                        status.setTextColor(Ui.RED);
                        status.setText("تعذر تنزيل التحديث");
                        now.setText("إعادة المحاولة");
                        now.setVisibility(View.VISIBLE);
                        now.setOnClickListener(v -> startRef[0].run());
                        if (laterRef != null) laterRef.setVisibility(View.VISIBLE);
                    }
                }
            });
        };
        startRef[0] = start;
        now.setOnClickListener(v -> start.run());
        Ui.press(now);

        FrameLayout.LayoutParams cardP = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        cardP.setMargins(Ui.dp(this, 28), 0, Ui.dp(this, 28), 0);
        dim.addView(card, cardP);
        updateOverlay = dim;
        shellRef.addView(dim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        card.setAlpha(0f);
        card.setScaleX(0.94f);
        card.setScaleY(0.94f);
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240).start();
    }

    /** شريط إعلان من announcements.json، يتسكر ويتذكر بمعرفه. */
    private View announcementStrip() {
        if (announcements == null) return null;
        android.content.SharedPreferences p =
                getSharedPreferences("upp_ann", MODE_PRIVATE);
        for (int i = 0; i < announcements.length(); i++) {
            JSONObject a = announcements.optJSONObject(i);
            if (a == null) continue;
            String id = a.optString("id", "ann" + i);
            if (p.getBoolean("dismissed_" + id, false)) continue;
            String title = a.optString("title", "");
            String body = a.optString("body", "");
            if (title.isEmpty() && body.isEmpty()) continue;
            String annWilaya = a.optString("wilaya", "").trim();
            if (!annWilaya.isEmpty()
                    && !annWilaya.equals(Meals.wilaya(this))) continue;
            LinearLayout strip = new LinearLayout(this);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            strip.setGravity(Gravity.CENTER_VERTICAL);
            strip.setBackground(Ui.card(Ui.BEIGE, Ui.EDGE_SOFT, 20, this));
            strip.setPadding(Ui.dp(this, 16), Ui.dp(this, 12),
                    Ui.dp(this, 12), Ui.dp(this, 12));
            LinearLayout tx = new LinearLayout(this);
            tx.setOrientation(LinearLayout.VERTICAL);
            if (!title.isEmpty())
                tx.addView(Ui.text(this, title, 14.5f, Ui.bold(this), Ui.INK));
            if (!body.isEmpty())
                tx.addView(Ui.text(this, body, 12.5f, Ui.med(this), Ui.MUTED));
            strip.addView(tx, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView close = Ui.text(this, "✕", 15, Ui.bold(this), Ui.MUTED);
            close.setGravity(Gravity.CENTER);
            close.setPadding(Ui.dp(this, 10), Ui.dp(this, 6),
                    Ui.dp(this, 10), Ui.dp(this, 6));
            close.setOnClickListener(v -> {
                p.edit().putBoolean("dismissed_" + id, true).apply();
                if (backStack.isEmpty() && current == 0) select(0);
            });
            Ui.press(close);
            strip.addView(close);
            String url = a.optString("url", "");
            if (url.startsWith("https://"))
                strip.setOnClickListener(v -> openUrl(url));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            sp.topMargin = Ui.dp(this, 12);
            strip.setLayoutParams(sp);
            return strip;
        }
        return null;
    }

    private ScrollView scrollCol(LinearLayout[] holder) {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 18), statusInset + Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 18));
        scroll.addView(col);
        holder[0] = col;
        return scroll;
    }

    private LinearLayout whiteCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.card(Ui.CARD, Ui.LINE, 24, this));
        card.setElevation(Ui.dp(this, 1.5f));
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4));
        return card;
    }

    /** بطاقة عنصر بيضاء مدورة كيما بطاقة التحية: عنوان واضح وميتا وشارة. */
    private LinearLayout itemCard(LinearLayout col, int iconKind, String title,
                                  String meta, View badgeView) {
        LinearLayout card = whiteCard();
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (iconKind >= 0) {
            Icons icon = new Icons(this, iconKind, Ui.INK, 1.6f);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                    Ui.dp(this, 20), Ui.dp(this, 20));
            ip.setMarginEnd(Ui.dp(this, 12));
            row.addView(icon, ip);
        }
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView tv = Ui.text(this, title, 15.5f, Ui.bold(this), Ui.INK);
        tx.addView(tv);
        if (meta != null && !meta.isEmpty()) {
            TextView mv = Ui.text(this, meta, 12.5f, Ui.med(this), Ui.MUTED);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            mp.topMargin = Ui.dp(this, 3);
            tx.addView(mv, mp);
        }
        row.addView(tx, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (badgeView != null) {
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            bp.setMarginStart(Ui.dp(this, 10));
            row.addView(badgeView, bp);
        }
        card.addView(row);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.topMargin = Ui.dp(this, 10);
        card.setLayoutParams(cp);
        col.addView(card);
        return card;
    }

    private TextView chip(String text, boolean dark) {
        TextView ch = Ui.text(this, text, 11.5f, Ui.bold(this), dark ? Ui.ON_INK : Ui.INK);
        ch.setBackground(Ui.card(dark ? Ui.INK : Ui.BEIGE, 0, 999, this));
        ch.setPadding(Ui.dp(this, 10), Ui.dp(this, 3), Ui.dp(this, 10), Ui.dp(this, 3));
        ch.setGravity(Gravity.CENTER);
        return ch;
    }

    private void divider(LinearLayout list) {
        View div = new View(this);
        div.setBackgroundColor(Ui.LINE);
        list.addView(div, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1));
    }

    /** صف مضغوط: أيقونة اختيارية بلا خلفية، عنوان وميتا، شارة صغيرة. */
    private LinearLayout addRow(LinearLayout list, int iconKind, String title,
                                String meta, String chipText, boolean last) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        if (iconKind >= 0) {
            FrameLayout circle = new FrameLayout(this);
            Icons icon = new Icons(this, iconKind, Ui.INK, 1.6f);
            FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18));
            ip.gravity = Gravity.CENTER;
            circle.addView(icon, ip);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34));
            cp.setMarginEnd(Ui.dp(this, 12));
            row.addView(circle, cp);
        }
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = Ui.text(this, title, 14.5f, Ui.bold(this), Ui.INK);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(titleView);
        if (meta != null && !meta.isEmpty()) {
            TextView mv = Ui.text(this, meta, 12, Ui.med(this), Ui.MUTED);
            mv.setSingleLine(true);
            mv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mp.topMargin = Ui.dp(this, 2);
            tx.addView(mv, mp);
        }
        row.addView(tx, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (chipText != null && !chipText.isEmpty()) {
            LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            chp.setMarginStart(Ui.dp(this, 10));
            row.addView(chip(chipText, false), chp);
        }
        list.addView(row);
        if (!last) divider(list);
        return row;
    }

    private void section(LinearLayout col, String title, String side) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(Ui.text(this, title, 16.5f, Ui.black(this), Ui.INK),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (side != null && !side.isEmpty())
            row.addView(Ui.text(this, side, 12, Ui.bold(this), Ui.MUTED));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = Ui.dp(this, 20);
        sp.bottomMargin = Ui.dp(this, 9);
        col.addView(row, sp);
    }

    private void emptySmall(LinearLayout col, String text) {
        LinearLayout card = whiteCard();
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        TextView t = Ui.text(this, text, 13.5f, Ui.bold(this), Ui.MUTED);
        t.setGravity(Gravity.CENTER);
        card.addView(t);
        col.addView(card);
    }


    // ================= مكونات مشتركة: إحصائيات، شبكة، بانر =================

    /** قيمة نظيفة للعرض: ترجمة حالات، قص وقت، إخفاء روابط وtrue/false. */
    private static String cleanVal(String raw) {
        if (raw == null) return "";
        String v = raw.trim();
        if (v.isEmpty() || "null".equals(v)) return "";
        if (v.startsWith("http://") || v.startsWith("https://")) return "";
        String low = v.toLowerCase(Locale.ROOT);
        switch (low) {
            case "true": return "نعم";
            case "false": return "لا";
            case "validee": case "valide": case "approuvee": case "acceptee":
                return "مصادق عليها";
            case "rejetee": case "refusee": case "nonapprouvee": return "مرفوضة";
            case "traitement": case "en_cours": case "encours": case "pending":
                return "قيد الدراسة";
            case "paye": case "payee": return "مدفوع";
            case "non_paye": case "impaye": return "غير مدفوع";
            default: break;
        }
        if (v.matches("\\d{4}-\\d{2}-\\d{2}T.*")) return v.substring(0, 10);
        return v;
    }

    /**
     * بطاقة رقم كيما وجبات الجامعة (Ext.monoTile): أيقونة حبر سمك 1.9
     * داخل بلاطة بيج TRACK ‏#ece9e2 زواياها 12، رقم كبير، عنوان صغير.
     */
    private LinearLayout statCard(int icon, String value, String label,
                                  View.OnClickListener click) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.card(Ui.CARD, Ui.LINE, 24, this));
        card.setElevation(Ui.dp(this, 1.5f));
        card.setPadding(Ui.dp(this, 13), Ui.dp(this, 12), Ui.dp(this, 13), Ui.dp(this, 11));
        card.addView(monoTile(icon, 40, 14, 20, Ui.INK));
        TextView val = Ui.text(this, value, 23, Ui.black(this), Ui.INK);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vp.topMargin = Ui.dp(this, 6);
        card.addView(val, vp);
        TextView lab = Ui.text(this, label, 11, Ui.bold(this), Ui.MUTED);
        lab.setSingleLine(true);
        lab.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(lab);
        if (click != null) { card.setOnClickListener(click); Ui.press(card); }
        return card;
    }

    /** إحصائيات: بارات طولية، بارين في الصف، بلا مربعات. */
    private void statRow(LinearLayout col, int[] icons, String[] values,
                         String[] labels, View.OnClickListener[] clicks) {
        for (int r = 0; r < values.length; r += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = r; i < Math.min(r + 2, values.length); i++) {
                LinearLayout bar = new LinearLayout(this);
                bar.setOrientation(LinearLayout.HORIZONTAL);
                bar.setGravity(Gravity.CENTER_VERTICAL);
                bar.setBackground(Ui.card(Ui.CARD, Ui.LINE, 999, this));
                bar.setElevation(Ui.dp(this, 1.5f));
                bar.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
                bar.addView(monoTile(icons[i], 34, 11, 17, Ui.INK));
                LinearLayout tx = new LinearLayout(this);
                tx.setOrientation(LinearLayout.VERTICAL);
                TextView val = Ui.text(this, values[i], 17, Ui.black(this), Ui.INK);
                val.setSingleLine(true);
                tx.addView(val);
                TextView lab = Ui.text(this, labels[i], 11, Ui.bold(this), Ui.MUTED);
                lab.setSingleLine(true);
                lab.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tx.addView(lab);
                LinearLayout.LayoutParams txp = new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                txp.setMarginStart(Ui.dp(this, 10));
                bar.addView(tx, txp);
                if (clicks != null && clicks[i] != null) {
                    bar.setOnClickListener(clicks[i]);
                    Ui.press(bar);
                }
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (i > r) tp.setMarginStart(Ui.dp(this, 10));
                row.addView(bar, tp);
            }
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rp.topMargin = Ui.dp(this, r == 0 ? 12 : 10);
            col.addView(row, rp);
        }
    }

    /** وصول سريع: شريط حبات منزلق (عائلة ٣ التي اختارها محمد 2026-12-27
     *  من upp-quick-access-designs.html كما هي): حبات بيضاء #fffdf9 بحد
     *  #e0dacb وزوايا كاملة، أيقونة خطية 21 بلا مربع بيج واسم 14.5،
     *  فجوة 10، الشريط يمتد لحافتي الشاشة وطرف الحبة التالية ظاهر،
     *  ونقاط مؤشر تحتها تتحرك مع التمرير. */
    private void quickStrip(LinearLayout col, int[] icons, String[] labels,
                            View.OnClickListener[] clicks) {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        // حشوة بداية/نهاية 18 كيما هامش الشاشة: أول حبة محاذية للمحتوى
        // والشريط نفسه ممتد للحافتين فطرف التالية يبان عند الحافة
        row.setPaddingRelative(Ui.dp(this, 18), Ui.dp(this, 4),
                Ui.dp(this, 18), Ui.dp(this, 8));
        for (int i = 0; i < labels.length; i++) {
            LinearLayout pill = new LinearLayout(this);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setBackground(Ui.card(Ui.CARD,
                    Ui.BORDER, 999, this));
            pill.setPaddingRelative(Ui.dp(this, 18), Ui.dp(this, 11),
                    Ui.dp(this, 20), Ui.dp(this, 11));
            Icons ic = new Icons(this, icons[i], Ui.INK, 1.7f);
            pill.addView(ic, new LinearLayout.LayoutParams(
                    Ui.dp(this, 21), Ui.dp(this, 21)));
            TextView lab = Ui.text(this, labels[i], 14.5f, Ui.bold(this), Ui.INK);
            lab.setSingleLine(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(Ui.dp(this, 9));
            pill.addView(lab, lp);
            pill.setOnClickListener(clicks[i]);
            Ui.press(pill);
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) pp.setMarginStart(Ui.dp(this, 10));
            row.addView(pill, pp);
        }
        hs.addView(row);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hp.setMargins(-Ui.dp(this, 18), 0, -Ui.dp(this, 18), 0);
        col.addView(hs, hp);

        // نقاط المؤشر كيما النسخة: ثلاث، النشطة حبة حبر ممتدة
        LinearLayout dots = new LinearLayout(this);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER);
        View[] dotViews = new View[3];
        for (int i = 0; i < dotViews.length; i++) {
            View d = new View(this);
            dotViews[i] = d;
            dots.addView(d);
        }
        Runnable paintDots = () -> {
            int max = row.getWidth() - hs.getWidth();
            float progress = max <= 0 ? 0f
                    : Math.min(1f, Math.abs(hs.getScrollX()) / (float) max);
            int active = Math.round(progress * (dotViews.length - 1));
            for (int i = 0; i < dotViews.length; i++) {
                boolean on = i == active;
                dotViews[i].setBackground(Ui.card(on ? Ui.INK
                        : Ui.EDGE_SOFT, 0, 999, this));
                LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                        Ui.dp(this, on ? 18 : 6), Ui.dp(this, 6));
                if (i > 0) dp.setMarginStart(Ui.dp(this, 6));
                dotViews[i].setLayoutParams(dp);
            }
        };
        hs.setOnScrollChangeListener((v, x, y, ox, oy) -> paintDots.run());
        hs.post(paintDots);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        dp.topMargin = Ui.dp(this, 8);
        col.addView(dots, dp);
    }

    /** بطاقة قيم منتقاة بعناوين عربية، الفارغ والمكرر يسقط. */
    private void kvCard(LinearLayout col, String[][] pairs) {
        LinearLayout list = whiteCard();
        java.util.Set<String> seen = new java.util.HashSet<>();
        int shown = 0;
        for (String[] pair : pairs) {
            String val = cleanVal(pair[1]);
            if (val.isEmpty() || !seen.add(pair[0] + "=" + val)) continue;
            if (shown > 0) divider(list);
            addRow(list, -1, pair[0], val, "", true);
            shown++;
        }
        if (shown == 0) addRow(list, -1, "لا معطيات", "", "", true);
        col.addView(list);
    }


    /** صورة الطالب أو حرف اسمه في دائرة. */
    private FrameLayout avatar(int sizePx) {
        FrameLayout box = new FrameLayout(this);
        box.setBackground(Ui.card(Ui.BEIGE, 0, 999, this));
        box.setClipToOutline(true);
        Bitmap bmp = Photo.cached(this);
        if (bmp != null) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageAlpha(255);
            iv.setImageBitmap(bmp);
            box.addView(iv, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        } else {
            String first = Identity.firstNameAr(this);
            TextView t = Ui.text(this, first.isEmpty() ? "ط" : first.substring(0, 1),
                    20, Ui.black(this), Ui.INK);
            t.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT);
            tp.gravity = Gravity.CENTER;
            box.addView(t, tp);
        }
        box.setLayoutParams(new LinearLayout.LayoutParams(sizePx, sizePx));
        return box;
    }

    private int notifCount() {
        // الشارة لغير المقروء وغير المحذوف برك، كيما الرسمي
        JSONArray rows = Campus.pmsRows(this, "get_all_notifications");
        java.util.Set<String> read = notifLocalSet("read_notifs_");
        java.util.Set<String> deleted = notifLocalSet("deleted_notifs_");
        int n = 0;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject o = rows.optJSONObject(i);
            if (o != null && !deleted.contains(notifId(o)) && !notifRead(o, read)) n++;
        }
        return n + Notify.serverUnseen(this)
                + notifLocalSet("portal_unread_").size();
    }

    /** إشعارات المسؤول من الخادم: الجديد إشعار محلي وشارة عند الجلب. */
    private void fetchServerNotifications() {
        Stats.fetchNotifications(this, (r, err) -> {
            if (err == null && r != null) {
                Notify.scanServer(this, r.optJSONArray("notifications"));
                if (backStack.isEmpty() && current == 0) select(0);
            }
        });
    }

    /** معدل آخر كشف نقاط منشور، فارغ إن لا كشف. */
    private String moyenneSummary() {
        JSONArray bilans = Grades.bilans(this);
        for (int i = bilans.length() - 1; i >= 0; i--) {
            JSONObject b = bilans.optJSONObject(i);
            if (b == null) continue;
            String m = Store.num(b, "moyenne");
            if (!m.isEmpty()) return m;
        }
        return "";
    }

    /** أقرب امتحان قادم من رزنامة الامتحانات، null إن لا شيء. */
    private JSONObject nextExam() {
        JSONArray rows = Services.rows(this, "examplan");
        String today = Meals.datePlus(0);
        JSONObject best = null;
        String bestDate = "";
        for (int i = 0; i < rows.length(); i++) {
            JSONObject o = rows.optJSONObject(i);
            if (o == null) continue;
            String d = cleanVal(Store.pick(o, "dateExamen", "date"));
            if (d.length() < 10 || d.compareTo(today) < 0) continue;
            if (best == null || d.compareTo(bestDate) < 0) { best = o; bestDate = d; }
        }
        return best;
    }

    /** حجوزات اليوم وغدًا مرتبة. */
    private List<JSONObject> upcomingMeals() {
        List<JSONObject> out = new java.util.ArrayList<>();
        JSONArray res = Meals.reservations(this);
        String today = Meals.datePlus(0), tomorrow = Meals.datePlus(1);
        for (int i = 0; i < res.length(); i++) {
            JSONObject o = res.optJSONObject(i);
            if (o == null) continue;
            String d = o.optString("date_reserve");
            if (d.startsWith(today) || d.startsWith(tomorrow)) out.add(o);
        }
        out.sort((a, b) -> a.optString("date_reserve")
                .compareTo(b.optString("date_reserve")));
        return out;
    }

    // ================= الرئيسية: لغة وجبات الجامعة حرفيا (Ext.addHome) =================

    /** أيقونة حبر سمك 1.9 بلا بلاطة بيج (طلب محمد 2026-12-27). */
    private FrameLayout monoTile(int iconKind, int sizeDp, int radiusDp,
                                 int iconDp, int tint) {
        FrameLayout tile = new FrameLayout(this);
        Icons ic = new Icons(this, iconKind, tint, 1.9f);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(
                Ui.dp(this, iconDp), Ui.dp(this, iconDp), Gravity.CENTER);
        tile.addView(ic, ip);
        tile.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(this, sizeDp), Ui.dp(this, sizeDp)));
        return tile;
    }

    /** شارة حالة كيما Ext.stateChip/monoDoneChip: انتهى = بيج هادئة، غيرها أبيض بحد. */
    private TextView stateChipHome(String label, boolean done) {
        TextView t = Ui.text(this, label, done ? 13f : 14f, Ui.bold(this),
                done ? Ui.MUTED : Ui.INK);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        t.setMinWidth(Ui.dp(this, done ? 64 : 72));
        t.setBackground(Ui.card(done ? Ui.BEIGE : Ui.CARD,
                done ? Ui.EDGE_SOFT : Ui.BORDER, 999, this));
        t.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this, done ? 36 : 44)));
        return t;
    }

    /** صف قائمة كيما صفوف حجوزات اليوم في الوجبات: بلاطة 40، عنوان 15.5، سطر 12.5 يلف، شارة حالة. */
    private LinearLayout homeRow(LinearLayout list, int iconKind, String title,
                                 String sub, String chipLabel, boolean chipDone,
                                 boolean faded, boolean last) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        row.addView(monoTile(iconKind, 40, 14, 20, faded ? Ui.MUTED : Ui.INK));
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView tv = Ui.text(this, title, 15.5f, Ui.bold(this),
                faded ? Ui.FAINT : Ui.INK);
        tx.addView(tv);
        if (sub != null && !sub.isEmpty()) {
            TextView sv = Ui.text(this, sub, 12.5f, Ui.med(this), Ui.FAINT);
            sv.setMaxLines(Integer.MAX_VALUE);
            tx.addView(sv);
        }
        LinearLayout.LayoutParams txp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        txp.setMarginStart(Ui.dp(this, 11));
        txp.setMarginEnd(Ui.dp(this, 8));
        row.addView(tx, txp);
        if (chipLabel != null && !chipLabel.isEmpty())
            row.addView(stateChipHome(chipLabel, chipDone));
        list.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        if (!last) divider(list);
        return row;
    }

    /** عنوان قسم كيما «حجوزات اليوم» في الوجبات: أيقونة 22 + عنوان 19. */
    private void sectionIcon(LinearLayout col, int iconKind, String title, String side) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        Icons ic = new Icons(this, iconKind, Ui.INK, 1.9f);
        row.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));
        TextView tv = Ui.text(this, title, 19, Ui.black(this), Ui.INK);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMarginStart(Ui.dp(this, 9));
        row.addView(tv, tp);
        if (side != null && !side.isEmpty())
            row.addView(Ui.text(this, side, 12, Ui.bold(this), Ui.MUTED));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = Ui.dp(this, 16);
        sp.bottomMargin = Ui.dp(this, 8);
        col.addView(row, sp);
    }

    /** البطاقة السوداء الكبيرة كيما hero الوجبات: تدرج، شارة شفافة بأيقونة،
     *  عنوان ضخم 29، سطر وقت بأيقونة ساعة، فاصل، زر أبيض وسطي. */
    private FrameLayout heroCard(int kickerIcon, String kicker, String big,
                                 String meta, String ctaLabel,
                                 View.OnClickListener ctaClick, int ghostIcon) {
        FrameLayout hero = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable hbg =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                        new int[]{0xFF2B2A29, 0xFF171615, 0xFF0B0B0A});
        hbg.setCornerRadius(Ui.dp(this, 24));
        hero.setBackground(hbg);
        hero.setElevation(Ui.dp(this, 10));
        hero.setClipToOutline(true);
        // ظل أيقونة كبير يسار البطاقة، كيما ظل القبة في الوجبات
        Icons ghost = new Icons(this, ghostIcon, Color.argb(46, 255, 255, 255), 1.2f);
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(
                Ui.dp(this, 132), Ui.dp(this, 132),
                Gravity.TOP | Gravity.LEFT);
        gp.topMargin = Ui.dp(this, 18);
        gp.leftMargin = -Ui.dp(this, 14);
        hero.addView(ghost, gp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 20), Ui.dp(this, 17), Ui.dp(this, 20), Ui.dp(this, 15));

        LinearLayout kick = new LinearLayout(this);
        kick.setOrientation(LinearLayout.HORIZONTAL);
        kick.setGravity(Gravity.CENTER_VERTICAL);
        kick.setPadding(Ui.dp(this, 12), Ui.dp(this, 5), Ui.dp(this, 12), Ui.dp(this, 5));
        android.graphics.drawable.GradientDrawable kbg =
                new android.graphics.drawable.GradientDrawable();
        kbg.setCornerRadius(Ui.dp(this, 99));
        kbg.setColor(0x1AFFFFFF);
        kbg.setStroke(Math.max(1, Ui.dp(this, 1)), 0x47FFFFFF);
        kick.setBackground(kbg);
        Icons kic = new Icons(this, kickerIcon, 0xFFEDEBE7, 1.9f);
        kick.addView(kic, new LinearLayout.LayoutParams(Ui.dp(this, 14), Ui.dp(this, 14)));
        TextView kt = Ui.text(this, kicker, 12.5f, Ui.bold(this), 0xFFEDEBE7);
        LinearLayout.LayoutParams ktp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        ktp.setMarginStart(Ui.dp(this, 6));
        kick.addView(kt, ktp);
        LinearLayout.LayoutParams kickP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        kickP.gravity = Gravity.START;
        col.addView(kick, kickP);

        TextView bigTv = Ui.text(this, big, 29, Ui.black(this), Color.WHITE);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(this, 9);
        col.addView(bigTv, bp);

        if (meta != null && !meta.isEmpty()) {
            LinearLayout metaRow = new LinearLayout(this);
            metaRow.setOrientation(LinearLayout.HORIZONTAL);
            metaRow.setGravity(Gravity.CENTER_VERTICAL);
            Icons mic = new Icons(this, Icons.CLOCK, 0xFFD8D4CB, 1.9f);
            metaRow.addView(mic, new LinearLayout.LayoutParams(
                    Ui.dp(this, 16), Ui.dp(this, 16)));
            TextView mt = Ui.text(this, meta, 13, Ui.med(this), 0xFFD8D4CB);
            LinearLayout.LayoutParams mtp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            mtp.setMarginStart(Ui.dp(this, 6));
            metaRow.addView(mt, mtp);
            LinearLayout.LayoutParams mrp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            mrp.topMargin = Ui.dp(this, 5);
            col.addView(metaRow, mrp);
        }

        View div = new View(this);
        div.setBackgroundColor(0x29FFFFFF);
        LinearLayout.LayoutParams dvp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(this, 1)));
        dvp.topMargin = Ui.dp(this, 13);
        col.addView(div, dvp);

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER);
        TextView cta = Ui.text(this, ctaLabel, 14.5f, Ui.bold(this), Color.rgb(20, 19, 17));
        cta.setGravity(Gravity.CENTER);
        cta.setMinWidth(Ui.dp(this, 150));
        cta.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 18), 0);
        cta.setBackground(Ui.card(Color.WHITE, 0, 999, this));
        cta.setOnClickListener(ctaClick);
        Ui.press(cta);
        foot.addView(cta, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this, 44)));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        fp.topMargin = Ui.dp(this, 13);
        col.addView(foot, fp);

        hero.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hp.topMargin = Ui.dp(this, 12);
        hero.setLayoutParams(hp);
        return hero;
    }

    private static int minutesOf(String hhmm) {
        if (hhmm == null) return -1;
        String[] p = hhmm.trim().split(":");
        if (p.length < 2) return -1;
        try {
            return Integer.parseInt(p[0].trim()) * 60
                    + Integer.parseInt(p[1].trim().substring(0,
                            Math.min(2, p[1].trim().length())));
        } catch (Exception e) { return -1; }
    }

    private ScrollView home() {
        LinearLayout[] h = new LinearLayout[1];
        ScrollView scroll = scrollCol(h);
        LinearLayout col = h[0];

        // ---- بطاقة التحية كيما الوجبات: تاريخ بأيقونة تقويم، أهلاً + الاسم الكامل، جرس 48
        LinearLayout welcome = new LinearLayout(this);
        welcome.setOrientation(LinearLayout.HORIZONTAL);
        welcome.setGravity(Gravity.CENTER_VERTICAL);
        welcome.setBackground(Ui.card(Ui.CARD, Ui.LINE, 24, this));
        welcome.setElevation(Ui.dp(this, 1.5f));
        welcome.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 16));
        LinearLayout greetCol = new LinearLayout(this);
        greetCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout eyebrow = new LinearLayout(this);
        eyebrow.setOrientation(LinearLayout.HORIZONTAL);
        eyebrow.setGravity(Gravity.CENTER_VERTICAL);
        Icons calIc = new Icons(this, Icons.CALENDAR, Ui.MUTED, 1.9f);
        eyebrow.addView(calIc, new LinearLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16)));
        String date = new SimpleDateFormat("EEEE d MMMM", new Locale("ar"))
                .format(Calendar.getInstance().getTime());
        TextView dateTv = Ui.text(this, date, 13, Ui.bold(this), Ui.MUTED);
        LinearLayout.LayoutParams dtp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        dtp.setMarginStart(Ui.dp(this, 7));
        eyebrow.addView(dateTv, dtp);
        greetCol.addView(eyebrow);
        String full = Identity.fullNameAr(this);
        TextView greet = Ui.text(this, full.isEmpty() ? "أهلاً" : "أهلاً " + full,
                29, Ui.black(this), Ui.INK);
        greet.setSingleLine(true);
        greet.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        gp.topMargin = Ui.dp(this, 3);
        greetCol.addView(greet, gp);
        welcome.addView(greetCol, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        FrameLayout bell = new FrameLayout(this);
        Icons bellIc = new Icons(this, Icons.BELL, Ui.INK, 1.9f);
        bell.addView(bellIc, new FrameLayout.LayoutParams(
                Ui.dp(this, 22), Ui.dp(this, 22), Gravity.CENTER));
        if (notifCount() > 0) {
            View dot = new View(this);
            android.graphics.drawable.GradientDrawable dotBg =
                    new android.graphics.drawable.GradientDrawable();
            dotBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            dotBg.setColor(Ui.RED);
            dotBg.setStroke(Ui.dp(this, 2), Ui.CARD);
            dot.setBackground(dotBg);
            FrameLayout.LayoutParams dp2 = new FrameLayout.LayoutParams(
                    Ui.dp(this, 12), Ui.dp(this, 12), Gravity.TOP | Gravity.END);
            dp2.topMargin = Ui.dp(this, 7);
            dp2.setMarginEnd(Ui.dp(this, 8));
            bell.addView(dot, dp2);
        }
        LinearLayout.LayoutParams bellP = new LinearLayout.LayoutParams(
                Ui.dp(this, 48), Ui.dp(this, 48));
        bellP.setMarginStart(Ui.dp(this, 14));
        bell.setLayoutParams(bellP);
        bell.setOnClickListener(v -> subScreen("الإشعارات", notificationsBody()));
        Ui.press(bell);
        welcome.addView(bell);
        col.addView(welcome);
        View annStrip = announcementStrip();
        if (annStrip != null) col.addView(annStrip);

        List<Schedule.Seance> today = Schedule.effectiveToday(this);
        boolean hasSchedule = !Schedule.effective(this).isEmpty();
        boolean schedPms = Schedule.fromPms(this);

        // ---- الشريط الأسود كيما Ext.stateStrip تحت بطاقة التحية مباشرة
        TextView strip = Ui.text(this,
                !hasSchedule ? (schedPms && refreshing ? "جاري جلب الرزنامة"
                        : schedPms ? "لا توجد رزنامة منشورة" : "رزنامتك فارغة")
                        : today.isEmpty() ? "لا حصص اليوم"
                        : today.size() == 1 ? "حصة واحدة اليوم" : today.size() + " حصص اليوم",
                13.5f, Ui.bold(this), Ui.ON_INK);
        strip.setPadding(Ui.dp(this, 17), Ui.dp(this, 13), Ui.dp(this, 17), Ui.dp(this, 13));
        strip.setBackground(Ui.card(Ui.INK, 0, 24, this));
        strip.setElevation(Ui.dp(this, 3));
        LinearLayout.LayoutParams stripP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        stripP.topMargin = Ui.dp(this, 12);
        col.addView(strip, stripP);

        // ---- البطاقة السوداء: الحصة القادمة، وإلا الامتحان القادم، وإلا يومك الجامعي
        Schedule.Seance next = Schedule.effectiveNext(this);
        JSONObject exam = nextExam();
        boolean examInHero = false;
        if (next != null) {
            int todayIdx = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1;
            String kicker = next.dayIdx == todayIdx ? "الحصة القادمة"
                    : "الحصة القادمة · " + Schedule.dayName(next.dayIdx);
            StringBuilder meta = new StringBuilder();
            if (!next.time.isEmpty()) meta.append("الساعة ").append(next.time);
            if (!next.salle.isEmpty()) {
                if (meta.length() > 0) meta.append(" في القاعة ");
                else meta.append("القاعة ");
                meta.append(next.salle);
            }
            if (!next.type.isEmpty()) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(next.type);
            }
            if (!next.prof.isEmpty()) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(next.prof);
            }
            col.addView(heroCard(Icons.CLOCK, kicker,
                    next.module.isEmpty() ? "حصة" : next.module,
                    meta.toString(), "عرض الرزنامة",
                    v -> subScreen("الرزنامة", scheduleBody()), Icons.BOOK));
        } else if (exam != null) {
            examInHero = true;
            String mod = Store.pick(exam, "mcLibelleAr", "matiere", "module",
                    "mcLibelleFr", "libelle");
            StringBuilder meta = new StringBuilder();
            String d = cleanVal(Store.pick(exam, "dateExamen", "date"));
            if (!d.isEmpty()) meta.append(d);
            String heure = Store.pick(exam, "heure", "heureDebut");
            if (!heure.isEmpty()) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append("الساعة ").append(heure);
            }
            String salle = Store.pick(exam, "salleExamen", "salle");
            if (!salle.isEmpty()) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(salle);
            }
            col.addView(heroCard(Icons.CALENDAR, "الامتحان القادم",
                    mod.isEmpty() ? "امتحان" : mod, meta.toString(), "الامتحانات",
                    v -> subScreen("الامتحانات",
                            genericBody("examplan", "لا رزنامة امتحانات منشورة")),
                    Icons.CALENDAR));
        } else {
            String group = Subjects.groupLine(this);
            String resName = Services.residenceName(Services.residence(this));
            col.addView(heroCard(Icons.BUILDING,
                    hasSchedule ? "لا حصص قادمة" : "يومك الجامعي",
                    group.isEmpty() ? "بوابة الطالب" : group, resName, "الخدمات",
                    v -> subScreen("الخدمات", servicesBody()), Icons.BUILDING));
        }

        sectionIcon(col, Icons.GRID, "وصول سريع", "");
        quickStrip(col,
                new int[]{Icons.GRID, Icons.CALENDAR, Icons.LAYERS, Icons.CALC,
                        Icons.BOOK, Icons.FOOD, Icons.BUS, Icons.FILE, Icons.BUILDING},
                new String[]{"الخدمات", "الرزنامة", "المواد", "الحاسبة", "المكتبة",
                        "الوجبات", "النقل", "الامتحانات", "PMS"},
                new View.OnClickListener[]{
                        v -> subScreen("الخدمات", servicesBody()),
                        v -> subScreen("الرزنامة", scheduleBody()),
                        v -> subScreen("المواد والمعاملات", subjectsBody()),
                        v -> subScreen("حاسبة المعدل", calculatorBody()),
                        v -> select(3),
                        v -> subScreen("الوجبات", mealsBody()),
                        v -> subScreen("النقل الحي", transportBody()),
                        v -> subScreen("الامتحانات",
                                genericBody("examplan", "لا رزنامة امتحانات منشورة")),
                        v -> subScreen("PMS", campusBody())});

        if (exam != null && !examInHero) {
            sectionIcon(col, Icons.CALENDAR, "الامتحان القادم", "");
            LinearLayout list = whiteCard();
            list.setPadding(Ui.dp(this, 18), Ui.dp(this, 5), Ui.dp(this, 18), Ui.dp(this, 5));
            String mod = Store.pick(exam, "mcLibelleAr", "matiere", "module",
                    "mcLibelleFr", "libelle");
            String meta = cleanVal(Store.pick(exam, "dateExamen", "date"));
            String heure = Store.pick(exam, "heure", "heureDebut");
            if (!heure.isEmpty()) meta = meta.isEmpty() ? heure : meta + " · " + heure;
            String salle = Store.pick(exam, "salleExamen", "salle");
            if (!salle.isEmpty()) meta = meta.isEmpty() ? salle : meta + " · " + salle;
            homeRow(list, Icons.CALENDAR, mod.isEmpty() ? "امتحان" : mod, meta,
                    cleanVal(Store.pick(exam, "typeSessionAr", "type")), false, false, true)
                    .setOnClickListener(v -> subScreen("الامتحانات",
                            genericBody("examplan", "لا رزنامة امتحانات منشورة")));
            col.addView(list);
        }

        // ---- حصص اليوم بصفوف الوجبات وشارات حالتها
        sectionIcon(col, Icons.CALENDAR, "حصص اليوم",
                hasSchedule && !today.isEmpty() ? today.size() + " حصص" : "");
        if (!hasSchedule) {
            emptySmall(col, schedPms
                    ? (refreshing ? "جاري الجلب" : "لا توجد رزنامة منشورة")
                    : "أضف حصصك من الرزنامة");
        } else if (today.isEmpty()) {
            emptySmall(col, "لا حصص اليوم");
        } else {
            LinearLayout list = whiteCard();
            list.setPadding(Ui.dp(this, 18), Ui.dp(this, 5), Ui.dp(this, 18), Ui.dp(this, 5));
            Calendar nowCal = Calendar.getInstance();
            int nowMins = nowCal.get(Calendar.HOUR_OF_DAY) * 60
                    + nowCal.get(Calendar.MINUTE);
            for (int i = 0; i < today.size(); i++) {
                Schedule.Seance s = today.get(i);
                StringBuilder meta = new StringBuilder(s.time);
                if (!s.end.isEmpty()) meta.append(" – ").append(s.end);
                if (!s.salle.isEmpty()) meta.append(" · ").append(s.salle);
                if (!s.prof.isEmpty()) meta.append(" · ").append(s.prof);
                if (!s.type.isEmpty()) meta.append(" · ").append(s.type);
                int start = minutesOf(s.time), end = minutesOf(s.end);
                boolean done = end >= 0 && end <= nowMins;
                boolean running = start >= 0 && start <= nowMins && !done;
                String state = done ? "انتهت" : running ? "جارية" : "قادمة";
                homeRow(list, Icons.BOOK, s.module.isEmpty() ? "حصة" : s.module,
                        meta.toString(), state, done, done, i == today.size() - 1);
            }
            col.addView(list);
        }

        return scroll;
    }

    /** لون نوع الحصة: محاضرة أسود، أعمال موجهة بني، تطبيقية أخضر. */
    private int seanceColor(String type) {
        if (type != null && type.contains("موجهة")) return Color.rgb(146, 96, 44);
        if (type != null && type.contains("تطبيقي")) return Color.rgb(46, 110, 74);
        return Ui.INK;
    }

    private TextView typeChip(String type) {
        String t = type == null || type.isEmpty() ? "محاضرة" : type;
        TextView ch = Ui.text(this, t, 11.5f, Ui.bold(this),
                seanceColor(t) == Ui.INK ? Ui.ON_INK : Color.WHITE);
        ch.setBackground(Ui.card(seanceColor(t), 0, 999, this));
        ch.setPadding(Ui.dp(this, 10), Ui.dp(this, 3), Ui.dp(this, 10), Ui.dp(this, 3));
        ch.setGravity(Gravity.CENTER);
        return ch;
    }

    /**
     * الرزنامة: مسجل PMS تتملى تلقائيا من PMS، وغيره يملاها يدويا
     * وتنحفظ في هاتفه حتى بعد تسجيل الخروج والرجوع لنفس الحساب.
     */
    private View scheduleBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        boolean pms = Schedule.fromPms(this);
        List<Schedule.Seance> all = Schedule.effective(this);
        if (!pms) {
            TextView add = Ui.text(this, "إضافة حصة", 14.5f, Ui.bold(this), Ui.ON_INK);
            add.setGravity(Gravity.CENTER);
            add.setBackground(Ui.card(Ui.INK, 0, 999, this));
            add.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
            Ui.press(add);
            add.setOnClickListener(v -> subScreen("إضافة حصة", seanceEditor(null)));
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            ap.bottomMargin = Ui.dp(this, 6);
            col.addView(add, ap);
        }
        if (all.isEmpty()) {
            emptySmall(col, pms
                    ? (refreshing ? "جاري الجلب" : "لا توجد رزنامة منشورة")
                    : "رزنامتك فارغة");
            return col;
        }
        int lastDay = -2;
        LinearLayout list = null;
        for (int i = 0; i < all.size(); i++) {
            Schedule.Seance se = all.get(i);
            if (se.dayIdx != lastDay) {
                lastDay = se.dayIdx;
                section(col, se.dayIdx >= 0 ? Schedule.dayName(se.dayIdx) : "أيام", "");
                list = whiteCard();
                col.addView(list);
            }
            boolean last = i == all.size() - 1 || all.get(i + 1).dayIdx != se.dayIdx;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            View bar = new View(this);
            bar.setBackground(Ui.card(seanceColor(se.type), 0, 999, this));
            LinearLayout.LayoutParams barP = new LinearLayout.LayoutParams(
                    Ui.dp(this, 5), Ui.dp(this, 38));
            barP.setMarginEnd(Ui.dp(this, 12));
            row.addView(bar, barP);
            LinearLayout tx = new LinearLayout(this);
            tx.setOrientation(LinearLayout.VERTICAL);
            tx.addView(Ui.text(this, se.module.isEmpty() ? "حصة" : se.module,
                    14.5f, Ui.bold(this), Ui.INK));
            StringBuilder meta = new StringBuilder(se.time);
            if (!se.end.isEmpty()) meta.append(" – ").append(se.end);
            if (!se.salle.isEmpty()) meta.append(" · ").append(se.salle);
            if (!se.prof.isEmpty()) meta.append(" · ").append(se.prof);
            TextView mv = Ui.text(this, meta.toString(), 12, Ui.med(this), Ui.MUTED);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            mp.topMargin = Ui.dp(this, 2);
            tx.addView(mv, mp);
            row.addView(tx, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(typeChip(se.type));
            if (!pms) {
                TextView edit = Ui.text(this, "تعديل", 12.5f, Ui.bold(this), Ui.INK);
                edit.setPadding(Ui.dp(this, 10), Ui.dp(this, 6),
                        Ui.dp(this, 4), Ui.dp(this, 6));
                Ui.press(edit);
                final Schedule.Seance target = se;
                edit.setOnClickListener(v ->
                        subScreen("تعديل الحصة", seanceEditor(target)));
                row.addView(edit);
            }
            list.addView(row);
            if (!last) divider(list);
        }
        return col;
    }

    /** إضافة/تعديل حصة يدوية: مادة، يوم، توقيت، نوع بلونه، قاعة اختيارية. */
    private View seanceEditor(Schedule.Seance existing) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        final int[] day = {existing != null && existing.dayIdx >= 0
                ? existing.dayIdx : 0};
        final String[] type = {existing != null && !existing.type.isEmpty()
                ? existing.type : "محاضرة"};
        final String[] start = {existing != null && !existing.time.isEmpty()
                ? existing.time : "08:00"};
        final String[] end = {existing != null && !existing.end.isEmpty()
                ? existing.end : "09:30"};

        section(col, "اسم المادة", "");
        LinearLayout nameCard = whiteCard();
        EditText name = new EditText(this);
        name.setHint("اسم المادة");
        name.setTextColor(Ui.INK);
        name.setHintTextColor(Ui.MUTED);
        name.setTypeface(Ui.med(this));
        name.setTextSize(15);
        name.setBackground(null);
        name.setSingleLine(true);
        if (existing != null) name.setText(existing.module);
        nameCard.addView(name, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 52)));
        col.addView(nameCard);

        section(col, "اليوم", "");
        LinearLayout daysRow = new LinearLayout(this);
        daysRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView[] dayBtns = new TextView[7];
        Runnable paintDays = () -> {
            for (int i = 0; i < 7; i++) {
                boolean on = i == day[0];
                dayBtns[i].setBackground(Ui.card(on ? Ui.INK : Ui.CARD,
                        on ? 0 : Ui.LINE, 14, this));
                dayBtns[i].setTextColor(on ? Ui.ON_INK : Ui.INK);
            }
        };
        String[] shortDays = {"الأحد", "الاثنين", "الثلاثاء", "الأربعاء",
                "الخميس", "الجمعة", "السبت"};
        for (int i = 0; i < 7; i++) {
            final int idx = i;
            TextView b = Ui.text(this, shortDays[i], 11, Ui.bold(this), Ui.INK);
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            Ui.press(b);
            b.setOnClickListener(v -> { day[0] = idx; paintDays.run(); });
            dayBtns[i] = b;
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) bp.setMarginStart(Ui.dp(this, 5));
            daysRow.addView(b, bp);
        }
        paintDays.run();
        col.addView(daysRow);

        section(col, "التوقيت", "");
        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        TextView startBtn = Ui.text(this, "البداية " + start[0], 14,
                Ui.bold(this), Ui.INK);
        TextView endBtn = Ui.text(this, "النهاية " + end[0], 14,
                Ui.bold(this), Ui.INK);
        for (TextView b : new TextView[]{startBtn, endBtn}) {
            b.setGravity(Gravity.CENTER);
            b.setBackground(Ui.card(Ui.CARD, Ui.LINE, 16, this));
            b.setPadding(0, Ui.dp(this, 13), 0, Ui.dp(this, 13));
            Ui.press(b);
        }
        startBtn.setOnClickListener(v -> pickTime(start, startBtn, "البداية "));
        endBtn.setOnClickListener(v -> pickTime(end, endBtn, "النهاية "));
        times.addView(startBtn, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        ep.setMarginStart(Ui.dp(this, 10));
        times.addView(endBtn, ep);
        col.addView(times);

        section(col, "النوع", "");
        LinearLayout types = new LinearLayout(this);
        types.setOrientation(LinearLayout.HORIZONTAL);
        String[] typeNames = {"محاضرة", "أعمال موجهة"};
        TextView[] typeBtns = new TextView[2];
        Runnable paintTypes = () -> {
            for (int i = 0; i < 2; i++) {
                boolean on = typeNames[i].equals(type[0]);
                typeBtns[i].setBackground(Ui.card(
                        on ? seanceColor(typeNames[i]) : Ui.CARD,
                        on ? 0 : Ui.LINE, 16, this));
                typeBtns[i].setTextColor(on ? Ui.ON_INK : Ui.INK);
            }
        };
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            TextView b = Ui.text(this, typeNames[i], 14, Ui.bold(this), Ui.INK);
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, Ui.dp(this, 13), 0, Ui.dp(this, 13));
            Ui.press(b);
            b.setOnClickListener(v -> { type[0] = typeNames[idx]; paintTypes.run(); });
            typeBtns[i] = b;
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) bp.setMarginStart(Ui.dp(this, 10));
            types.addView(b, bp);
        }
        paintTypes.run();
        col.addView(types);

        section(col, "القاعة", "اختياري");
        LinearLayout salleCard = whiteCard();
        EditText salle = new EditText(this);
        salle.setHint("القاعة");
        salle.setTextColor(Ui.INK);
        salle.setHintTextColor(Ui.MUTED);
        salle.setTypeface(Ui.med(this));
        salle.setTextSize(15);
        salle.setBackground(null);
        salle.setSingleLine(true);
        if (existing != null) salle.setText(existing.salle);
        salleCard.addView(salle, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 52)));
        col.addView(salleCard);

        TextView save = Ui.text(this, "حفظ", 15, Ui.bold(this), Ui.ON_INK);
        save.setGravity(Gravity.CENTER);
        save.setBackground(Ui.card(Ui.INK, 0, 999, this));
        save.setPadding(0, Ui.dp(this, 13), 0, Ui.dp(this, 13));
        Ui.press(save);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = Ui.dp(this, 22);
        col.addView(save, sp);
        save.setOnClickListener(v -> {
            String module = name.getText().toString().trim();
            if (module.isEmpty()) {
                Toast.makeText(this, "أدخل اسم المادة", Toast.LENGTH_SHORT).show();
                return;
            }
            if (end[0].compareTo(start[0]) <= 0) {
                Toast.makeText(this, "وقت النهاية بعد وقت البداية",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            List<Schedule.Seance> list = Schedule.manualAll(this);
            Schedule.Seance se = null;
            if (existing != null)
                for (Schedule.Seance x : list)
                    if (x.id.equals(existing.id)) se = x;
            if (se == null) { se = new Schedule.Seance(); list.add(se); }
            se.dayIdx = day[0];
            se.day = Schedule.dayName(day[0]);
            se.time = start[0];
            se.end = end[0];
            se.module = module;
            se.salle = salle.getText().toString().trim();
            se.type = type[0];
            if (Schedule.manualSave(this, list)) {
                ClassReminder.scheduleAll(this);
                Toast.makeText(this, "حفظت الحصة", Toast.LENGTH_SHORT).show();
                replaceTop("الرزنامة", scheduleBody());
            } else {
                Toast.makeText(this, "تعذر الحفظ", Toast.LENGTH_SHORT).show();
            }
        });

        if (existing != null) {
            TextView del = Ui.text(this, "حذف الحصة", 14, Ui.bold(this), Ui.RED);
            del.setGravity(Gravity.CENTER);
            del.setPadding(0, Ui.dp(this, 13), 0, Ui.dp(this, 13));
            Ui.press(del);
            LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            dp.topMargin = Ui.dp(this, 10);
            col.addView(del, dp);
            del.setOnClickListener(v -> {
                List<Schedule.Seance> list = Schedule.manualAll(this);
                list.removeIf(x -> x.id.equals(existing.id));
                if (Schedule.manualSave(this, list)) {
                ClassReminder.scheduleAll(this);
                    Toast.makeText(this, "حذفت الحصة", Toast.LENGTH_SHORT).show();
                    replaceTop("الرزنامة", scheduleBody());
                }
            });
        }
        return col;
    }

    private void pickTime(String[] slot, TextView btn, String prefix) {
        String[] p = slot[0].split(":");
        int h = 8, m = 0;
        try { h = Integer.parseInt(p[0]); m = Integer.parseInt(p[1]); }
        catch (Exception ignored) { }
        new android.app.TimePickerDialog(this, (view, hour, minute) -> {
            slot[0] = String.format(Locale.ROOT, "%02d:%02d", hour, minute);
            btn.setText(prefix + slot[0]);
        }, h, m, true).show();
    }

    /** من المحرر لرزنامة محدثة: الشاشة السابقة القديمة تخرج من المكدس. */
    private void replaceTop(String title, View body) {
        if (!backStack.isEmpty()) backStack.pop();
        showSub(title, body, false);
    }

    private View servicesBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        section(col, "النتائج الدراسية", "");
        LinearLayout a = whiteCard();
        addRow(a, Icons.FILE, "كشف النقاط", "", "", false)
                .setOnClickListener(v -> { gradesTab = 0; select(1); });
        addRow(a, Icons.PEN, "التقويم", "", "", false)
                .setOnClickListener(v -> { gradesTab = 1; select(1); });
        addRow(a, Icons.CALC, "حاسبة المعدل", "", "", false)
                .setOnClickListener(v -> subScreen("حاسبة المعدل", calculatorBody()));
        addRow(a, Icons.WALLET, "الديون", "", "", true)
                .setOnClickListener(v -> subScreen("الديون", genericBody("dettes", "لا ديون مسجلة")));
        col.addView(a);
        section(col, "الحياة الجامعية", "");
        LinearLayout b = whiteCard();
        addRow(b, Icons.FOOD, "الوجبات", "", "", false)
                .setOnClickListener(v -> subScreen("الوجبات", mealsBody()));
        addRow(b, Icons.BUS, "النقل الحي", "", "", false)
                .setOnClickListener(v -> subScreen("النقل الحي", transportBody()));
        addRow(b, Icons.CALENDAR, "الامتحانات", "", "", false)
                .setOnClickListener(v -> subScreen("الامتحانات", genericBody("examplan", "لا رزنامة امتحانات منشورة")));
        addRow(b, Icons.PERCENT, "النسب المئوية للمقاييس", "", "", false)
                .setOnClickListener(v -> subScreen("النسب المئوية", percentBody()));
        addRow(b, Icons.BUILDING, "PMS", "", "", true)
                .setOnClickListener(v -> subScreen("PMS", campusBody()));
        col.addView(b);
        section(col, "الملف الجامعي", "");
        LinearLayout c = whiteCard();
        addRow(c, Icons.USER, "ملفي الشامل", "", "", false)
                .setOnClickListener(v -> subScreen("ملفي الشامل", profileBody()));
        addRow(c, Icons.FILE, "تسجيلاتي", "", "", false)
                .setOnClickListener(v -> subScreen("تسجيلاتي", registrationsBody()));
        addRow(c, Icons.GRID, "المجموعة والفوج", Subjects.groupLine(this), "", false);
        addRow(c, Icons.BUILDING, "بطاقة الإقامة", Services.residenceName(Services.residence(this)), "", false)
                .setOnClickListener(v -> select(2));
        if (Admin.isAdmin(this))
            addRow(c, Icons.FILE, "قسم المسؤول", "", "", false)
                    .setOnClickListener(v -> subScreen("قسم المسؤول", dashboardBody()));
        addRow(c, Icons.CALENDAR, "العطلة الأكاديمية", "", "", false)
                .setOnClickListener(v -> subScreen("العطلة الأكاديمية", genericBody("conges", "لا عطلة أكاديمية مسجلة")));
        addRow(c, Icons.PEN, "طلب اعتراض", "", "", false)
                .setOnClickListener(v -> subScreen("طلب اعتراض", recoursBody()));
        addRow(c, Icons.BUILDING, "تجديد الإقامة", Services.residenceName(Services.residence(this)), "", false)
                .setOnClickListener(v -> subScreen("تجديد الإقامة", renewBody()));
        addRow(c, Icons.FILE, "وصل التسجيل", "", "", true)
                .setOnClickListener(v -> openUrl(Services.quittanceUrl(this)));
        col.addView(c);
        return col;
    }

    // ===== المواد والمعاملات والنسب =====
    /** تطبيع اسم مقياس للمطابقة بين المعاملات وكشف النقاط. */
    private static String normName(String s) {
        if (s == null) return "";
        String t = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        return t.replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
                .replace('ة', 'ه').replaceAll("\\s+", " ").trim()
                .toLowerCase(Locale.ROOT);
    }

    /** نسبة مئوية من حقل حقيقي كما هو: 60 تبقى 60% و0.6 تصبح 60%. */
    private static String pct(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        try {
            double v = Double.parseDouble(raw);
            if (v > 0 && v <= 1) v *= 100;
            return (v == Math.floor(v) ? String.valueOf((long) v)
                    : String.format(Locale.US, "%.1f", v)) + "%";
        } catch (Exception e) {
            return raw + "%";
        }
    }

    private static double numVal(String raw) {
        try { return Double.parseDouble(raw); } catch (Exception e) { return 0; }
    }

    /** وزن الشريط البصري من قيمة النسبة الحقيقية، بلا أي حساب مخترع. */
    private static float pctWeight(String raw) {
        double v = numVal(raw);
        if (v > 0 && v <= 1) v *= 100;
        return (float) Math.max(0, v);
    }

    /** سطر نسب مقياس: امتحان X% · مستمر Y% · وسطية Z% — الغائب لا يظهر. */
    private static String pctLine(String[] r) {
        StringBuilder sb = new StringBuilder();
        if (!r[1].isEmpty()) sb.append("امتحان ").append(pct(r[1]));
        if (!r[2].isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("مستمر ").append(pct(r[2]));
        }
        if (!r[4].isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("وسطية ").append(pct(r[4]));
        }
        return sb.toString();
    }

    /**
     * صفوف المواد: [الاسم، امتحان، مستمر، معامل المقياس، وسطية].
     * معامل المقياس من coefficient/coef/coefficientMc فقط — لا جمع
     * امتحان+مستمر أبدا؛ إن غاب يؤخذ من كشف النقاط mc.coefficient
     * بمطابقة الاسم (بهذا يكون مجموع سداسي محمد الأول 17).
     */
    /** هل النص فيه حروف عربية فعلا؟ حقل *Ar عند الوزارة يجي أحيانا فرنسي. */
    private static boolean hasArabic(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '\u0600' && ch <= '\u06FF') return true;
        }
        return false;
    }

    /** اسم مقياس عربي من الفرنسي بمطابقة المعاملات/الكشف/الامتحانات. */
    private java.util.Map<String, String> frArMap() {
        java.util.Map<String, String> map = new java.util.HashMap<>();
        // مسح عام: أي زوج مفاتيح *Ar/*Fr بنفس البادئة في أي رد مخزن
        // (معاملات/كشف/امتحانات/تقويم/سنوي) يربط الفرنسي بالعربي —
        // بشرط قيمة *Ar عربية فعلا، وإلا الفرنسي يطغى على الترجمة
        collectFrAr(Subjects.coefficients(this), map);
        collectFrAr(Grades.bilans(this), map);
        collectFrAr(Grades.examens(this), map);
        collectFrAr(Grades.cc(this), map);
        collectFrAr(Grades.annual(this), map);
        // سنة نقاط مختارة غير الحالية: أسماؤها تترجم من ردودها هي
        if (!gradesDia.isEmpty() && !gradesDia.equals(Identity.dia(this))) {
            collectFrAr(Grades.bilans(this, gradesDia), map);
            collectFrAr(Grades.examens(this, gradesDia), map);
            collectFrAr(Grades.cc(this, gradesDia), map);
            collectFrAr(Grades.annual(this, gradesDia), map);
        }
        // ترجمة معروفة أخيرا: تربح دائما إن غاب العربي من كل الردود
        // أو جاء حقل *Ar نفسه بالفرنسي (حال التقويم notesCC)
        String[][] known = {
            {"mathematiques financieres", "رياضيات مالية"},
            {"fondamentaux du management moderne 1", "أساسيات الإدارة الحديثة 1"},
            {"fondamentaux du management moderne 2", "أساسيات الإدارة الحديثة 2"},
            {"fondamentaux du management moderne", "أساسيات الإدارة الحديثة"},
            {"statistiques 3", "إحصاء 3"},
            {"statistiques 1", "إحصاء 1"},
            {"statistiques 2", "إحصاء 2"},
            {"statistique descriptive", "إحصاء وصفي"},
            {"comptabilite de gestion", "محاسبة التسيير"},
            {"comptabilite analytique", "محاسبة تحليلية"},
            {"comptabilite generale", "محاسبة عامة"},
            {"comptabilite financiere", "محاسبة مالية"},
            {"economie monetaire", "اقتصاد نقدي"},
            {"economie d'entreprise", "اقتصاد المؤسسة"},
            {"macroeconomie 1", "اقتصاد كلي 1"},
            {"macroeconomie 2", "اقتصاد كلي 2"},
            {"macroeconomie", "اقتصاد كلي"},
            {"microeconomie 1", "اقتصاد جزئي 1"},
            {"microeconomie 2", "اقتصاد جزئي 2"},
            {"microeconomie", "اقتصاد جزئي"},
            {"finances publiques", "مالية عمومية"},
            {"finance publique", "مالية عمومية"},
            {"anglais d'economie generale", "الإنجليزية الاقتصادية العامة"},
            {"anglais d economie generale", "الإنجليزية الاقتصادية العامة"},
            {"finance d'entreprise", "مالية المؤسسة"},
            {"gestion financiere", "تسيير مالي"},
            {"analyse financiere", "تحليل مالي"},
            {"marches financiers", "أسواق مالية"},
            {"droit commercial", "قانون تجاري"},
            {"droit des affaires", "قانون الأعمال"},
            {"anglais economique general", "الإنجليزية الاقتصادية العامة"},
            {"anglais", "لغة إنجليزية"},
            {"introduction a l'intelligence artificielle", "مقدمة في الذكاء الاصطناعي"},
            {"methodologie", "منهجية"},
            {"informatique", "إعلام آلي"},
            {"marketing", "تسويق"},
            {"gestion des ressources humaines", "تسيير الموارد البشرية"},
            {"fiscalite", "جباية"},
            {"audit", "تدقيق"},
            {"controle de gestion", "مراقبة التسيير"},
            {"recherche operationnelle", "بحوث العمليات"},
            {"probabilites", "احتمالات"},
            {"algebre", "جبر"},
            {"analyse mathematique", "تحليل رياضي"},
            {"entrepreneuriat", "مقاولاتية"},
            {"commerce international", "تجارة دولية"},
            {"banque", "بنوك"},
            {"assurance", "تأمين"},
            {"communication", "اتصال"},
            {"ethique", "أخلاقيات"},
        };
        for (String[] k : known) map.put(k[0], k[1]);
        return map;
    }

    private static void collectFrAr(Object node, java.util.Map<String, String> map) {
        if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) collectFrAr(a.opt(i), map);
        } else if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            java.util.Iterator<String> keys = o.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                Object v = o.opt(k);
                if (k.endsWith("Fr") && v instanceof String) {
                    String ar = o.optString(k.substring(0, k.length() - 2) + "Ar", "");
                    String fr = normName((String) v);
                    if (!fr.isEmpty() && hasArabic(ar)) map.put(fr, ar.trim());
                }
                // matiereLibelleAr يقابل mcLibelleFr في علامات الامتحانات
                if (k.equals("mcLibelleFr") && v instanceof String) {
                    String ar = o.optString("matiereLibelleAr", "");
                    String fr = normName((String) v);
                    if (!fr.isEmpty() && hasArabic(ar)) map.put(fr, ar.trim());
                }
                collectFrAr(v, map);
            }
        }
    }

    private String arName(String ar, String fr,
                          java.util.Map<String, String> frAr) {
        // حقل *Ar عربي فعلا: هو الاسم. إن جاء فرنسيا (notesCC) يعامل
        // كمصدر فرنسي ويترجم، لا يعرض كما هو.
        if (hasArabic(ar)) return ar.trim();
        String mapped = frAr.get(normName(fr));
        if (mapped != null) return mapped;
        mapped = frAr.get(normName(ar));
        if (mapped != null) return mapped;
        if (fr != null && !fr.trim().isEmpty()) return fr.trim();
        return ar == null ? "" : ar.trim();
    }

    /** فترة بالعربي: Semestre 1 تصبح السداسي 1، والعربي يبقى. */
    private static String periodAr(String p) {
        if (p == null || p.trim().isEmpty() || hasArabic(p)) return p == null ? "" : p.trim();
        String t = p.trim()
                .replaceAll("(?i)semestre", "السداسي")
                .replaceAll("(?i)trimestre", "الثلاثي")
                .replaceAll("(?i)annee", "السنة")
                .replaceAll("(?i)session", "الدورة");
        return t;
    }

    private List<String[]> subjectRows() {
        java.util.Map<String, String> bilanCoef = new java.util.HashMap<>();
        JSONArray bilans = Grades.bilans(this);
        for (int i = 0; i < bilans.length(); i++) {
            JSONObject b = bilans.optJSONObject(i);
            if (b == null) continue;
            JSONArray ues = b.optJSONArray("bilanUes");
            if (ues == null) continue;
            for (int u = 0; u < ues.length(); u++) {
                JSONObject ue = ues.optJSONObject(u);
                if (ue == null) continue;
                JSONArray mcs = ue.optJSONArray("bilanMcs");
                if (mcs == null) continue;
                for (int m = 0; m < mcs.length(); m++) {
                    JSONObject mc = mcs.optJSONObject(m);
                    if (mc == null) continue;
                    String coef = Store.num(mc, "coefficient");
                    if (coef.isEmpty()) continue;
                    String ar = normName(Store.pick(mc, "mcLibelleAr"));
                    String fr = normName(Store.pick(mc, "mcLibelleFr"));
                    if (!ar.isEmpty() && !bilanCoef.containsKey(ar)) bilanCoef.put(ar, coef);
                    if (!fr.isEmpty() && !bilanCoef.containsKey(fr)) bilanCoef.put(fr, coef);
                }
            }
        }
        List<String[]> out = new ArrayList<>();
        java.util.Map<String, String> frAr = frArMap();
        JSONArray coefs = Subjects.coefficients(this);
        for (int i = 0; i < coefs.length(); i++) {
            JSONObject o = coefs.optJSONObject(i);
            if (o == null) continue;
            String name = arName(
                    Store.pick(o, "mcLibelleAr", "matiereLibelleAr", "libelleAr"),
                    Store.pick(o, "mcLibelleFr", "matiere", "libelle"), frAr);
            if (name.isEmpty()) continue;
            String exam = Store.num(o, "coefficientExamen", "coefExam");
            String cont = Store.num(o, "coefficientControleContinu", "coefCC");
            String inter = Store.num(o, "coefficientControleIntermediaire", "coefCI");
            String total = Store.num(o, "coefficient", "coef", "coefficientMc");
            if (total.isEmpty()) {
                String fromBilan = bilanCoef.get(normName(name));
                if (fromBilan != null) total = fromBilan;
            }
            if (total.isEmpty()) {
                // احتياط أخير: معامل المقياس من علامات الامتحانات نفسها
                JSONArray ex = Grades.examens(this);
                for (int e = 0; e < ex.length() && total.isEmpty(); e++) {
                    JSONObject g = ex.optJSONObject(e);
                    if (g == null) continue;
                    String gn = Store.pick(g, "matiereLibelleAr", "mcLibelleAr",
                            "mcLibelleFr");
                    if (normName(gn).equals(normName(name)))
                        total = Store.num(g, "rattachementMcCoefficient");
                }
            }
            out.add(new String[]{name, exam, cont, total, inter});
        }
        return out;
    }

    private View subjectsBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        List<String[]> rows = subjectRows();
        if (rows.isEmpty()) {
            emptySmall(col, refreshing ? "جاري الجلب" : "لا توجد مواد منشورة");
            return col;
        }
        // نسخة 1 «دوائر المعامل» (اختيار محمد من النسخ اللوكال):
        // بطاقة بيضاء منفصلة لكل مادة، دائرة سوداء كبيرة فيها المعامل،
        // وحبات امتحان/مستمر، وأيقونة طبقات في الطرف.
        double sum = 0;
        boolean allCoef = true;
        for (String[] r : rows) {
            if (r[3].isEmpty()) allCoef = false;
            sum += numVal(r[3]);
            col.addView(subjectCard(r));
        }
        if (allCoef && sum > 0) {
            String total = sum == Math.floor(sum) ? String.valueOf((long) sum)
                    : String.format(Locale.US, "%.2f", sum);
            col.addView(subjectCard(new String[]{"مجموع المعاملات", "", "", total, ""}));
        }
        return col;
    }

    /** بطاقة مادة «دوائر المعامل»: دائرة سوداء بالمعامل وحبات النسب. */
    private View subjectCard(String[] r) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(Ui.card(Ui.CARD, 0, 26, this));
        card.setElevation(Ui.dp(this, 1.5f));
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16));

        LinearLayout circle = new LinearLayout(this);
        circle.setOrientation(LinearLayout.VERTICAL);
        circle.setGravity(Gravity.CENTER);
        circle.setBackground(Ui.card(Ui.INK, 0, 999, this));
        String coef = r[3].isEmpty() ? "–"
                : (numVal(r[3]) == Math.floor(numVal(r[3]))
                        ? String.valueOf((long) numVal(r[3])) : r[3]);
        TextView coefNum = Ui.text(this, coef, 26, Ui.black(this), Ui.ON_INK);
        coefNum.setGravity(Gravity.CENTER);
        circle.addView(coefNum);
        TextView coefLbl = Ui.text(this, "معامل", 11, Ui.bold(this), Ui.ON_INK);
        coefLbl.setGravity(Gravity.CENTER);
        coefLbl.setAlpha(0.75f);
        circle.addView(coefLbl);
        LinearLayout.LayoutParams circleP = new LinearLayout.LayoutParams(
                Ui.dp(this, 66), Ui.dp(this, 66));
        circleP.setMarginEnd(Ui.dp(this, 14));
        card.addView(circle, circleP);

        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView name = Ui.text(this, r[0], 17, Ui.bold(this), Ui.INK);
        tx.addView(name);
        String[] labels = {"امتحان ", "مستمر ", "وسطية "};
        String[] vals = {r[1], r[2], r[4]};
        LinearLayout pills = new LinearLayout(this);
        pills.setOrientation(LinearLayout.HORIZONTAL);
        boolean anyPill = false;
        for (int s = 0; s < 3; s++) {
            if (vals[s].isEmpty() || (s == 2 && numVal(vals[s]) == 0)) continue;
            TextView pill = Ui.text(this, labels[s] + pct(vals[s]), 13,
                    Ui.bold(this), Ui.INK);
            pill.setBackground(Ui.card(Ui.BEIGE, 0, 999, this));
            pill.setPadding(Ui.dp(this, 11), Ui.dp(this, 4), Ui.dp(this, 11), Ui.dp(this, 4));
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (anyPill) pp.setMarginStart(Ui.dp(this, 7));
            pills.addView(pill, pp);
            anyPill = true;
        }
        if (anyPill) {
            LinearLayout.LayoutParams pillsP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            pillsP.topMargin = Ui.dp(this, 9);
            tx.addView(pills, pillsP);
        }
        card.addView(tx, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Icons icon = new Icons(this, Icons.LAYERS, Ui.INK, 1.8f);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                Ui.dp(this, 24), Ui.dp(this, 24));
        ip.setMarginStart(Ui.dp(this, 10));
        card.addView(icon, ip);

        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = Ui.dp(this, 11);
        card.setLayoutParams(cp);
        return card;
    }

    /**
     * النسب المئوية للمقاييس كما في الأصلي: لكل مقياس نسبة الامتحان
     * والمراقبة المستمرة والوسطية من حقولها الحقيقية، لا حصة وزن محسوبة.
     */
    private View percentBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        List<String[]> rows = new ArrayList<>();
        for (String[] r : subjectRows())
            if (!r[1].isEmpty() || !r[2].isEmpty() || !r[4].isEmpty()) rows.add(r);
        if (rows.isEmpty()) {
            emptySmall(col, refreshing ? "جاري الجلب" : "لا توجد نسب منشورة");
            return col;
        }
        int[] segColors = {Ui.INK, Ui.MUTED, Ui.WAVE_BEIGE};
        String[] segLabels = {"امتحان ", "مستمر ", "وسطية "};
        for (int i = 0; i < rows.size(); i++) {
            String[] r = rows.get(i);
            String[] vals = {r[1], r[2], r[4]};
            LinearLayout block = new LinearLayout(this);
            block.setOrientation(LinearLayout.VERTICAL);
            block.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
            block.setBackground(Ui.card(Ui.CARD, Ui.LINE, 24, this));
            block.setElevation(Ui.dp(this, 1.5f));
            TextView name = Ui.text(this, r[0], 14.5f, Ui.bold(this), Ui.INK);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            block.addView(name);
            LinearLayout chips = new LinearLayout(this);
            chips.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams chipsP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            chipsP.topMargin = Ui.dp(this, 7);
            for (int s = 0; s < 3; s++) {
                if (vals[s].isEmpty()) continue;
                TextView ch = Ui.text(this, segLabels[s] + pct(vals[s]), 11.5f,
                        Ui.bold(this), s == 0 ? Ui.ON_INK : Ui.INK);
                ch.setBackground(Ui.card(s == 0 ? Ui.INK : Ui.BEIGE, 0, 999, this));
                ch.setPadding(Ui.dp(this, 10), Ui.dp(this, 3), Ui.dp(this, 10), Ui.dp(this, 3));
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (chips.getChildCount() > 0) cp.setMarginStart(Ui.dp(this, 6));
                chips.addView(ch, cp);
            }
            block.addView(chips, chipsP);
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams barP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 6));
            barP.topMargin = Ui.dp(this, 8);
            for (int s = 0; s < 3; s++) {
                float w = pctWeight(vals[s]);
                if (w <= 0) continue;
                View seg = new View(this);
                seg.setBackground(Ui.card(segColors[s], 0, 999, this));
                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.MATCH_PARENT, w);
                if (bar.getChildCount() > 0) sp.setMarginStart(Ui.dp(this, 2));
                bar.addView(seg, sp);
            }
            if (bar.getChildCount() > 0) block.addView(bar, barP);
            LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            bp2.topMargin = Ui.dp(this, 10);
            block.setLayoutParams(bp2);
            col.addView(block);
        }
        return col;
    }

    private View calculatorBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        List<String[]> rows = new ArrayList<>();
        double coefSum = 0;
        for (String[] r : subjectRows()) {
            if (numVal(r[3]) <= 0) continue;
            rows.add(r);
            coefSum += numVal(r[3]);
        }
        if (rows.isEmpty()) {
            emptySmall(col, refreshing ? "جاري الجلب" : "لا توجد معاملات منشورة");
            return col;
        }
        LinearLayout result = new LinearLayout(this);
        result.setOrientation(LinearLayout.VERTICAL);
        result.setBackground(Ui.card(Ui.INK, 0, 26, this));
        result.setPadding(Ui.dp(this, 22), Ui.dp(this, 16), Ui.dp(this, 22), Ui.dp(this, 16));
        result.addView(Ui.text(this, "المعدل", 12.5f, Ui.bold(this), Ui.MUTED_ON_INK));
        TextView avg = Ui.text(this, "--", 40, Ui.black(this), Ui.ON_INK);
        result.addView(avg);
        result.addView(Ui.text(this, "مجموع المعاملات "
                        + (coefSum == Math.floor(coefSum) ? String.valueOf((long) coefSum)
                        : String.format(Locale.US, "%.2f", coefSum)),
                12, Ui.med(this), Ui.MUTED_ON_INK));
        col.addView(result);

        section(col, "العلامات", "");
        LinearLayout list = whiteCard();
        List<EditText> inputs = new ArrayList<>();
        List<Double> coefs = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            String[] r = rows.get(i);
            coefs.add(numVal(r[3]));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            LinearLayout tx = new LinearLayout(this);
            tx.setOrientation(LinearLayout.VERTICAL);
            TextView name = Ui.text(this, r[0], 14, Ui.bold(this), Ui.INK);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tx.addView(name);
            String meta = "معامل " + r[3];
            String pl = pctLine(r);
            if (!pl.isEmpty()) meta += " · " + pl;
            TextView mv = Ui.text(this, meta, 11.5f, Ui.med(this), Ui.MUTED);
            mv.setSingleLine(true);
            mv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tx.addView(mv);
            row.addView(tx, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            EditText input = new EditText(this);
            input.setHint("--");
            input.setHintTextColor(Ui.MUTED);
            input.setTextColor(Ui.INK);
            input.setTypeface(Ui.bold(this));
            input.setTextSize(15);
            input.setGravity(Gravity.CENTER);
            input.setBackground(Ui.card(Ui.BEIGE, 0, 14, this));
            input.setPadding(Ui.dp(this, 8), Ui.dp(this, 7), Ui.dp(this, 8), Ui.dp(this, 7));
            input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                    Ui.dp(this, 74), LinearLayout.LayoutParams.WRAP_CONTENT);
            ip.setMarginStart(Ui.dp(this, 12));
            row.addView(input, ip);
            inputs.add(input);
            list.addView(row);
            if (i < rows.size() - 1) divider(list);
        }
        col.addView(list);
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                double sum = 0, wsum = 0;
                for (int i = 0; i < inputs.size(); i++) {
                    String v = inputs.get(i).getText().toString().trim().replace(',', '.');
                    if (v.isEmpty() || coefs.get(i) <= 0) continue;
                    try {
                        double mark = Double.parseDouble(v);
                        if (mark < 0 || mark > 20) continue;
                        sum += mark * coefs.get(i);
                        wsum += coefs.get(i);
                    } catch (Exception ignored) { }
                }
                avg.setText(wsum > 0 ? String.format(Locale.US, "%.2f", sum / wsum) : "--");
            }
        };
        for (EditText input : inputs) input.addTextChangedListener(watcher);
        return col;
    }

    // ================= النقاط =================
    /** شارة علامة ملونة: ناجح أخضر، راسب أحمر، غائب القيمة رمادية. */
    private TextView gradeBadge(String val) {
        if (val == null || val.isEmpty()) return badge("--", Ui.BEIGE, Ui.MUTED);
        double v;
        try { v = Double.parseDouble(val); }
        catch (Exception e) { return badge(val, Ui.BEIGE, Ui.MUTED); }
        return v >= 10
                ? badge(val, Ui.GREEN_BG, Ui.GREEN_FG)
                : badge(val, Ui.RED_BG, Ui.RED);
    }

    private TextView badge(String text, int bg, int fg) {
        TextView b = Ui.text(this, text, 12.5f, Ui.bold(this), fg);
        b.setBackground(Ui.card(bg, 0, 999, this));
        b.setPadding(Ui.dp(this, 11), Ui.dp(this, 3), Ui.dp(this, 11), Ui.dp(this, 3));
        b.setGravity(Gravity.CENTER);
        return b;
    }

    /** صف علامة مضغوط: اسم وميتا وشارة، بلا أيقونة وبلا فراغ زائد. */
    private void markRow(LinearLayout list, String title, String meta,
                         TextView badgeView, boolean last) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView tv = Ui.text(this, title, 14, Ui.bold(this), Ui.INK);
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(tv);
        if (meta != null && !meta.isEmpty()) {
            TextView mv = Ui.text(this, meta, 11.5f, Ui.med(this), Ui.MUTED);
            mv.setSingleLine(true);
            mv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mp.topMargin = Ui.dp(this, 2);
            tx.addView(mv, mp);
        }
        row.addView(tx, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (badgeView != null) {
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            bp.setMarginStart(Ui.dp(this, 10));
            row.addView(badgeView, bp);
        }
        list.addView(row);
        if (!last) divider(list);
    }

    /** رأس قسم داخل بطاقة: وحدة UE أو فترة تقييم، بشارة معدل إن وجدت. */
    private void subHead(LinearLayout list, String title, String side, TextView badgeView) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Ui.card(Ui.BEIGE, 0, 14, this));
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        TextView tv = Ui.text(this, title, 13, Ui.bold(this), Ui.INK);
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(tv, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (side != null && !side.isEmpty()) {
            TextView sv = Ui.text(this, side, 11.5f, Ui.bold(this), Ui.MUTED);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            sp.setMarginStart(Ui.dp(this, 8));
            row.addView(sv, sp);
        }
        if (badgeView != null) {
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            bp.setMarginStart(Ui.dp(this, 8));
            row.addView(badgeView, bp);
        }
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.topMargin = Ui.dp(this, 10);
        rp.bottomMargin = Ui.dp(this, 2);
        list.addView(row, rp);
    }

    private int gradesTab = 0;
    // سنة النقاط المختارة بـdia بطاقة تسجيلها؛ فارغ = السنة الحالية
    private String gradesDia = "";
    private volatile String gradesYearLoading = "";

    private ScrollView grades() {
        LinearLayout[] h = new LinearLayout[1];
        ScrollView scroll = scrollCol(h);
        LinearLayout col = h[0];
        col.addView(Ui.text(this, "النقاط", 26, Ui.black(this), Ui.INK));

        // تبويبان برك: كشف النقاط / التقويم (نسب المقاييس في المواد والمعاملات)
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(Ui.card(Ui.BEIGE, 0, 999, this));
        tabs.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        if (gradesTab > 1) gradesTab = 0;
        String[] tabNames = {"كشف النقاط", "التقويم"};
        for (int t = 0; t < tabNames.length; t++) {
            final int tab = t;
            TextView tv = chip(tabNames[t], gradesTab == t);
            tv.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
            tv.setOnClickListener(v -> { gradesTab = tab; select(1); });
            tabs.addView(tv, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        LinearLayout.LayoutParams tabsP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tabsP.topMargin = Ui.dp(this, 12);
        col.addView(tabs, tabsP);

        // اختيار السنة: كل بطاقة تسجيل سنة، ولكل سنة نقاطها بـdia تاعها
        java.util.List<JSONObject> years = Identity.years(this);
        String currentDia = Identity.dia(this);
        if (gradesDia.isEmpty()) gradesDia = currentDia;
        boolean diaKnown = false;
        for (JSONObject y : years)
            if (Store.pick(y, "id").equals(gradesDia)) diaKnown = true;
        if (!diaKnown) gradesDia = currentDia;
        final String dia = gradesDia;
        final boolean yearLoading = dia.equals(gradesYearLoading)
                || (dia.equals(currentDia) && gradesLoading);
        if (!years.isEmpty()) {
            LinearLayout yearRow = new LinearLayout(this);
            yearRow.setOrientation(LinearLayout.HORIZONTAL);
            yearRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView yearTitle = Ui.text(this, "السنة", 14.5f, Ui.bold(this), Ui.INK);
            yearRow.addView(yearTitle);
            HorizontalScrollView yearScroll = new HorizontalScrollView(this);
            yearScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout yearChips = new LinearLayout(this);
            yearChips.setOrientation(LinearLayout.HORIZONTAL);
            yearChips.setPadding(Ui.dp(this, 10), 0, 0, 0);
            // سنة مكررة (إعادة) تتميز بالمستوى حتى ما تتلخبطش الحبات
            java.util.Map<String, Integer> labelCount = new java.util.HashMap<>();
            for (JSONObject y : years)
                labelCount.merge(Identity.yearLabel(y), 1, Integer::sum);
            for (JSONObject y : years) {
                final String yDia = Store.pick(y, "id");
                String label = Identity.yearLabel(y);
                if (labelCount.getOrDefault(label, 0) > 1) {
                    String lvl = Store.pick(y, "niveauCode", "codeNiveau",
                            "niveauLibelleCourtAr", "niveauLibelleCourt");
                    if (!lvl.isEmpty()) label = label + " · " + lvl;
                }
                TextView yc = chip(label, yDia.equals(dia));
                yc.setTextSize(13);
                yc.setPadding(Ui.dp(this, 16), Ui.dp(this, 7),
                        Ui.dp(this, 16), Ui.dp(this, 7));
                yc.setOnClickListener(v -> {
                    if (yDia.equals(gradesDia)) return;
                    gradesDia = yDia;
                    select(1);
                    // سنة ما تجلبتش قبل: تجلب نقاطها هي برك
                    if (!Grades.hasAny(this, yDia)
                            && !yDia.equals(gradesYearLoading)) {
                        gradesYearLoading = yDia;
                        new Thread(() -> {
                            try { Grades.refreshYear(this, yDia); }
                            catch (Exception ignored) { }
                            gradesYearLoading = "";
                            runOnUiThread(this::refreshInPlace);
                        }).start();
                    }
                });
                LinearLayout.LayoutParams ycp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                ycp.setMarginStart(Ui.dp(this, 8));
                yearChips.addView(yc, ycp);
            }
            yearScroll.addView(yearChips);
            yearRow.addView(yearScroll, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams yrp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            yrp.topMargin = Ui.dp(this, 12);
            col.addView(yearRow, yrp);
        }

        java.util.Map<String, String> frAr = frArMap();
        // ---- كشف النقاط: بطاقة لكل فترة، أقسام وحدات UE، معدل وأرصدة ----
        JSONArray bilans = gradesTab == 0 ? Grades.bilans(this, dia) : new JSONArray();
        if (gradesTab == 0 && bilans.length() == 0) {
            section(col, "كشف النقاط", "");
            emptySmall(col, yearLoading ? "جاري الجلب"
                    : "لا يوجد كشف نقاط منشور بعد");
        }
        for (int i = 0; i < bilans.length(); i++) {
            JSONObject b = bilans.optJSONObject(i);
            if (b == null) continue;
            String period = periodAr(Store.pick(b, "periodeLibelleAr", "periodeLibelleFr", "periodeLibelle"));
            section(col, period.isEmpty() ? "كشف النقاط" : period, "");
            LinearLayout list = whiteCard();
            String credit = Store.num(b, "creditAcquis");
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            LinearLayout htx = new LinearLayout(this);
            htx.setOrientation(LinearLayout.VERTICAL);
            htx.addView(Ui.text(this, "المعدل", 14.5f, Ui.bold(this), Ui.INK));
            if (!credit.isEmpty()) {
                TextView cv = Ui.text(this, "الأرصدة المحصلة " + credit, 12, Ui.med(this), Ui.MUTED);
                LinearLayout.LayoutParams cvp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                cvp.topMargin = Ui.dp(this, 2);
                htx.addView(cv, cvp);
            }
            head.addView(htx, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView moyBadge = gradeBadge(Store.num(b, "moyenne"));
            moyBadge.setTextSize(16);
            moyBadge.setPadding(Ui.dp(this, 16), Ui.dp(this, 5), Ui.dp(this, 16), Ui.dp(this, 5));
            head.addView(moyBadge);
            list.addView(head);
            JSONArray ues = b.optJSONArray("bilanUes");
            boolean anyMc = false;
            if (ues != null) {
                for (int u = 0; u < ues.length(); u++) {
                    JSONObject ue = ues.optJSONObject(u);
                    if (ue == null) continue;
                    String ueName = (Store.pick(ue, "ueNatureLcAr") + " "
                            + Store.pick(ue, "ueLibelleAr", "ueLibelleFr")).trim();
                    String ueCredit = Store.num(ue, "creditAcquis");
                    String ueCreditTotal = Store.num(ue, "credit");
                    String ueSide = ueCredit.isEmpty() ? ""
                            : "رصيد " + ueCredit
                            + (ueCreditTotal.isEmpty() ? "" : "/" + ueCreditTotal);
                    subHead(list, ueName.isEmpty() ? "وحدة" : ueName, ueSide,
                            gradeBadge(Store.num(ue, "moyenne")));
                    JSONArray mcs = ue.optJSONArray("bilanMcs");
                    if (mcs == null) continue;
                    for (int m = 0; m < mcs.length(); m++) {
                        JSONObject mc = mcs.optJSONObject(m);
                        if (mc == null) continue;
                        String name = arName(Store.pick(mc, "mcLibelleAr"),
                                Store.pick(mc, "mcLibelleFr"), frAr);
                        if (name.isEmpty()) continue;
                        anyMc = true;
                        StringBuilder meta = new StringBuilder();
                        String coef = Store.num(mc, "coefficient");
                        if (!coef.isEmpty()) meta.append("معامل ").append(coef);
                        String cr = Store.num(mc, "creditObtenu");
                        if (!cr.isEmpty()) {
                            if (meta.length() > 0) meta.append(" · ");
                            meta.append("رصيد ").append(cr);
                        }
                        boolean lastMc = m == mcs.length() - 1 && u == ues.length() - 1;
                        markRow(list, name, meta.toString(),
                                gradeBadge(Store.num(mc, "moyenneGenerale")), lastMc);
                    }
                }
            }
            if (!anyMc) markRow(list, "لا توجد مواد", "", null, true);
            col.addView(list);
        }

        // ---- علامات الامتحانات: صفوف مضغوطة بشارات ملونة ----
        if (gradesTab == 0) {
        JSONArray examens = Grades.examens(this, dia);
        List<JSONObject> examRows = new ArrayList<>();
        for (int i = 0; i < examens.length(); i++) {
            JSONObject g = examens.optJSONObject(i);
            if (g == null) continue;
            if (Store.pick(g, "matiereLibelleAr", "mcLibelleAr", "mcLibelleFr").isEmpty()) continue;
            examRows.add(g);
        }
        section(col, "علامات الامتحانات",
                examRows.isEmpty() ? "" : examRows.size() + " علامة");
        if (examRows.isEmpty()) {
            emptySmall(col, yearLoading ? "جاري الجلب" : "لا توجد علامات منشورة");
        } else {
            for (int i = 0; i < examRows.size(); i++) {
                JSONObject g = examRows.get(i);
                String name = arName(Store.pick(g, "matiereLibelleAr", "mcLibelleAr"),
                        Store.pick(g, "mcLibelleFr"), frAr);
                StringBuilder meta = new StringBuilder();
                String session = Store.pick(g, "planningSessionIntitule");
                String sessionAr = session.toLowerCase(Locale.ROOT).contains("session_1")
                        || session.contains("1") && session.toLowerCase(Locale.ROOT).contains("session")
                        ? "الدورة العادية"
                        : session.toLowerCase(Locale.ROOT).contains("session")
                        ? "الدورة الاستدراكية" : session;
                if (!sessionAr.isEmpty()
                        && !sessionAr.toLowerCase(Locale.ROOT).contains("session"))
                    meta.append(sessionAr);
                String coef = Store.num(g, "rattachementMcCoefficient");
                if (!coef.isEmpty()) {
                    if (meta.length() > 0) meta.append(" · ");
                    meta.append("معامل ").append(coef);
                }
                itemCard(col, Icons.FILE, name, meta.toString(),
                        gradeBadge(Store.num(g, "noteExamen")));
            }
        }

        }
        // ---- التقويم: مجمع بالفترة، أسماء عربية واتجاه عربي ----
        if (gradesTab == 1) {
        JSONArray cc = Grades.cc(this, dia);
        java.util.Map<String, List<JSONObject>> ccByPeriod = new java.util.LinkedHashMap<>();
        int ccCount = 0;
        for (int i = 0; i < cc.length(); i++) {
            JSONObject g = cc.optJSONObject(i);
            if (g == null) continue;
            if (Store.pick(g, "rattachementMcMcLibelleAr", "rattachementMcMcLibelleFr",
                    "mcLibelleAr", "mcLibelleFr", "matiereLibelleAr").isEmpty())
                continue;
            // الاسم الفرنسي وحده في الرد: يترجم من المعاملات/الكشف
            String period = periodAr(Store.pick(g, "llPeriodeAr", "llPeriode", "llPeriodeFr"));
            if (period.isEmpty()) period = "التقويم";
            List<JSONObject> group = ccByPeriod.get(period);
            if (group == null) {
                group = new ArrayList<>();
                ccByPeriod.put(period, group);
            }
            group.add(g);
            ccCount++;
        }
        section(col, "التقويم", ccCount == 0 ? "" : ccCount + " علامة");
        if (ccByPeriod.isEmpty()) {
            emptySmall(col, yearLoading ? "جاري الجلب" : "لا توجد علامات منشورة");
        } else {
            for (java.util.Map.Entry<String, List<JSONObject>> e : ccByPeriod.entrySet()) {
                section(col, e.getKey(), "");
                List<JSONObject> group = e.getValue();
                for (int i = 0; i < group.size(); i++) {
                    JSONObject g = group.get(i);
                    String name = arName(
                            Store.pick(g, "rattachementMcMcLibelleAr", "mcLibelleAr",
                                    "matiereLibelleAr", "libelleAr"),
                            Store.pick(g, "rattachementMcMcLibelleFr", "mcLibelleFr",
                                    "libelleFr"), frAr);
                    TextView badgeView = g.optBoolean("absent")
                            ? badge("غائب", Ui.RED_BG, Ui.RED)
                            : gradeBadge(Store.num(g, "note"));
                    String ap = Store.pick(g, "apCode").trim().toUpperCase(Locale.ROOT);
                    String apAr = ap.equals("TD") ? "أعمال موجهة"
                            : ap.equals("TP") ? "أعمال تطبيقية"
                            : ap.startsWith("C") ? "محاضرة" : "";
                    itemCard(col, Icons.PEN, name, apAr, badgeView);
                }
            }
        }

        }
        LinearLayout calc = whiteCard();
        LinearLayout.LayoutParams calcP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        calcP.topMargin = Ui.dp(this, 14);
        calc.setLayoutParams(calcP);
        addRow(calc, Icons.CALC, "حاسبة المعدل", "", "", true)
                .setOnClickListener(v -> subScreen("حاسبة المعدل", calculatorBody()));
        col.addView(calc);
        return scroll;
    }

    // ================= البطاقة =================
    private ScrollView cardScreen() {
        LinearLayout[] h = new LinearLayout[1];
        ScrollView scroll = scrollCol(h);
        LinearLayout col = h[0];
        // حشوة علوية بقدر شريط الحالة كيما باقي الشاشات: العنوان ما يتقصش ولا يتداخل معه
        col.setPadding(Ui.dp(this, 8), statusInset + Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 18));
        col.addView(Ui.text(this, "بطاقة الطالب", 26, Ui.black(this), Ui.INK));

        // تبديل طالب / إقامة
        LinearLayout toggle = new LinearLayout(this);
        toggle.setOrientation(LinearLayout.HORIZONTAL);
        toggle.setBackground(Ui.card(Ui.BEIGE, 0, 999, this));
        toggle.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        TextView tStudent = chip("بطاقة الطالب", true);
        TextView tRes = chip("بطاقة الإقامة", false);
        tStudent.setPadding(Ui.dp(this, 14), Ui.dp(this, 7), Ui.dp(this, 14), Ui.dp(this, 7));
        tRes.setPadding(Ui.dp(this, 14), Ui.dp(this, 7), Ui.dp(this, 14), Ui.dp(this, 7));
        toggle.addView(tStudent, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        toggle.addView(tRes, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.topMargin = Ui.dp(this, 12);
        tp.bottomMargin = Ui.dp(this, 10);
        col.addView(toggle, tp);

        StudentCardView card = new StudentCardView(this);
        String first = Identity.firstNameAr(this);
        card.bind(Identity.currentCard(this), Photo.cached(this),
                first.isEmpty() ? "ط" : first.substring(0, 1));
        card.bindResidence(Services.residence(this));
        // البطاقة أصغر شوية بهامش حولها، الحقول تبقى مقروءة
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.leftMargin = Ui.dp(this, 18);
        cp.rightMargin = Ui.dp(this, 18);
        cp.topMargin = Ui.dp(this, 30);
        cp.bottomMargin = Ui.dp(this, 10);
        card.setLayoutParams(cp);
        col.addView(card);
        LinearLayout photoRow = new LinearLayout(this);
        photoRow.setOrientation(LinearLayout.HORIZONTAL);
        photoRow.setGravity(Gravity.CENTER);
        TextView pickPhoto = chip(Photo.hasLocal(this) ? "تغيير الصورة" : "اختيار صورة", false);
        pickPhoto.setTextSize(14.5f);
        pickPhoto.setBackground(Ui.card(Ui.CARD, Ui.BORDER, 999, this));
        pickPhoto.setTextColor(Ui.INK);
        pickPhoto.setPadding(Ui.dp(this, 22), Ui.dp(this, 12), Ui.dp(this, 22), Ui.dp(this, 12));
        pickPhoto.setOnClickListener(v -> pickLocalPhoto());
        Ui.press(pickPhoto);
        photoRow.addView(pickPhoto);
        if (Photo.hasLocal(this)) {
            TextView deletePhoto = chip("حذف الصورة", false);
            deletePhoto.setTextSize(14.5f);
            deletePhoto.setBackground(Ui.card(Ui.CARD, Ui.BORDER, 999, this));
            deletePhoto.setTextColor(Ui.INK);
            deletePhoto.setPadding(Ui.dp(this, 22), Ui.dp(this, 12), Ui.dp(this, 22), Ui.dp(this, 12));
            deletePhoto.setOnClickListener(v -> {
                Photo.deleteLocal(this);
                Toast.makeText(this, "حذفت الصورة", Toast.LENGTH_SHORT).show();
                refreshInPlace();
            });
            Ui.press(deletePhoto);
            LinearLayout.LayoutParams delP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            delP.setMarginStart(Ui.dp(this, 10));
            photoRow.addView(deletePhoto, delP);
        }
        LinearLayout.LayoutParams photoP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        photoP.topMargin = Ui.dp(this, 2);
        photoP.bottomMargin = Ui.dp(this, 10);
        col.addView(photoRow, photoP);
        Runnable syncToggle = () -> {
            boolean back = card.isFlipped();
            tStudent.setBackground(Ui.card(back ? Ui.BEIGE : Ui.INK, 0, 999, this));
            tStudent.setTextColor(back ? Ui.INK : Ui.ON_INK);
            tRes.setBackground(Ui.card(back ? Ui.INK : Ui.BEIGE, 0, 999, this));
            tRes.setTextColor(back ? Ui.ON_INK : Ui.INK);
        };
        tStudent.setOnClickListener(v -> { card.showFace(false); syncToggle.run(); });
        tRes.setOnClickListener(v -> { card.showFace(true); syncToggle.run(); });
        card.setOnClickListener(v -> {
            card.showFace(!card.isFlipped());
            syncToggle.run();
        });
        String uuid = Session.uuid(this);
        if (!uuid.isEmpty()) {
            new Thread(() -> {
                byte[] f = Net.qrBytes("/checkInscription/" + uuid);
                byte[] b = Net.qrBytes("checkHebergement/" + uuid);
                Bitmap fb = f == null ? null : BitmapFactory.decodeByteArray(f, 0, f.length);
                Bitmap bb = b == null ? null : BitmapFactory.decodeByteArray(b, 0, b.length);
                runOnUiThread(() -> { if (!isFinishing()) card.setQr(fb, bb); });
            }).start();
        }
        return scroll;
    }

    private int libTab = 0;

    // ================= المكتبة =================
    private ScrollView library() {
        // إيقاظ خادم بحث سكريبد من فتح المكتبة، قبل ما يوصل لتبويبه
        Campus.scribdWake();
        LinearLayout[] h = new LinearLayout[1];
        ScrollView scroll = scrollCol(h);
        LinearLayout col = h[0];
        col.addView(Ui.text(this, "المكتبة", 26, Ui.black(this), Ui.INK));

        // تبويبان كيما بوابة الطالب القديمة: الدروس المفتوحة / سكريبد
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(Ui.card(Ui.BEIGE, 0, 999, this));
        tabs.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        if (libTab > 1) libTab = 0;
        String[] tabNames = {"الدروس المفتوحة", "سكريبد"};
        for (int t = 0; t < tabNames.length; t++) {
            final int tab = t;
            TextView tv = chip(tabNames[t], libTab == t);
            tv.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
            tv.setOnClickListener(v -> { libTab = tab; select(3); });
            tabs.addView(tv, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        LinearLayout.LayoutParams tabsP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tabsP.topMargin = Ui.dp(this, 12);
        col.addView(tabs, tabsP);
        if (libTab == 1) {
            scribdBody(col);
            return scroll;
        }

        LinearLayout search = new LinearLayout(this);
        search.setOrientation(LinearLayout.HORIZONTAL);
        search.setGravity(Gravity.CENTER_VERTICAL);
        search.setBackground(Ui.card(Ui.CARD, Ui.LINE, 18, this));
        search.setElevation(Ui.dp(this, 1.5f));
        search.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4));
        Icons searchIcon = new Icons(this, Icons.SEARCH, Ui.MUTED, 1.9f);
        LinearLayout.LayoutParams sip = new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20));
        sip.setMarginEnd(Ui.dp(this, 10));
        search.addView(searchIcon, sip);
        EditText input = new EditText(this);
        input.setHint("بحث");
        input.setHintTextColor(Ui.MUTED);
        input.setTextColor(Ui.INK);
        input.setTypeface(Ui.bold(this));
        input.setTextSize(14.5f);
        input.setBackground(null);
        input.setSingleLine(true);
        search.addView(input, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams sep = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 54));
        sep.topMargin = Ui.dp(this, 14);
        search.setLayoutParams(sep);
        col.addView(search);

        // بحث حي DSpace عند الضغط على أيقونة البحث
        searchIcon.setOnClickListener(v -> {
            String q = input.getText().toString().trim();
            if (q.length() < 2) return;
            Toast.makeText(this, "جاري البحث", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                JSONArray results = Campus.librarySearch(q);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    LinearLayout body = new LinearLayout(this);
                    body.setOrientation(LinearLayout.VERTICAL);
                    if (results.length() == 0) {
                        emptySmall(body, "لا نتائج");
                    } else {
                        LinearLayout l2 = whiteCard();
                        for (int i = 0; i < results.length(); i++) {
                            JSONObject o = results.optJSONObject(i);
                            if (o == null) continue;
                            String meta = o.optString("author");
                            if (!o.optString("year").isEmpty())
                                meta = (meta.isEmpty() ? "" : meta + " · ") + o.optString("year");
                            if (!o.optString("type").isEmpty())
                                meta = (meta.isEmpty() ? "" : meta + " · ") + o.optString("type");
                            if (meta.isEmpty())
                                meta = o.optString("base").replace("https://", "");
                            LinearLayout row = addRow(l2, Icons.BOOK, o.optString("title"),
                                    meta, "", i == results.length() - 1);
                            final String base = o.optString("base");
                            final String itemUuid = o.optString("uuid");
                            row.setOnClickListener(vv -> {
                                Toast.makeText(this, "جاري تجهيز الملف", Toast.LENGTH_SHORT).show();
                                new Thread(() -> {
                                    String url = Campus.libraryPdfUrl(base, itemUuid);
                                    runOnUiThread(() -> {
                                        if (isFinishing()) return;
                                        if (url.isEmpty())
                                            Toast.makeText(this, "لا ملف مرفق في هذه الوثيقة",
                                                    Toast.LENGTH_SHORT).show();
                                        else openUrl(url);
                                    });
                                }).start();
                            });
                        }
                        body.addView(l2);
                    }
                    subScreen("نتائج البحث", body);
                });
            }).start();
        });
        String[][] items = {
                {"المحاضرات", "دروس السداسي"},
                {"الأعمال الموجهة", "سلاسل وحلول"},
                {"الأعمال التطبيقية", "أعمال تطبيقية"},
                {"الامتحانات السابقة", "مواضيع وحلول"},
                {"المذكرات", "مذكرات التخرج"},
                {"الكتب", "مراجع"},
        };
        section(col, "الأقسام", "");
        LinearLayout list = whiteCard();
        col.addView(list);
        Runnable render = () -> {
            list.removeAllViews();
            String q = input.getText().toString().trim();
            int shown = 0;
            for (String[] item : items) {
                if (!q.isEmpty() && !item[0].contains(q) && !item[1].contains(q)) continue;
                shown++;
            }
            int done = 0;
            for (String[] item : items) {
                if (!q.isEmpty() && !item[0].contains(q) && !item[1].contains(q)) continue;
                done++;
                LinearLayout row = addRow(list, Icons.BOOK, item[0], item[1], "",
                        done == shown);
                row.setOnClickListener(v -> {
                    input.setText(item[0]);
                    searchIcon.performClick();
                });
            }
            if (shown == 0) addRow(list, -1, "لا نتائج", "", "", true);
        };
        render.run();
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { render.run(); }
        });
        return scroll;
    }


    /** سكريبد كيما القديمة: حبات مقاييس، بحث، عرض بالمشغل الرسمي. */
    private void scribdBody(LinearLayout col) {
        LinearLayout search = new LinearLayout(this);
        search.setOrientation(LinearLayout.HORIZONTAL);
        search.setGravity(Gravity.CENTER_VERTICAL);
        search.setBackground(Ui.card(Ui.CARD, Ui.LINE, 18, this));
        search.setElevation(Ui.dp(this, 1.5f));
        search.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4));
        Icons searchIcon = new Icons(this, Icons.SEARCH, Ui.MUTED, 1.9f);
        LinearLayout.LayoutParams sip = new LinearLayout.LayoutParams(
                Ui.dp(this, 20), Ui.dp(this, 20));
        sip.setMarginEnd(Ui.dp(this, 10));
        search.addView(searchIcon, sip);
        EditText input = new EditText(this);
        input.setHint("بحث");
        input.setHintTextColor(Ui.MUTED);
        input.setTextColor(Ui.INK);
        input.setTypeface(Ui.bold(this));
        input.setTextSize(14.5f);
        input.setBackground(null);
        input.setSingleLine(true);
        search.addView(input, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams sep = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 54));
        sep.topMargin = Ui.dp(this, 14);
        search.setLayoutParams(sep);
        col.addView(search);

        LinearLayout resultsBox = new LinearLayout(this);
        resultsBox.setOrientation(LinearLayout.VERTICAL);

        final int[] searchGen = {0};
        java.util.function.Consumer<String> run = new java.util.function.Consumer<String>() {
            @Override public void accept(String q) {
            String query = q == null ? "" : q.trim();
            if (query.length() < 2) return;
            final int gen = ++searchGen[0];
            resultsBox.removeAllViews();
            section(resultsBox, "النتائج", "");
            LinearLayout wait = whiteCard();
            addRow(wait, -1, "جاري البحث",
                    "أول بحث قد يستغرق وقتا حتى يستيقظ الخادم", "", true);
            resultsBox.addView(wait);
            new Thread(() -> {
                Campus.Scribd found = Campus.scribdSearch(MainActivity.this, query);
                JSONArray results = found.results;
                runOnUiThread(() -> {
                    if (isFinishing() || gen != searchGen[0]) return;
                    resultsBox.removeAllViews();
                    section(resultsBox, "النتائج", "");
                    LinearLayout card = whiteCard();
                    if (results == null) {
                        LinearLayout err = addRow(card, -1, "تعذر إجراء البحث",
                                found.error, "إعادة المحاولة", true);
                        err.setOnClickListener(v -> accept(query));
                    } else if (results.length() == 0) {
                        addRow(card, -1, "لا نتائج مطابقة",
                                "جرّب كلمات فرنسية أبسط أو اختر مقياسا من الأعلى",
                                "", true);
                    } else {
                        for (int i = 0; i < results.length(); i++) {
                            JSONObject o = results.optJSONObject(i);
                            if (o == null) continue;
                            String snippet = o.optString("snippet");
                            if (snippet.length() > 110)
                                snippet = snippet.substring(0, 110) + "…";
                            LinearLayout row = addRow(card, Icons.BOOK,
                                    o.optString("title", "وثيقة"), snippet, "عرض",
                                    i == results.length() - 1);
                            final String id = o.optString("id");
                            final String docTitle = o.optString("title", "وثيقة سكريبد");
                            row.setOnClickListener(v -> {
                                if (id.matches("[0-9]+"))
                                    subScreen(docTitle, scribdViewerBody(id));
                                else
                                    Toast.makeText(MainActivity.this, "تعذر فتح الوثيقة",
                                            Toast.LENGTH_SHORT).show();
                            });
                        }
                    }
                    resultsBox.addView(card);
                });
            }).start();
            }
        };
        searchIcon.setOnClickListener(v -> run.accept(input.getText().toString()));
        input.setOnEditorActionListener((v, actionId, event) -> {
            run.accept(input.getText().toString());
            return true;
        });

        // حبات المقاييس نفسها في القديمة (SC_CHIPS)
        String[][] chips = {
                {"محاسبة التسيير", "comptabilité de gestion cours"},
                {"إحصاء", "statistiques probabilités cours exercices"},
                {"اقتصاد كلي", "macroéconomie cours"},
                {"رياضيات مالية", "mathématiques financières cours exercices"},
                {"مالية عمومية", "finances publiques cours"},
                {"اقتصاد نقدي", "économie monétaire cours"},
                {"منهجية", "méthodologie de recherche mémoire"},
                {"ذكاء اصطناعي", "intelligence artificielle cours"},
                {"تسيير", "gestion management cours"},
        };
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        for (String[] c : chips) {
            TextView tv = chip(c[0], false);
            tv.setPadding(Ui.dp(this, 14), Ui.dp(this, 8),
                    Ui.dp(this, 14), Ui.dp(this, 8));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            cp.setMarginEnd(Ui.dp(this, 8));
            tv.setOnClickListener(v -> {
                input.setText(c[1]);
                run.accept(c[1]);
            });
            chipRow.addView(tv, cp);
        }
        hs.addView(chipRow);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hp.topMargin = Ui.dp(this, 14);
        col.addView(hs, hp);
        col.addView(resultsBox);
    }


    /** عارض سكريبد داخل التطبيق كيما القديمة: المشغل الرسمي بلا كروم. */
    private View scribdViewerBody(String id) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setTag("scribdViewer");
        ProgressBar progress = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        col.addView(progress, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 3)));
        TextView status = Ui.text(this, "", 13.5f, Ui.bold(this), Ui.MUTED);
        status.setGravity(Gravity.CENTER);
        status.setVisibility(View.GONE);
        status.setPadding(Ui.dp(this, 18), Ui.dp(this, 14),
                Ui.dp(this, 18), Ui.dp(this, 14));
        col.addView(status);
        WebView web = new WebView(this);
        scribdWeb = web;
        web.setBackgroundColor(Ui.CARD);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setSupportZoom(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        ws.setSafeBrowsingEnabled(true);
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView view, int p) {
                progress.setProgress(p);
                progress.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(
                    WebView view, WebResourceRequest request) {
                String url = request.getUrl() == null ? ""
                        : request.getUrl().toString();
                // مضيفات سكريبد فقط داخل العارض؛ غيرها يحجب
                // حتى لا يعرض تصيد داخل واجهة التطبيق.
                String host = request.getUrl() == null ? ""
                        : String.valueOf(request.getUrl().getHost());
                if (url.startsWith("about:")
                        || (url.startsWith("https://")
                            && (host.equals("scribd.com")
                                || host.endsWith(".scribd.com"))))
                    return false;
                return true;
            }
            @Override public void onReceivedError(WebView view,
                    WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    progress.setVisibility(View.GONE);
                    status.setText("تعذر تحميل الوثيقة. تحقق من اتصال الإنترنت ثم أعد المحاولة");
                    status.setVisibility(View.VISIBLE);
                }
            }
        });
        col.addView(web, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        web.loadUrl("https://www.scribd.com/embeds/" + id + "/content");
        return col;
    }

    // ================= إعدادات وحسابي كيما وجبات الجامعة بالضبط =================
    /** بطاقة بيضاء مدورة كبيرة بحد بيج، كيما بطاقات إعدادات الوجبات. */
    private LinearLayout mealsCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.card(Ui.CARD, Ui.BORDER, 24, this));
        card.setElevation(Ui.dp(this, 1.5f));
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 4), Ui.dp(this, 14), Ui.dp(this, 4));
        return card;
    }

    private void mealsSection(LinearLayout col, String title) {
        TextView t = Ui.text(this, title, 19, Ui.black(this), Ui.INK);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.topMargin = Ui.dp(this, 22);
        tp.bottomMargin = Ui.dp(this, 12);
        col.addView(t, tp);
    }

    /** بطاقة الحساب: مربع بيج مدور بأيقونة، الاسم، والإقامة/المستوى تحتها. */
    private LinearLayout accountCard() {
        LinearLayout card = mealsCard();
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 11), Ui.dp(this, 14), Ui.dp(this, 11));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout box = new FrameLayout(this);
        box.setBackground(Ui.card(Ui.BEIGE, Ui.BORDER, 14, this));
        box.setClipToOutline(true);
        Bitmap photo = Photo.cached(this);
        if (photo != null) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageAlpha(255);
            iv.setImageBitmap(photo);
            box.addView(iv, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        } else {
            Icons icon = new Icons(this, Icons.USER, Ui.INK, 2.1f);
            FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24));
            ip.gravity = Gravity.CENTER;
            box.addView(icon, ip);
        }
        box.setOnClickListener(v -> pickLocalPhoto());
        Ui.press(box);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46));
        bp.setMarginEnd(Ui.dp(this, 14));
        row.addView(box, bp);
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(Ui.text(this, Identity.fullNameAr(this), 16.5f, Ui.black(this), Ui.INK));
        String sub = Services.residenceName(Services.residence(this));
        if (sub.isEmpty()) {
            JSONObject c = Identity.currentCard(this);
            sub = Store.pick(c, "niveauLibelleLongAr", "ofLlFiliereArabe", "ofLlFiliere");
        }
        if (!sub.isEmpty()) {
            TextView sv = Ui.text(this, sub, 12.5f, Ui.med(this), Ui.MUTED);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            sp.topMargin = Ui.dp(this, 4);
            tx.addView(sv, sp);
        }
        row.addView(tx, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row);
        return card;
    }

    /** صف وجبات: مربع بيج مدور بالأيقونة، الاسم، وسهم أو حبة قيمة في الطرف. */
    private LinearLayout mealsRow(LinearLayout list, int iconKind, String title,
                                  String pillText, boolean last) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 11), 0, Ui.dp(this, 11));
        row.setMinimumHeight(Ui.dp(this, 62));
        FrameLayout box = new FrameLayout(this);
        box.setBackground(Ui.card(Ui.BEIGE, Ui.BORDER, 14, this));
        Icons icon = new Icons(this, iconKind, Ui.INK, 2f);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20));
        ip.gravity = Gravity.CENTER;
        box.addView(icon, ip);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        bp.setMarginEnd(Ui.dp(this, 15));
        row.addView(box, bp);
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = Ui.text(this, title, 15, Ui.bold(this), Ui.INK);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(titleView);
        boolean longValue = pillText != null && pillText.length() > 14;
        if (longValue) {
            TextView sub = Ui.text(this, pillText, 13.5f, Ui.med(this), Ui.MUTED);
            LinearLayout.LayoutParams subP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            subP.topMargin = Ui.dp(this, 3);
            tx.addView(sub, subP);
        }
        row.addView(tx, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (pillText != null && !pillText.isEmpty() && !longValue) {
            TextView pill = Ui.text(this, pillText, 13.5f, Ui.bold(this), Ui.MUTED);
            pill.setGravity(Gravity.CENTER);
            pill.setBackground(Ui.card(Ui.CARD, Ui.BORDER, 999, this));
            pill.setSingleLine(true);
            pill.setPadding(Ui.dp(this, 14), Ui.dp(this, 7), Ui.dp(this, 14), Ui.dp(this, 7));
            row.addView(pill);
        } else {
            Icons chev = new Icons(this, Icons.CHEV, Ui.INK, 2f);
            row.addView(chev, new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)));
        }
        Ui.press(row);
        list.addView(row);
        if (!last) divider(list);
        return row;
    }

    /** بطاقة الإصدار وفحص التحديث كيما الوجبات: عمودان وزر حبة. */
    private LinearLayout versionCard() {
        LinearLayout card = mealsCard();
        // ضغط مطول على بطاقة الإصدار: مدخل مسؤول مخفي لهاتف جديد
        // (الهوية لم تسجل/تخزن بعد) محمي بكلمة مرور المسؤول خادميا.
        card.setOnLongClickListener(v -> {
            adminBootstrap = true;
            subScreen("قسم المسؤول", dashboardBody());
            return true;
        });
        card.setPadding(Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 18));
        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.addView(Ui.text(this, "الإصدار", 13.5f, Ui.med(this), Ui.MUTED));
        TextView ver = Ui.text(this, Updater.installedName(this), 21, Ui.black(this), Ui.INK);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vp.topMargin = Ui.dp(this, 6);
        right.addView(ver, vp);
        cols.addView(right, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        View sep = new View(this);
        sep.setBackgroundColor(Ui.LINE);
        LinearLayout.LayoutParams sepP = new LinearLayout.LayoutParams(1, Ui.dp(this, 52));
        sepP.setMarginStart(Ui.dp(this, 14));
        sepP.setMarginEnd(Ui.dp(this, 14));
        cols.addView(sep, sepP);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(Ui.text(this, "آخر فحص للتحديث", 13.5f, Ui.med(this), Ui.MUTED));
        long last = Updater.prefs(this).getLong("last_check", 0);
        String when = last <= 0 ? "—" : new SimpleDateFormat("yyyy-MM-dd HH:mm",
                Locale.US).format(new java.util.Date(last));
        TextView wv = Ui.text(this, when, 16, Ui.bold(this), Ui.INK);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wp.topMargin = Ui.dp(this, 8);
        left.addView(wv, wp);
        cols.addView(left, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(cols);
        TextView check = Ui.text(this, "فحص التحديث", 15.5f, Ui.bold(this), Ui.INK);
        check.setGravity(Gravity.CENTER);
        check.setBackground(Ui.card(Ui.CARD, Ui.BORDER, 999, this));
        check.setPadding(Ui.dp(this, 22), Ui.dp(this, 15), Ui.dp(this, 22), Ui.dp(this, 15));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.topMargin = Ui.dp(this, 18);
        check.setOnClickListener(v -> {
            check.setText("جاري الفحص");
            Updater.checkNow(this, updateCallback(), () -> {
                check.setText("فحص التحديث");
                Toast.makeText(this, "لا تحديث متوفر", Toast.LENGTH_SHORT).show();
            });
        });
        Ui.press(check);
        card.addView(check, cp);
        return card;
    }

    /** بطاقة تسجيل الخروج حمراء كيما اللوكال المعتمد. */
    private LinearLayout logoutPill() {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(Ui.card(Color.rgb(217, 45, 32), 0, 20, this));
        pill.setElevation(Ui.dp(this, 1.5f));
        pill.setPadding(Ui.dp(this, 18), Ui.dp(this, 14), Ui.dp(this, 18), Ui.dp(this, 14));
        FrameLayout box = new FrameLayout(this);
        box.setBackground(Ui.card(Color.argb(41, 255, 255, 255), 0, 999, this));
        Icons icon = new Icons(this, Icons.LOGOUT, Color.WHITE, 2f);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20));
        ip.gravity = Gravity.CENTER;
        box.addView(icon, ip);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38));
        bp.setMarginEnd(Ui.dp(this, 12));
        pill.addView(box, bp);
        pill.addView(Ui.text(this, "تسجيل الخروج", 17, Ui.bold(this), Color.WHITE),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Icons chev = new Icons(this, Icons.CHEV, Color.argb(166, 255, 255, 255), 2.2f);
        pill.addView(chev, new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18)));
        pill.setOnClickListener(v -> {
            ClassReminder.cancelAll(this);
            Session.logout(this);
            startActivity(new Intent(this, LoginActivity.class));
            finish();
        });
        Ui.press(pill);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pp.topMargin = Ui.dp(this, 18);
        pill.setLayoutParams(pp);
        return pill;
    }

    /** لوغو تلغرام مرسوم: دائرة زرقاء وطائرة ورقية بيضاء. */
    private View telegramLogo() {
        return new View(this) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override protected void onDraw(Canvas cv) {
                float s = Math.min(getWidth(), getHeight()) / 48f;
                cv.scale(s, s);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.rgb(34, 158, 217));
                cv.drawCircle(24, 24, 24, paint);
                android.graphics.Path plane = new android.graphics.Path();
                plane.moveTo(35.6f, 12.4f);
                plane.lineTo(11.9f, 21.2f);
                plane.cubicTo(11f, 21.54f, 11.03f, 22.8f, 11.95f, 23.1f);
                plane.lineTo(17.9f, 24.97f);
                plane.lineTo(20.2f, 32.09f);
                plane.cubicTo(20.48f, 32.94f, 21.55f, 33.19f, 22.2f, 32.54f);
                plane.lineTo(25.32f, 29.48f);
                plane.lineTo(30.9f, 33.58f);
                plane.cubicTo(31.65f, 34.13f, 32.75f, 33.78f, 32.95f, 32.88f);
                plane.lineTo(36.37f, 15.26f);
                plane.cubicTo(36.59f, 14.11f, 35.47f, 13.24f, 34.5f, 13.5f);
                plane.close();
                paint.setColor(Color.WHITE);
                cv.drawPath(plane, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.7f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setColor(Color.rgb(34, 158, 217));
                cv.drawLine(18.3f, 24.9f, 31.6f, 16.1f, paint);
            }
        };
    }

    /** بطاقة البحوث الجامعية تحت تسجيل الخروج، كيما اللوكال المعتمد. */
    private LinearLayout researchPromoCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.card(Ui.CARD, Ui.BORDER, 24, this));
        card.setElevation(Ui.dp(this, 1.5f));
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 15), Ui.dp(this, 16), Ui.dp(this, 13));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(Ui.card(Ui.INK, 0, 12, this));
        Icons grad = new Icons(this, Icons.GRAD, Ui.ON_INK, 1.8f);
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(Ui.dp(this, 21), Ui.dp(this, 21));
        gp.gravity = Gravity.CENTER;
        badge.addView(grad, gp);
        LinearLayout.LayoutParams bpp = new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38));
        bpp.setMarginEnd(Ui.dp(this, 11));
        head.addView(badge, bpp);
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView title = Ui.text(this, "خصك بحث جامعي / مذكرة تخرج\nفيش تيدي؟",
                16.5f, Ui.bold(this), Ui.INK);
        title.setLineSpacing(0, 1.25f);
        tx.addView(title);
        TextView call = Ui.text(this, "تواصل معايا", 13.5f, Ui.bold(this),
                Ui.FAINT);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.topMargin = Ui.dp(this, 2);
        tx.addView(call, cp);
        head.addView(tx, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(head);

        LinearLayout tg = new LinearLayout(this);
        tg.setOrientation(LinearLayout.HORIZONTAL);
        tg.setGravity(Gravity.CENTER_VERTICAL);
        tg.setBackground(Ui.card(Ui.TG_BG, 0, 15, this));
        tg.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.topMargin = Ui.dp(this, 12);

        // مجموعة واحدة منظمة: اسم تلغرام فوق اللوغو، واليوزر في وسط الصف.
        LinearLayout tgBrand = new LinearLayout(this);
        tgBrand.setOrientation(LinearLayout.VERTICAL);
        tgBrand.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView tgName = Ui.text(this, "تلغرام", 11.5f, Ui.med(this),
                Ui.TG_NAME);
        tgName.setGravity(Gravity.CENTER);
        tgBrand.addView(tgName, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32));
        lp.topMargin = Ui.dp(this, 2);
        tgBrand.addView(telegramLogo(), lp);
        tg.addView(tgBrand, new LinearLayout.LayoutParams(Ui.dp(this, 54),
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView user = Ui.text(this, "@vmw23", 16.5f, Ui.bold(this), Ui.INK);
        user.setTextDirection(View.TEXT_DIRECTION_LTR);
        user.setGravity(Gravity.CENTER);
        tg.addView(user, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // مساحة مقابلة لمجموعة تلغرام حتى يبقى اليوزر في الوسط بالضبط.
        tg.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 54), 1));
        tg.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://t.me/vmw23")));
            } catch (Exception e) {
                Toast.makeText(this, "تعذر فتح تلغرام", Toast.LENGTH_SHORT).show();
            }
        });
        Ui.press(tg);
        card.addView(tg, tp);

        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pp.topMargin = Ui.dp(this, 12);
        card.setLayoutParams(pp);
        return card;
    }

    private View privacyBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout card = mealsCard();
        card.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 16));
        String[] lines = {
                "بياناتك الجامعية تجلب من خوادم الوزارة وجامعتك مباشرة إلى هاتفك.",
                "كلمة السر لا تخزن إلا في خزنة هاتفك إن فعلت تذكرني، ولا ترسل لأي خادم آخر.",
                "إحصائيات الاستعمال مجهولة: نسخة التطبيق والولاية فقط، بلا اسم ولا رقم تسجيل.",
                "رسالة الدعم: تصل للمسؤول بلا اسم ظاهر، لكن اسمك ورقم تسجيلك وولايتك ترفق محجوبة عند الخادم، ولا يكشفها المسؤول إلا عند الحاجة أو الإساءة وبعد إعادة إدخال كلمة مروره، ويسجل كل كشف.",
                "إشعارات التطبيق تصل عبر Firebase بموضوع عام، بلا بيانات شخصية.",
        };
        for (int i = 0; i < lines.length; i++) {
            TextView t = Ui.text(this, lines[i], 14.5f, Ui.med(this), Ui.INK);
            t.setLineSpacing(0, 1.5f);
            t.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            card.addView(t);
            if (i < lines.length - 1) divider(card);
        }
        col.addView(card);
        return col;
    }

    // ================= حسابي =================
    private ScrollView account() {
        LinearLayout[] h = new LinearLayout[1];
        ScrollView scroll = scrollCol(h);
        LinearLayout col = h[0];
        col.addView(Ui.text(this, "حسابي", 30, Ui.black(this), Ui.INK));

        mealsSection(col, "الحساب");
        col.addView(accountCard());

        mealsSection(col, "الملف الجامعي");
        LinearLayout list = mealsCard();
        String group = Subjects.groupLine(this);
        mealsRow(list, Icons.GRID, "المجموعة والفوج", group, false);
        mealsRow(list, Icons.FILE, "تسجيلاتي", "", false)
                .setOnClickListener(v -> subScreen("تسجيلاتي", registrationsBody()));
        mealsRow(list, Icons.CARD, "بطاقة الطالب", "", false)
                .setOnClickListener(v -> select(2));
        mealsRow(list, Icons.USER, "صورة الطالب",
                Photo.hasLocal(this) ? "محلية" : "اختيار", false)
                .setOnClickListener(v -> pickLocalPhoto());
        if (Photo.hasLocal(this))
            mealsRow(list, Icons.USER, "حذف الصورة المحلية", "", false)
                    .setOnClickListener(v -> {
                        Photo.deleteLocal(this);
                        Toast.makeText(this, "حذفت الصورة", Toast.LENGTH_SHORT).show();
                        refreshInPlace();
                    });
        mealsRow(list, Icons.USER, "ملفي الشامل", "", true)
                .setOnClickListener(v -> subScreen("ملفي الشامل", profileBody()));
        col.addView(list);

        mealsSection(col, "التطبيق");
        LinearLayout app = mealsCard();
        if (Admin.isAdmin(this))
            mealsRow(app, Icons.SHIELD, "المسؤول", "", false)
                    .setOnClickListener(v -> subScreen("قسم المسؤول", dashboardBody()));
        mealsRow(app, Icons.INFO, "الدعم", "", false)
                .setOnClickListener(v -> subScreen("الدعم", supportBody()));
        mealsRow(app, Icons.SETTINGS, "الإعدادات", "", true)
                .setOnClickListener(v -> subScreen("الإعدادات", settingsBody()));
        col.addView(app);

        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vp.topMargin = Ui.dp(this, 18);
        col.addView(versionCard(), vp);
        col.addView(logoutPill());
        col.addView(researchPromoCard());
        return scroll;
    }


    // ================= خدمات حية عامة =================
    private static final String[][] LABELS = {
            {"llResidanceArabe", "الإقامة"}, {"llAffectation", "الجناح والغرفة"},
            {"chambre", "الغرفة"}, {"pavillon", "الجناح"},
            {"montant", "المبلغ"}, {"amount", "المبلغ"}, {"solde", "الرصيد"},
            {"libelle", "البيان"}, {"libelleAr", "البيان"}, {"motif", "السبب"},
            {"dateDebut", "من"}, {"dateFin", "إلى"}, {"debut", "من"}, {"fin", "إلى"},
            {"date", "التاريخ"}, {"anneeAcademiqueCode", "السنة الجامعية"},
            {"statut", "الحالة"}, {"status", "الحالة"}, {"etat", "الحالة"},
            {"validee", "مصادق عليها"}, {"decision", "القرار"},
            {"mcLibelleAr", "المقياس"}, {"matiere", "المقياس"},
            {"dateExamen", "تاريخ الامتحان"}, {"heure", "الساعة"},
            {"salle", "القاعة"}, {"type", "النوع"}, {"typeDemande", "النوع"},
            {"dateDemande", "تاريخ الطلب"}, {"transportPayed", "الدفع"},
            {"dateExpirationCardSetram", "صالحة إلى"},
            {"sit_dep", "القسم"}, {"sit_bf", "مكتبة الكلية"}, {"sit_bc", "المكتبة المركزية"},
            {"sit_ru", "الإقامة"}, {"sit_brs", "خدمة المنحة"},
            {"titre", "العنوان"}, {"contenu", "النص"}, {"texte", "النص"},
            {"typeSessionAr", "الدورة"}, {"libellePeriodeAr", "الفترة"},
            {"heureDebut", "من"}, {"heureFin", "إلى"}, {"duree", "المدة"},
            {"salleExamen", "القاعة"}, {"mcLibelleFr", "المقياس"},
            {"nom", "الاسم"}, {"name", "الاسم"}, {"title", "العنوان"},
            {"depot_fr", "المطعم"}, {"date_reserve", "التاريخ"},
            {"menu_type", "الوجبة"}, {"message", "الرسالة"},
            {"module", "المقياس"}, {"enseignant", "الأستاذ"},
            {"groupe", "الفوج"}, {"section", "المجموعة"},
            {"libelleLongAr", "الفترة"}, {"libelleLongArNiveau", "المستوى"},
            {"libelleLongArCycle", "الطور"}, {"periodeLibelleAr", "الفترة"},
            {"periodeLibelleLongAr", "الفترة"}, {"niveauLibelleLongAr", "المستوى"},
            {"ofLlFiliereArabe", "الشعبة"}, {"llEtablissementArabe", "الجامعة"},
            {"dateNaissance", "تاريخ الميلاد"}, {"lieuNaissanceArabe", "مكان الميلاد"},
            {"nomArabe", "اللقب"}, {"prenomArabe", "الاسم"},
            {"numeroInscription", "رقم التسجيل"},
            {"llResidanceLatin", "الإقامة"}, {"llDouArabe", "المديرية"},
            {"moyenne", "المعدل"}, {"creditAcquis", "الأرصدة المحصلة"},
            {"coefficient", "المعامل"}, {"note", "العلامة"},
            {"justifie", "مبررة"}, {"justifiee", "مبررة"},
            {"nbHeures", "عدد الساعات"}, {"dureeJours", "المدة"},
            {"dateExpiration", "صالحة إلى"}, {"wilaya", "الولاية"},
            {"commune", "البلدية"}, {"adresse", "العنوان"},
            {"email", "البريد"}, {"telephone", "الهاتف"}, {"phone", "الهاتف"},
            {"created_at", "التاريخ"}, {"date_creation", "التاريخ"},
            {"body", "النص"}, {"description", "الوصف"},
            {"sender", "المرسل"}, {"expediteur", "المرسل"},
    };

    private static String labelFor(String key) {
        for (String[] pair : LABELS) if (pair[0].equals(key)) return pair[1];
        return null;
    }

    private static boolean skipKey(String k) {
        String low = k.toLowerCase(java.util.Locale.US);
        return low.equals("id") || low.endsWith("id") || low.startsWith("id")
                || low.contains("uuid") || low.contains("token")
                || low.contains("code") || low.contains("url")
                || low.contains("image") || low.contains("photo")
                || low.contains("latin") || low.contains("fr")
                || low.equals("accepter_cgu") || low.equals("rang")
                || low.contains("password") || low.contains("secret");
    }

    /**
     * صفوف من أي رد JSON بعناوين عربية فقط: المفتاح بلا عنوان عربي
     * ما يبانش أبدا، والمكرر يسقط، والقيم تتنظف.
     */
    private void jsonRows(LinearLayout list, JSONObject o, boolean[] first) {
        jsonRows(list, o, first, new java.util.HashSet<>());
    }

    private void jsonRows(LinearLayout list, JSONObject o, boolean[] first,
                          java.util.Set<String> seen) {
        JSONArray keys = o.names();
        if (keys == null) return;
        for (int i = 0; i < keys.length(); i++) {
            String k = keys.optString(i);
            Object v = o.opt(k);
            if (v == null || v == JSONObject.NULL || skipKey(k)) continue;
            if (v instanceof JSONObject) { jsonRows(list, (JSONObject) v, first, seen); continue; }
            if (v instanceof JSONArray) continue;
            String label = labelFor(k);
            if (label == null) continue;
            String val = cleanVal(String.valueOf(v));
            if (val.isEmpty() || !seen.add(label + "=" + val)) continue;
            if (!first[0]) divider(list);
            first[0] = false;
            addRow(list, -1, label, val, "", true);
        }
    }

    private View genericBody(String cacheName, String emptyText) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONArray rows = Services.rows(this, cacheName);
        if (rows.length() == 0 || !Services.has(this, cacheName)) {
            emptySmall(col, refreshing ? "جاري الجلب" : emptyText);
            return col;
        }
        for (int i = 0; i < rows.length(); i++) {
            JSONObject o = rows.optJSONObject(i);
            LinearLayout list = whiteCard();
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = Ui.dp(this, 12);
            list.setLayoutParams(lp);
            if (o != null) {
                boolean[] first = {true};
                jsonRows(list, o, first);
                if (first[0]) addRow(list, -1, "لا معطيات معروضة", "", "", true);
            } else {
                String val = cleanVal(String.valueOf(rows.opt(i)));
                addRow(list, -1, val.isEmpty() ? "لا معطيات معروضة" : val, "", "", true);
            }
            col.addView(list);
        }
        return col;
    }

    // ================= الوجبات =================
    private LinearLayout mealCol;
    private String mealDepotId = "";
    private String mealDay = "";
    private final java.util.Set<String> mealSel = new java.util.LinkedHashSet<>();
    private String mealCancelId = "";
    private boolean mealBusy = false;
    private boolean[][] mealDraft = null;
    private boolean mealAutoLoading = false;
    private long mealAutoAt = 0;

    private View mealsBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        mealCol = col;
        // تحديث عند الدخول (المطاعم بكاش ساعة، حجوزاتي دائما حية)،
        // بلا إزعاج عند إعادة البناء بعد كل اختيار.
        long now = System.currentTimeMillis();
        if (!mealBusy && !mealAutoLoading && !refreshing && now - mealAutoAt > 60000) {
            mealAutoAt = now;
            mealAutoLoading = true;
            final LinearLayout mine = col;
            new Thread(() -> {
                Meals.refresh(this);
                runOnUiThread(() -> {
                    mealAutoLoading = false;
                    if (!isFinishing() && mealCol == mine && mine.getParent() != null)
                        mealFill(mine);
                });
            }).start();
        }
        mealFill(col);
        return col;
    }

    /** إعادة ملء نفس العمود: بلا قفز تمرير وبلا وميض شاشة. */
    private void mealRebuild() {
        if (mealCol != null && mealCol.getParent() != null) mealFill(mealCol);
    }

    private void mealFill(LinearLayout col) {
        col.removeAllViews();
        String tomorrow = Meals.datePlus(1);
        java.util.Iterator<String> it = mealSel.iterator();
        while (it.hasNext()) {
            String k = it.next();
            if (k.substring(0, Math.min(10, k.length())).compareTo(tomorrow) < 0) it.remove();
        }
        if (!mealDay.equals(tomorrow) && !mealDay.equals(Meals.datePlus(2))
                && !mealDay.equals(Meals.datePlus(3)))
            mealDay = tomorrow;

        JSONObject res = Services.residence(this);
        String rname = Services.residenceName(res);
        String aff = Services.affectation(res);
        if (!rname.isEmpty() || !aff.isEmpty()) {
            LinearLayout info = whiteCard();
            addRow(info, Icons.BUILDING, "الإقامة", rname.isEmpty() ? "—" : rname, "",
                    aff.isEmpty());
            if (!aff.isEmpty())
                addRow(info, Icons.HOME, "الجناح والغرفة", aff, "", true);
            col.addView(info);
        }

        if (!MealAuto.confirmed(this)) col.addView(mealFirstCard());

        JSONArray depots = Meals.depots(this);
        JSONObject depot = mealPickDepot(depots);
        if (depot != null) {
            // اختيارات لوجبات لا يقدمها هذا المطعم تسقط
            java.util.Iterator<String> sit = mealSel.iterator();
            while (sit.hasNext()) {
                String k = sit.next();
                int meal = Integer.parseInt(k.substring(k.lastIndexOf('|') + 1));
                if (!Meals.serves(depot, meal)) sit.remove();
            }
        }

        section(col, "المطاعم", "");
        if (depots.length() == 0) {
            emptySmall(col, mealLoadingText());
            if (!mealLoading()) col.addView(mealRetryBtn());
        } else {
            LinearLayout list = whiteCard();
            for (int i = 0; i < depots.length(); i++) {
                JSONObject d = depots.optJSONObject(i);
                if (d == null) continue;
                list.addView(mealDepotRow(d));
                if (i < depots.length() - 1) divider(list);
            }
            col.addView(list);
        }

        if (depot != null) {
            section(col, "اليوم", "");
            col.addView(mealDaysRow());
            section(col, "الوجبات", "");
            LinearLayout meals = whiteCard();
            int shown = 0;
            for (int meal = 1; meal <= 3; meal++) {
                if (!Meals.serves(depot, meal)) continue;
                if (shown > 0) divider(meals);
                meals.addView(mealToggleRow(meal));
                shown++;
            }
            if (shown == 0) {
                emptySmall(col, "لا وجبات");
            } else {
                col.addView(meals);
                col.addView(mealReserveBtn(depot));
            }
        }

        mealAutoSection(col, depot);

        section(col, "حجوزاتي", "");
        JSONArray reservations = Meals.reservations(this);
        if (reservations.length() == 0) {
            String err = Meals.lastError(this);
            emptySmall(col, mealLoading() ? "جاري الجلب"
                    : !err.isEmpty() ? "تعذر جلب الحجوزات" : "لا حجوزات");
            if (!mealLoading() && !err.isEmpty() && depots.length() > 0)
                col.addView(mealRetryBtn());
        } else {
            LinearLayout list = whiteCard();
            for (int i = 0; i < reservations.length(); i++) {
                JSONObject o = reservations.optJSONObject(i);
                if (o == null) continue;
                list.addView(mealReservationRow(o));
                if (i < reservations.length() - 1) divider(list);
            }
            col.addView(list);
        }
    }

    private boolean mealLoading() {
        return mealBusy || mealAutoLoading || refreshing;
    }

    private String mealLoadingText() {
        if (mealLoading()) return "جاري الجلب";
        String err = Meals.lastError(this);
        if ("session".equals(err)) return "انتهت جلسة الوجبات، سجل الخروج وادخل من جديد";
        if ("net".equals(err)) return "لا اتصال بخدمة الوجبات، تحقق من الإنترنت وحاول";
        if (!err.isEmpty()) return "تعذر الاتصال بخدمة الوجبات، حاول لاحقا";
        return Meals.connected(this) ? "لا مطاعم منشورة" : "تعذر الاتصال بخدمة الوجبات، حاول لاحقا";
    }

    /** المطعم المختار: المحفوظ، وإلا مطعم الإقامة، وإلا الأول. */
    private JSONObject mealPickDepot(JSONArray depots) {
        if (mealDepotId.isEmpty())
            mealDepotId = getSharedPreferences("upp_meals_ui", MODE_PRIVATE)
                    .getString("depot", "");
        JSONObject first = null, residence = null;
        for (int i = 0; i < depots.length(); i++) {
            JSONObject d = depots.optJSONObject(i);
            if (d == null) continue;
            if (first == null) first = d;
            if (residence == null && Meals.isResidenceDepot(d)) residence = d;
            if (!mealDepotId.isEmpty()
                    && mealDepotId.equals(Store.pick(d, "id"))) return d;
        }
        JSONObject picked = residence != null ? residence : first;
        if (picked != null) mealDepotId = Store.pick(picked, "id");
        return picked;
    }

    private LinearLayout mealDepotRow(JSONObject d) {
        final String id = Store.pick(d, "id");
        boolean selected = id.equals(mealDepotId);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        if (selected) row.setBackground(Ui.card(Ui.BEIGE, 0, 16, this));
        FrameLayout circle = new FrameLayout(this);
        Icons icon = new Icons(this, Icons.FOOD, Ui.INK, 1.8f);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Ui.dp(this, 19), Ui.dp(this, 19));
        ip.gravity = Gravity.CENTER;
        circle.addView(icon, ip);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38));
        cp.setMarginEnd(Ui.dp(this, 12));
        row.addView(circle, cp);
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView title = Ui.text(this, Meals.depotName(d), 14.5f, Ui.bold(this), Ui.INK);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(title);
        StringBuilder served = new StringBuilder();
        String[] shortNames = {"فطور", "غداء", "عشاء"};
        for (int meal = 1; meal <= 3; meal++) {
            if (!Meals.serves(d, meal)) continue;
            if (served.length() > 0) served.append(" · ");
            served.append(shortNames[meal - 1]);
        }
        String latin = Meals.depotLatin(d);
        String meta = served.length() > 0 ? served.toString() : latin;
        if (!meta.isEmpty()) {
            TextView mv = Ui.text(this, meta, 12, Ui.med(this), Ui.MUTED);
            mv.setSingleLine(true);
            mv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mp.topMargin = Ui.dp(this, 2);
            tx.addView(mv, mp);
        }
        row.addView(tx, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (selected || Meals.isResidenceDepot(d)) {
            LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            chp.setMarginStart(Ui.dp(this, 10));
            row.addView(chip(selected ? "مختار" : "مطعم الإقامة", selected), chp);
        }
        row.setOnClickListener(v -> {
            if (mealBusy || id.equals(mealDepotId)) return;
            mealDepotId = id;
            getSharedPreferences("upp_meals_ui", MODE_PRIVATE)
                    .edit().putString("depot", id).apply();
            mealRebuild();
        });
        Ui.press(row);
        return row;
    }

    private LinearLayout mealDaysRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        String[] labels = {"غدًا", "بعد غد", ""};
        for (int i = 1; i <= 3; i++) {
            final String date = Meals.datePlus(i);
            boolean selected = date.equals(mealDay);
            LinearLayout day = new LinearLayout(this);
            day.setOrientation(LinearLayout.VERTICAL);
            day.setGravity(Gravity.CENTER);
            day.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10));
            day.setBackground(selected ? Ui.card(Ui.INK, 0, 18, this)
                    : Ui.card(Ui.CARD, Ui.LINE, 18, this));
            day.setElevation(Ui.dp(this, 1.5f));
            String label = labels[i - 1].isEmpty() ? mealWeekday(date) : labels[i - 1];
            day.addView(Ui.text(this, label, 14, Ui.bold(this),
                    selected ? Ui.ON_INK : Ui.INK));
            TextView small = Ui.text(this, mealDaySmall(date), 11.5f, Ui.med(this),
                    selected ? Ui.MUTED_ON_INK : Ui.MUTED);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            sp.topMargin = Ui.dp(this, 2);
            day.addView(small, sp);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 1) p.setMarginStart(Ui.dp(this, 8));
            day.setOnClickListener(v -> {
                if (mealBusy || date.equals(mealDay)) return;
                mealDay = date;
                mealRebuild();
            });
            Ui.press(day);
            row.addView(day, p);
        }
        return row;
    }

    private LinearLayout mealToggleRow(int meal) {
        final String k = mealDay + "|" + meal;
        boolean selected = mealSel.contains(k);
        boolean reserved = false;
        JSONArray reservations = Meals.reservations(this);
        for (int i = 0; i < reservations.length(); i++) {
            JSONObject o = reservations.optJSONObject(i);
            if (o != null && mealDay.equals(o.optString("date_reserve"))
                    && Meals.reservationMealId(o) == meal) {
                reserved = true;
                break;
            }
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        if (selected) row.setBackground(Ui.card(Ui.BEIGE, 0, 16, this));
        FrameLayout circle = new FrameLayout(this);
        Icons icon = new Icons(this, Icons.FOOD, Ui.INK, 1.8f);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Ui.dp(this, 19), Ui.dp(this, 19));
        ip.gravity = Gravity.CENTER;
        circle.addView(icon, ip);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38));
        cp.setMarginEnd(Ui.dp(this, 12));
        row.addView(circle, cp);
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(Ui.text(this, Meals.mealName(meal), 14.5f, Ui.bold(this), Ui.INK));
        TextView slot = Ui.text(this, Meals.mealSlot(meal), 12, Ui.med(this), Ui.MUTED);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = Ui.dp(this, 2);
        tx.addView(slot, sp);
        row.addView(tx, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chp.setMarginStart(Ui.dp(this, 10));
        row.addView(chip(reserved ? "محجوزة" : selected ? "مختارة" : "اختيار", selected), chp);
        if (!reserved) {
            row.setOnClickListener(v -> {
                if (mealBusy) return;
                if (mealSel.contains(k)) mealSel.remove(k); else mealSel.add(k);
                mealRebuild();
            });
            Ui.press(row);
        }
        return row;
    }

    private TextView mealReserveBtn(JSONObject depot) {
        final String depotId = Store.pick(depot, "id");
        int n = mealSel.size();
        boolean enabled = n > 0 && !mealBusy;
        TextView btn = Ui.text(this,
                mealBusy ? "جاري الحجز" : n == 0 ? "تأكيد الحجز" : "تأكيد الحجز · " + n,
                15, Ui.bold(this), enabled ? Ui.ON_INK : Ui.MUTED);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(Ui.card(enabled ? Ui.INK : Ui.BEIGE, 0, 20, this));
        btn.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = Ui.dp(this, 14);
        btn.setLayoutParams(p);
        if (enabled) {
            btn.setOnClickListener(v -> {
                if (mealBusy || mealSel.isEmpty()) return;
                mealBusy = true;
                mealRebuild();
                final java.util.Set<String> wanted =
                        new java.util.LinkedHashSet<>(mealSel);
                final LinearLayout mine = mealCol;
                new Thread(() -> {
                    Meals.Outcome out = Meals.reserve(this, depotId, wanted);
                    runOnUiThread(() -> {
                        mealBusy = false;
                        mealSel.removeAll(out.confirmedKeys);
                        String msg = out.confirmed == out.wanted && out.wanted > 0
                                ? "تم الحجز"
                                : out.confirmed > 0
                                    ? "تم حجز " + out.confirmed + " من " + out.wanted
                                    : !out.message.isEmpty() ? out.message : "تعذر الحجز";
                        Toast.makeText(this, msg,
                                out.message.isEmpty() ? Toast.LENGTH_SHORT
                                        : Toast.LENGTH_LONG).show();
                        if (!isFinishing() && mealCol == mine
                                && mine.getParent() != null) mealFill(mine);
                    });
                }).start();
            });
            Ui.press(btn);
        }
        return btn;
    }

    private LinearLayout mealReservationRow(JSONObject o) {
        final String id = Store.pick(o, "id");
        final String resDate = o.optString("date_reserve");
        final int resMeal = Meals.reservationMealId(o);
        int meal = Meals.reservationMealId(o);
        String title = meal > 0 ? Meals.mealName(meal)
                : Store.pick(o, "mealtype_fr").isEmpty() ? "وجبة"
                        : Store.pick(o, "mealtype_fr");
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        FrameLayout circle = new FrameLayout(this);
        Icons icon = new Icons(this, Icons.FOOD, Ui.INK, 1.8f);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Ui.dp(this, 19), Ui.dp(this, 19));
        ip.gravity = Gravity.CENTER;
        circle.addView(icon, ip);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38));
        cp.setMarginEnd(Ui.dp(this, 12));
        row.addView(circle, cp);
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView tv = Ui.text(this, title, 14.5f, Ui.bold(this), Ui.INK);
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(tv);
        String meta = mealPrettyDate(o.optString("date_reserve"));
        String depotFr = Store.pick(o, "depot_fr");
        if (!depotFr.isEmpty()) meta = meta.isEmpty() ? depotFr : meta + " · " + depotFr;
        if (!meta.isEmpty()) {
            TextView mv = Ui.text(this, meta, 12, Ui.med(this), Ui.MUTED);
            mv.setSingleLine(true);
            mv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mp.topMargin = Ui.dp(this, 2);
            tx.addView(mv, mp);
        }
        row.addView(tx, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (!id.isEmpty() && Meals.canDelete(o)) {
            if (id.equals(mealCancelId)) {
                row.addView(mealSmallBtn("تراجع", Ui.BEIGE, Ui.INK, v -> {
                    mealCancelId = "";
                    mealRebuild();
                }));
                TextView confirm = mealSmallBtn("تأكيد الإلغاء", Ui.RED, Color.WHITE, v -> {
                    if (mealBusy) return;
                    mealBusy = true;
                    mealCancelId = "";
                    mealRebuild();
                    final LinearLayout mine = mealCol;
                    new Thread(() -> {
                        Meals.Outcome out = Meals.cancel(this, id);
                        if (out.confirmed > 0)
                            MealAuto.noteManualCancel(this, resDate, resMeal);
                        runOnUiThread(() -> {
                            mealBusy = false;
                            String msg = out.confirmed > 0 ? "تم إلغاء الحجز"
                                    : !out.message.isEmpty() ? out.message : "تعذر الإلغاء";
                            Toast.makeText(this, msg,
                                    out.message.isEmpty() ? Toast.LENGTH_SHORT
                                            : Toast.LENGTH_LONG).show();
                            if (!isFinishing() && mealCol == mine
                                    && mine.getParent() != null) mealFill(mine);
                        });
                    }).start();
                });
                LinearLayout.LayoutParams cfp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                cfp.setMarginStart(Ui.dp(this, 8));
                confirm.setLayoutParams(cfp);
                row.addView(confirm);
            } else {
                row.addView(mealSmallBtn("إلغاء", Ui.RED_BG, Ui.RED, v -> {
                    if (mealBusy) return;
                    mealCancelId = id;
                    mealRebuild();
                }));
            }
        }
        return row;
    }

    private TextView mealSmallBtn(String text, int bg, int fg, View.OnClickListener click) {
        TextView b = Ui.text(this, text, 11.5f, Ui.bold(this), fg);
        b.setBackground(Ui.card(bg, 0, 999, this));
        b.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(click);
        Ui.press(b);
        return b;
    }

    /** أول مرة: بيانات واضحة قبل أي حجز، وتسجيل واحد بلا حساب ثانٍ. */
    private LinearLayout mealFirstCard() {
        LinearLayout card = whiteCard();
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14),
                Ui.dp(this, 16), Ui.dp(this, 14));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.topMargin = Ui.dp(this, 14);
        card.setLayoutParams(cp);
        card.addView(Ui.text(this, "وجبات الجامعة داخل بوابة الطالب",
                16, Ui.black(this), Ui.INK));
        TextView body = Ui.text(this,
                "نفس حساب بروغرس، لا تسجيل ثانٍ. اختر المطعم والوجبات "
                        + "والأيام تحت ثم احفظ، ولا حجز قبل الحفظ. "
                        + "أقرب حجز غدًا، واليوم والسابق مرفوضان من الوزارة.",
                13, Ui.med(this), Ui.MUTED);
        body.setLineSpacing(0, 1.35f);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(this, 6);
        card.addView(body, bp);
        String wilaya = Meals.wilaya(this);
        if (!wilaya.isEmpty()) addRow(card, Icons.PIN, "الولاية", wilaya, "", false);
        addRow(card, Icons.CALENDAR, "أقرب حجز",
                mealPrettyDate(Meals.datePlus(1)), "", true);
        return card;
    }

    private boolean[][] mealDraft() {
        if (mealDraft == null) {
            mealDraft = new boolean[8][4];
            for (int dow = 1; dow <= 7; dow++)
                for (int m = 1; m <= 3; m++)
                    mealDraft[dow][m] = MealAuto.wanted(this, dow, m);
        }
        return mealDraft;
    }

    private String mealWhen(long at) {
        if (at <= 0) return "";
        java.util.Date d = new java.util.Date(at);
        String day = new SimpleDateFormat("EEEE", new Locale("ar")).format(d);
        String time = new SimpleDateFormat("HH:mm", Locale.US).format(d);
        return day + " " + time;
    }

    /** قسم الحجز التلقائي: حالة، شبكة أيام×وجبات، حفظ، مفاتيح، تحديث الآن. */
    private void mealAutoSection(LinearLayout col, JSONObject depot) {
        section(col, "الحجز التلقائي", "");
        LinearLayout card = whiteCard();
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 12),
                Ui.dp(this, 16), Ui.dp(this, 14));
        boolean confirmed = MealAuto.confirmed(this);
        boolean enabled = MealAuto.enabled(this);
        boolean paused = MealAuto.paused(this);
        String status = !confirmed ? "بانتظار أول حفظ"
                : paused ? "موقوف — إيقاف الكل"
                : enabled ? "مفعّل" : "متوقف";
        String next = confirmed && enabled && !paused
                ? mealWhen(MealAuto.nextRunAt(this)) : "";
        String last = confirmed ? MealAuto.lastResult(this) : "";
        boolean depotChanged = confirmed && depot != null
                && !Store.pick(depot, "id").equals(MealAuto.depotId(this));
        addRow(card, Icons.FOOD, "الحالة", status, "",
                next.isEmpty() && last.isEmpty() && !depotChanged);
        if (!next.isEmpty())
            addRow(card, Icons.CLOCK, "الجولة القادمة", next, "",
                    last.isEmpty() && !depotChanged);
        if (!last.isEmpty())
            addRow(card, Icons.INFO, "آخر جولة", last, "", !depotChanged);
        if (depotChanged)
            addRow(card, Icons.INFO, "المطعم",
                    "تغيير المطعم يحتاج حفظا تحت", "", true);
        col.addView(card);

        if (depot == null) return;
        // شبكة الأيام × الوجبات كيما اختيار وجبات الجامعة (السبت..الجمعة)
        LinearLayout grid = whiteCard();
        grid.setPadding(Ui.dp(this, 16), Ui.dp(this, 10),
                Ui.dp(this, 16), Ui.dp(this, 10));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        gp.topMargin = Ui.dp(this, 10);
        grid.setLayoutParams(gp);
        String[] shortNames = {"فطور", "غداء", "عشاء"};
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(this, "اليوم", 12.5f, Ui.bold(this), Ui.MUTED),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f));
        for (int m = 1; m <= 3; m++) {
            TextView h = Ui.text(this, shortNames[m - 1], 12.5f,
                    Ui.bold(this), Ui.MUTED);
            h.setGravity(Gravity.CENTER);
            head.addView(h, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        grid.addView(head);
        int[] order = {7, 1, 2, 3, 4, 5, 6};
        String[] names = {"السبت", "الأحد", "الاثنين", "الثلاثاء",
                "الأربعاء", "الخميس", "الجمعة"};
        boolean[][] draft = mealDraft();
        for (int i = 0; i < 7; i++) {
            final int dow = order[i];
            divider(grid);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            row.addView(Ui.text(this, names[i], 14, Ui.bold(this), Ui.INK),
                    new LinearLayout.LayoutParams(0,
                            LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f));
            for (int m = 1; m <= 3; m++) {
                final int meal = m;
                boolean served = Meals.serves(depot, meal);
                boolean on = served && draft[dow][meal];
                TextView cell = Ui.text(this, !served ? "—" : on ? "✓" : "·",
                        15, Ui.bold(this), on ? Ui.ON_INK : Ui.MUTED);
                cell.setGravity(Gravity.CENTER);
                cell.setBackground(Ui.card(on ? Ui.INK : Ui.BEIGE, 0, 999, this));
                cell.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 5));
                cell.setContentDescription(names[i] + " " + shortNames[m - 1]);
                LinearLayout.LayoutParams cellP = new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                cellP.setMarginStart(Ui.dp(this, 6));
                cellP.setMarginEnd(Ui.dp(this, 6));
                if (served) {
                    cell.setOnClickListener(v -> {
                        if (mealBusy) return;
                        draft[dow][meal] = !draft[dow][meal];
                        mealRebuild();
                    });
                    Ui.press(cell);
                }
                row.addView(cell, cellP);
            }
            grid.addView(row);
        }
        col.addView(grid);
        col.addView(mealAutoSaveBtn(depot, confirmed));

        if (!confirmed) return;
        LinearLayout toggles = whiteCard();
        toggles.setPadding(Ui.dp(this, 16), Ui.dp(this, 4),
                Ui.dp(this, 16), Ui.dp(this, 4));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.topMargin = Ui.dp(this, 10);
        toggles.setLayoutParams(tp);
        LinearLayout autoRow = addRow(toggles, Icons.FOOD, "الحجز التلقائي",
                "جولات 07:30 و13:30 و19:30", enabled ? "مفعّل" : "متوقف", false);
        autoRow.setOnClickListener(v -> {
            if (mealBusy) return;
            MealAuto.setEnabled(this, !MealAuto.enabled(this));
            mealRebuild();
        });
        Ui.press(autoRow);
        LinearLayout pauseRow = addRow(toggles, Icons.LOCK, "إيقاف الكل",
                "يوقف الجولات ويبقي الاختيار", paused ? "موقوف" : "يعمل", true);
        pauseRow.setOnClickListener(v -> {
            if (mealBusy) return;
            boolean now = !MealAuto.paused(this);
            MealAuto.setPaused(this, now);
            mealRebuild();
            if (!now) mealAutoRunNow(false);
        });
        Ui.press(pauseRow);
        col.addView(toggles);
        if (enabled && !paused) col.addView(mealAutoNowBtn());
    }

    private TextView mealAutoSaveBtn(JSONObject depot, boolean confirmed) {
        final String depotId = Store.pick(depot, "id");
        TextView btn = Ui.text(this, mealBusy ? "جاري الحجز"
                        : confirmed ? "حفظ الاختيار" : "حفظ وبدء الحجز التلقائي",
                15, Ui.bold(this), Ui.ON_INK);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(Ui.card(Ui.INK, 0, 20, this));
        btn.setPadding(Ui.dp(this, 16), Ui.dp(this, 14),
                Ui.dp(this, 16), Ui.dp(this, 14));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = Ui.dp(this, 12);
        btn.setLayoutParams(p);
        btn.setOnClickListener(v -> {
            if (mealBusy) return;
            boolean[][] draft = mealDraft();
            // وجبات لا يقدمها المطعم تسقط من الحفظ
            boolean[][] wanted = new boolean[8][4];
            for (int dow = 1; dow <= 7; dow++)
                for (int m = 1; m <= 3; m++)
                    wanted[dow][m] = draft[dow][m] && Meals.serves(depot, m);
            if (!MealAuto.save(this, depotId, wanted)) {
                Toast.makeText(this, "تعذر الحفظ", Toast.LENGTH_SHORT).show();
                return;
            }
            mealDraft = wanted;
            getSharedPreferences("upp_meals_ui", MODE_PRIVATE)
                    .edit().putString("depot", depotId).apply();
            Toast.makeText(this, "حفظ الاختيار", Toast.LENGTH_SHORT).show();
            mealAutoRunNow(true);
        });
        Ui.press(btn);
        return btn;
    }

    private TextView mealAutoNowBtn() {
        TextView btn = Ui.text(this, mealBusy ? "جاري الحجز" : "تحديث الحجز الآن",
                15, Ui.bold(this), Ui.INK);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(Ui.card(Ui.BEIGE, 0, 20, this));
        btn.setPadding(Ui.dp(this, 16), Ui.dp(this, 14),
                Ui.dp(this, 16), Ui.dp(this, 14));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = Ui.dp(this, 12);
        btn.setLayoutParams(p);
        btn.setOnClickListener(v -> {
            if (!mealBusy) mealAutoRunNow(true);
        });
        Ui.press(btn);
        return btn;
    }

    /** جولة فورية بعد حفظ/تحديث/إلغاء إيقاف، والنتيجة تظهر في القسم. */
    private void mealAutoRunNow(boolean manualUpdate) {
        if (mealBusy) return;
        mealBusy = true;
        mealRebuild();
        final LinearLayout mine = mealCol;
        new Thread(() -> {
            MealAuto.Result out = MealAuto.run(this, manualUpdate);
            runOnUiThread(() -> {
                mealBusy = false;
                Toast.makeText(this, out.message, Toast.LENGTH_LONG).show();
                if (!isFinishing() && mealCol == mine
                        && mine.getParent() != null) mealFill(mine);
            });
        }).start();
    }

    private TextView mealRetryBtn() {
        TextView btn = Ui.text(this, "إعادة المحاولة", 14, Ui.bold(this), Ui.ON_INK);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(Ui.card(Ui.INK, 0, 20, this));
        btn.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = Ui.dp(this, 10);
        btn.setLayoutParams(p);
        btn.setOnClickListener(v -> {
            if (mealBusy || mealAutoLoading) return;
            mealBusy = true;
            mealAutoAt = System.currentTimeMillis();
            mealRebuild();
            final LinearLayout mine = mealCol;
            new Thread(() -> {
                Meals.refreshForce(this);
                runOnUiThread(() -> {
                    mealBusy = false;
                    if (!isFinishing() && mealCol == mine
                            && mine.getParent() != null) mealFill(mine);
                });
            }).start();
        });
        Ui.press(btn);
        return btn;
    }

    private java.util.Date mealParseDate(String date) {
        try {
            return new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date);
        } catch (Exception e) {
            return null;
        }
    }

    private String mealPrettyDate(String date) {
        java.util.Date d = date == null ? null : mealParseDate(date);
        if (d == null) return date == null ? "" : date;
        return new SimpleDateFormat("EEEE، d MMMM", new Locale("ar")).format(d);
    }

    private String mealWeekday(String date) {
        java.util.Date d = mealParseDate(date);
        return d == null ? date
                : new SimpleDateFormat("EEEE", new Locale("ar")).format(d);
    }

    private String mealDaySmall(String date) {
        java.util.Date d = mealParseDate(date);
        return d == null ? date
                : new SimpleDateFormat("EEE d MMM", new Locale("ar")).format(d);
    }

    private View transportBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        section(col, "طلب النقل الجامعي", "");
        String tStatus = Services.transportStatus(this);
        if (!tStatus.isEmpty()) {
            LinearLayout st = whiteCard();
            addRow(st, Icons.BUS, "حالة الطلب", "", tStatus, true);
            col.addView(st);
        }
        col.addView(genericBody("transportReq", "لا يوجد طلب نقل مسجل"));
        section(col, "بطاقة SETRAM", "");
        col.addView(genericBody("setram", "لا توجد معطيات بطاقة"));
        String setramQr = Store.pick(Services.obj(this, "setram"),
                "qrCodeCardSetram", "qr", "qrCode", "codeQr", "codeQR", "qrValue",
                "valeurQR", "numeroCarte", "code");
        if (!setramQr.isEmpty()) {
            LinearLayout qrCard = whiteCard();
            ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            iv.setMaxHeight(Ui.dp(this, 160));
            qrCard.addView(iv);
            col.addView(qrCard);
            new Thread(() -> {
                byte[] b = Net.qrBytes(setramQr, 140);
                Bitmap bmp = b == null ? null
                        : BitmapFactory.decodeByteArray(b, 0, b.length);
                runOnUiThread(() -> { if (!isFinishing() && bmp != null) iv.setImageBitmap(bmp); });
            }).start();
        }
        section(col, "بحث خط", "");
        EditText busInput = new EditText(this);
        busInput.setHint("بحث");
        busInput.setTextColor(Ui.INK);
        busInput.setTypeface(Ui.bold(this));
        busInput.setSingleLine(true);
        busInput.setBackground(Ui.card(Ui.CARD, Ui.LINE, 18, this));
        busInput.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        col.addView(busInput);
        LinearLayout busSend = whiteCard();
        LinearLayout.LayoutParams bsp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bsp.topMargin = Ui.dp(this, 10);
        busSend.setLayoutParams(bsp);
        addRow(busSend, Icons.SEARCH, "بحث", "", "", true).setOnClickListener(v -> {
            String q = busInput.getText().toString().trim();
            if (q.length() < 2) return;
            Toast.makeText(this, "جاري البحث", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                JSONArray found = Campus.busSearch(q);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    LinearLayout body = new LinearLayout(this);
                    body.setOrientation(LinearLayout.VERTICAL);
                    if (found.length() == 0) {
                        emptySmall(body, "لا نتائج");
                    } else {
                        LinearLayout l2 = whiteCard();
                        for (int i = 0; i < found.length(); i++) {
                            JSONObject o = found.optJSONObject(i);
                            if (o == null) continue;
                            String from = Store.pick(o, "start_ar", "start_fr");
                            String to = Store.pick(o, "end_ar", "end_fr");
                            addRow(l2, Icons.BUS, Store.pick(o, "name_ar", "name_fr"),
                                    from.isEmpty() ? to : from + " ← " + to, "",
                                    i == found.length() - 1);
                        }
                        body.addView(l2);
                    }
                    subScreen("نتائج البحث", body);
                });
            }).start();
        });
        col.addView(busSend);
        section(col, "خطوط قريبة، قالمة", "");
        JSONArray lines = Campus.busNearby(this);
        if (lines.length() == 0) {
            emptySmall(col, refreshing ? "جاري الجلب" : "لا خطوط منشورة");
        } else {
            LinearLayout list = whiteCard();
            for (int i = 0; i < Math.min(lines.length(), 15); i++) {
                JSONObject o = lines.optJSONObject(i);
                if (o == null) continue;
                String name = Store.pick(o, "name_ar", "name_fr");
                String from = Store.pick(o, "start_ar", "start_fr");
                String to = Store.pick(o, "end_ar", "end_fr");
                String meta = from.isEmpty() ? to : (to.isEmpty() ? from : from + " ← " + to);
                if (!o.optString("agency_name").isEmpty())
                    meta = (meta.isEmpty() ? "" : meta + " · ") + o.optString("agency_name");
                final String lineId = Store.pick(o, "id");
                LinearLayout row = addRow(list, Icons.BUS,
                        name.isEmpty() ? "خط" : name, meta, "",
                        i == Math.min(lines.length(), 15) - 1);
                if (!lineId.isEmpty()) row.setOnClickListener(v -> {
                    Toast.makeText(this, "جاري الجلب", Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        JSONArray starts = Campus.busStarts(lineId);
                        runOnUiThread(() -> {
                            if (isFinishing()) return;
                            LinearLayout body = new LinearLayout(this);
                            body.setOrientation(LinearLayout.VERTICAL);
                            if (starts.length() == 0) {
                                emptySmall(body, "لا انطلاقات منشورة");
                            } else {
                                LinearLayout l2 = whiteCard();
                                for (int j = 0; j < Math.min(starts.length(), 20); j++) {
                                    JSONObject d = starts.optJSONObject(j);
                                    if (d == null) continue;
                                    String t = Store.pick(d, "time");
                                    String st = Store.pick(d, "status_ar", "status");
                                    JSONArray stops = d.optJSONArray("stops");
                                    String meta2 = d.optString("bus");
                                    if (stops != null && stops.length() > 0)
                                        meta2 = (meta2.isEmpty() ? "" : meta2 + " · ")
                                                + stops.length() + " محطة";
                                    addRow(l2, Icons.CLOCK, t.isEmpty() ? "انطلاقة" : t,
                                            meta2, st, j == Math.min(starts.length(), 20) - 1);
                                }
                                body.addView(l2);
                            }
                            subScreen("الانطلاقات", body);
                        });
                    }).start();
                });
            }
            col.addView(list);
        }
        return col;
    }

    // ================= جامعتي: تنظيم الأصلي بهوية الوجبات =================
    // بطاقة تخصص + 4 بطاقات + جدول اليوم زمني + وصول سريع بأقسام،
    // كيما لقطات محمد من بوابة الطالب، بلا جريدة كلام وبلا مفاتيح خام.

    private LinearLayout statCard(int icon, String value, String cap) {
        // شكل جامعتي قبل 0.8.2: بطاقة عمودية، أيقونة فوق، قيمة، عنوان
        LinearLayout card = whiteCard();
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        card.addView(beigeTile(icon, 40, 20));
        TextView v = Ui.text(this, value, 19, Ui.black(this), Ui.INK);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vp.topMargin = Ui.dp(this, 10);
        card.addView(v, vp);
        TextView c = Ui.text(this, cap, 12, Ui.bold(this), Ui.FAINT);
        c.setSingleLine(true);
        c.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.topMargin = Ui.dp(this, 2);
        card.addView(c, cp);
        return card;
    }

    private void grid2(LinearLayout col, View a, View b, int topDp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pa = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        pa.setMarginEnd(Ui.dp(this, 6));
        LinearLayout.LayoutParams pb = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        pb.setMarginStart(Ui.dp(this, 6));
        row.addView(a, pa);
        row.addView(b, pb);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.topMargin = Ui.dp(this, topDp);
        col.addView(row, rp);
    }

    private void capLabel(LinearLayout col, String text) {
        TextView t = Ui.text(this, text, 12.5f, Ui.bold(this), Ui.FAINT);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = Ui.dp(this, 20);
        p.bottomMargin = Ui.dp(this, 8);
        p.setMarginStart(Ui.dp(this, 4));
        col.addView(t, p);
    }

    private FrameLayout beigeTile(int icon, int sizeDp, int iconDp) {
        FrameLayout tile = new FrameLayout(this);
        Icons ic = new Icons(this, icon, Ui.INK, 1.9f);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(
                Ui.dp(this, iconDp), Ui.dp(this, iconDp));
        ip.gravity = Gravity.CENTER;
        tile.addView(ic, ip);
        tile.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(this, sizeDp), Ui.dp(this, sizeDp)));
        return tile;
    }

    /** بطاقة وصول سريع عريضة كيما رزنامتي/الأخبار في الأصلي. */
    private LinearLayout qaWide(int icon, String title, String sub) {
        LinearLayout card = whiteCard();
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        FrameLayout tile = beigeTile(icon, 44, 22);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44));
        tp.setMarginEnd(Ui.dp(this, 14));
        card.addView(tile, tp);
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(Ui.text(this, title, 16.5f, Ui.black(this), Ui.INK));
        if (sub != null && !sub.isEmpty())
            tx.addView(Ui.text(this, sub, 12, Ui.bold(this), Ui.FAINT));
        card.addView(tx, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Icons chev = new Icons(this, Icons.CHEV, Ui.FAINT, 1.9f);
        card.addView(chev, new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)));
        Ui.press(card);
        return card;
    }

    private LinearLayout qaTile(int icon, String title, String badge) {
        LinearLayout card = whiteCard();
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        FrameLayout tile = beigeTile(icon, 40, 20);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        tp.setMarginEnd(Ui.dp(this, 12));
        card.addView(tile, tp);
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(Ui.text(this, title, 15.5f, Ui.black(this), Ui.INK));
        if (badge != null && !badge.isEmpty()) {
            TextView b = Ui.text(this, badge, 11.5f, Ui.black(this), Ui.RED);
            b.setBackground(Ui.card(Ui.RED_BG, 0, 999, this));
            b.setPadding(Ui.dp(this, 9), Ui.dp(this, 1), Ui.dp(this, 9), Ui.dp(this, 1));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            bp.topMargin = Ui.dp(this, 3);
            tx.addView(b, bp);
        }
        card.addView(tx);
        Ui.press(card);
        return card;
    }

    /** حصص بخط زمني: نقطة وخط عمودي وبطاقة لكل حصة، كيما جدول اليوم في الأصلي. */
    private View timelineCard(List<Schedule.Seance> list, boolean range) {
        LinearLayout card = whiteCard();
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 14));
        if (list.isEmpty()) {
            TextView t = Ui.text(this, refreshing ? "جاري الجلب" : "لا حصص هذا اليوم",
                    13.5f, Ui.bold(this), Ui.MUTED);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 6));
            card.addView(t);
            return card;
        }
        for (int i = 0; i < list.size(); i++) {
            Schedule.Seance s = list.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            // عمود النقطة والخط
            LinearLayout rail = new LinearLayout(this);
            rail.setOrientation(LinearLayout.VERTICAL);
            rail.setGravity(Gravity.CENTER_HORIZONTAL);
            View dot = new View(this);
            android.graphics.drawable.GradientDrawable dg =
                    new android.graphics.drawable.GradientDrawable();
            dg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            dg.setColor(Ui.CARD);
            dg.setStroke(Ui.dp(this, 2.5f), Ui.EDGE_SOFT);
            dot.setBackground(dg);
            LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(Ui.dp(this, 11), Ui.dp(this, 11));
            dp.topMargin = Ui.dp(this, 26);
            rail.addView(dot, dp);
            if (i < list.size() - 1) {
                View line = new View(this);
                line.setBackgroundColor(Ui.LINE);
                rail.addView(line, new LinearLayout.LayoutParams(Ui.dp(this, 2), 0, 1f));
            }
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    Ui.dp(this, 18), LinearLayout.LayoutParams.MATCH_PARENT);
            rp.setMarginEnd(Ui.dp(this, 8));
            row.addView(rail, rp);
            // بطاقة الحصة
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(Ui.card(Ui.SOFT, Ui.LINE, 18, this));
            box.setPadding(Ui.dp(this, 16), Ui.dp(this, 11), Ui.dp(this, 16), Ui.dp(this, 11));
            String time = range && !s.end.isEmpty() ? s.time + " – " + s.end : s.time;
            if (!time.isEmpty())
                box.addView(Ui.text(this, time, 12.5f, Ui.bold(this), Ui.MUTED));
            String name = s.module.isEmpty() ? "حصة" : s.module;
            if (!s.type.isEmpty()) name = name + " · " + s.type;
            box.addView(Ui.text(this, name, 15.5f, Ui.black(this), Ui.INK));
            StringBuilder meta = new StringBuilder();
            if (!s.salle.isEmpty()) meta.append(s.salle);
            if (!s.prof.isEmpty()) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(s.prof);
            }
            if (meta.length() > 0)
                box.addView(Ui.text(this, meta.toString(), 12.5f, Ui.med(this), Ui.FAINT));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            bp.topMargin = Ui.dp(this, 12);
            row.addView(box, bp);
            card.addView(row);
        }
        return card;
    }

    /** قسم PMS واحد في شاشة فرعية نظيفة، بلا مفاتيح خام. */
    private View pmsSectionBody(String endpoint, String emptyText) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONArray rows = Campus.pmsRows(this, endpoint);
        if (rows.length() == 0) {
            emptySmall(col, refreshing ? "جاري الجلب" : emptyText);
            return col;
        }
        boolean anyRow = false;
        for (int i = 0; i < Math.min(rows.length(), 30); i++) {
            JSONObject o = rows.optJSONObject(i);
            if (o == null) continue;
            LinearLayout card = whiteCard();
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            cp.topMargin = Ui.dp(this, 10);
            card.setLayoutParams(cp);
            boolean[] first = {true};
            jsonRows(card, o, first);
            if (!first[0]) { col.addView(card); anyRow = true; }
        }
        if (!anyRow) emptySmall(col, emptyText);
        return col;
    }


    // ===== أقسام جامعتي بعروض مخصصة: ردود PMS كائنات متداخلة =====
    // (غيابات {total_*,modules[]}، امتحانات {regular,replacements,debts}،
    // قاعات {rooms,horaires,matrix}، مشرف {tutor,history}...) والمحلل
    // العام كان يسقط المصفوفات والمفاتيح غير المعنونة فتبان فارغة.
    private static int pmsNum(JSONObject o, String k) {
        try { return (int) Double.parseDouble(Store.pick(o, k)); }
        catch (Exception e) { return 0; }
    }

    private static String absTypeAr(String t) {
        switch (t == null ? "" : t.trim().toLowerCase(Locale.ROOT)) {
            case "cours": return "محاضرة";
            case "td": return "أعمال موجهة";
            case "tp": return "أعمال تطبيقية";
            default: return "";
        }
    }

    private View pmsAbsencesBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONObject d = Campus.pmsObj(this, "get_student_absences");
        JSONArray mods = d.optJSONArray("modules");
        int tot = pmsNum(d, "total_all"), just = pmsNum(d, "total_justified"),
                unjust = pmsNum(d, "total_unjustified");
        if (mods == null || mods.length() == 0) {
            emptySmall(col, refreshing ? "جاري الجلب"
                    : tot > 0 ? "المجموع " + tot + " · مبررة " + just
                            + " · غير مبررة " + unjust
                    : "لا غيابات مسجلة");
            return col;
        }
        LinearLayout head = whiteCard();
        addRow(head, Icons.CLOCK, "المجموع " + tot,
                "مبررة " + just + " · غير مبررة " + unjust, "", true);
        col.addView(head);
        for (int i = 0; i < mods.length(); i++) {
            JSONObject m = mods.optJSONObject(i);
            if (m == null) continue;
            String name = Store.pick(m, "module_name_ar", "module_name", "name");
            if (name.isEmpty()) continue;
            int t = pmsNum(m, "total"), ju = pmsNum(m, "justified");
            int un = Math.max(0, t - ju), thr = pmsNum(m, "max_unjustified");
            String state = thr > 0 && un >= thr ? "تجاوز العتبة " + un + "/" + thr
                    : thr > 0 && un == thr - 1 ? "على بعد غياب واحد " + un + "/" + thr
                    : un + " غير مبررة" + (thr > 0 ? " / " + thr : "");
            LinearLayout card = whiteCard();
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            cp.topMargin = Ui.dp(this, 12);
            card.setLayoutParams(cp);
            String meta = "محاضرة " + pmsNum(m, "abs_cours")
                    + " · أعمال موجهة " + pmsNum(m, "abs_td")
                    + " · أعمال تطبيقية " + pmsNum(m, "abs_tp")
                    + " · المجموع " + t + " · مبررة " + ju;
            String sem = Store.pick(m, "semester", "semestre");
            if (!sem.isEmpty()) meta = "سداسي " + sem + " · " + meta;
            addRow(card, Icons.BOOK, name, meta, state, false);
            JSONArray det = m.optJSONArray("details");
            if (det != null) for (int j = 0; j < det.length(); j++) {
                JSONObject x = det.optJSONObject(j);
                if (x == null) continue;
                boolean jst = pmsNum(x, "is_justified") == 1;
                String date = cleanVal(Store.pick(x, "date"));
                String type = absTypeAr(Store.pick(x, "type"));
                addRow(card, Icons.CLOCK, date.isEmpty() ? "غياب" : date,
                        type, jst ? "مبررة" : "غير مبررة", j == det.length() - 1);
            }
            col.addView(card);
        }
        return col;
    }

    private View pmsExamsBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONObject d = Campus.pmsObj(this, "get_student_exams");
        String[][] secs = {{"regular", "الدورة العادية"},
                {"replacements", "الاستدراك"}, {"debts", "الديون"}};
        boolean any = false;
        for (String[] sec : secs) {
            JSONArray arr = d.optJSONArray(sec[0]);
            if (arr == null || arr.length() == 0) continue;
            any = true;
            section(col, sec[1], arr.length() + " امتحان");
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.optJSONObject(i);
                if (x == null) continue;
                // الاسم في الرسمي mod_name_ar، والأصلي كان يقرأ module_name
                // برك فتضيع الأسماء؛ نقرأ كل المفاتيح ونمسح أي مفتاح اسم عربي
                String name = Store.pick(x, "mod_name_ar", "module_name_ar",
                        "nameAr", "matiere_ar", "libelle_ar", "mod_name",
                        "module_name", "name", "matiere", "libelle",
                        "nom_module", "module");
                if (name.isEmpty()) {
                    java.util.Iterator<String> it = x.keys();
                    while (it.hasNext() && name.isEmpty()) {
                        String k = it.next();
                        String lk = k.toLowerCase(Locale.ROOT);
                        if (lk.contains("name") || lk.contains("libelle")
                                || lk.contains("matiere") || lk.contains("module")
                                || lk.contains("mod_")) {
                            String v = Store.pick(x, k);
                            if (!v.isEmpty() && !v.matches("[0-9]+")) name = v;
                        }
                    }
                }
                StringBuilder meta = new StringBuilder();
                String date = cleanVal(Store.pick(x, "exam_date", "date",
                        "scheduled_date"));
                if (!date.isEmpty()) meta.append(date);
                String heure = Store.pick(x, "heure", "time", "exam_time");
                if (!heure.isEmpty()) {
                    if (meta.length() > 0) meta.append(" · ");
                    meta.append("الساعة ").append(heure);
                }
                String salle = Store.pick(x, "salle", "nom_salle", "room");
                if (!salle.isEmpty()) {
                    if (meta.length() > 0) meta.append(" · ");
                    meta.append("قاعة ").append(salle);
                }
                String type = Store.pick(x, "type", "exam_type", "nature");
                if (!type.isEmpty() && type.matches(".*[\u0600-\u06FF].*")) {
                    if (meta.length() > 0) meta.append(" · ");
                    meta.append(type);
                }
                String badgeText = "";
                try {
                    java.time.LocalDate ed = java.time.LocalDate.parse(
                            date.substring(0, 10));
                    long days = java.time.temporal.ChronoUnit.DAYS.between(
                            java.time.LocalDate.now(), ed);
                    badgeText = days < 0 ? "انتهى" : days == 0 ? "اليوم"
                            : days == 1 ? "غدا" : "بعد " + days + " يوم";
                } catch (Exception ignored) {}
                itemCard(col, Icons.FILE, name.isEmpty() ? "امتحان" : name,
                        meta.toString(),
                        badgeText.isEmpty() ? null : chip(badgeText,
                                badgeText.equals("اليوم") || badgeText.equals("غدا")));
            }
        }
        if (!any) emptySmall(col, refreshing ? "جاري الجلب" : "لا امتحانات مبرمجة حاليا");
        return col;
    }

    private View pmsNewsBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONObject n = Campus.pmsObj(this, "get_news");
        JSONObject a = Campus.pmsObj(this, "get_announcements");
        java.util.List<JSONObject> items = new ArrayList<>();
        for (JSONArray arr : new JSONArray[]{n.optJSONArray("notices"),
                a.optJSONArray("notices"), a.optJSONArray("dept_notices")})
            if (arr != null) for (int i = 0; i < arr.length(); i++)
                if (arr.optJSONObject(i) != null) items.add(arr.optJSONObject(i));
        if (items.isEmpty()) {
            emptySmall(col, refreshing ? "جاري الجلب" : "لا أخبار منشورة");
            return col;
        }
        int shown = 0;
        for (JSONObject t : items) {
            if (shown >= 30) break;
            String title = Store.pick(t, "title", "sujet", "subject");
            String body = cleanVal(Store.pick(t, "content", "description", "body"));
            if (title.isEmpty()) title = body.length() > 80 ? body.substring(0, 80) : body;
            if (title.isEmpty()) continue;
            String meta = body.equals(title) ? "" : body;
            String date = cleanVal(Store.pick(t, "sDate", "date", "created_at"));
            if (!date.isEmpty()) meta = meta.isEmpty() ? date : meta + " · " + date;
            String src = Store.pick(t, "sender", "type", "category");
            itemCard(col, Icons.FILE, title, meta,
                    src.isEmpty() || !src.matches(".*[\u0600-\u06FF].*")
                            ? null : chip(src, false));
            shown++;
        }
        if (shown == 0) emptySmall(col, "لا أخبار منشورة");
        return col;
    }

    private View pmsRoomsBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONObject d = Campus.pmsObj(this, "get_occupancy_data");
        JSONArray rooms = d.optJSONArray("rooms");
        JSONArray slots = d.optJSONArray("horaires");
        JSONArray matrix = d.optJSONArray("matrix");
        if (rooms == null || rooms.length() == 0) {
            emptySmall(col, refreshing ? "جاري الجلب" : "لا معطيات قاعات");
            return col;
        }
        java.util.Map<String, String> slotName = new java.util.HashMap<>();
        if (slots != null) for (int i = 0; i < slots.length(); i++) {
            JSONObject h = slots.optJSONObject(i);
            if (h != null) slotName.put(Store.pick(h, "id"),
                    Store.pick(h, "heure", "name"));
        }
        java.util.Map<String, java.util.List<String>> busy =
                new java.util.HashMap<>();
        if (matrix != null) for (int i = 0; i < matrix.length(); i++) {
            JSONObject x = matrix.optJSONObject(i);
            if (x == null) continue;
            String rid = Store.pick(x, "salle_id");
            String when = slotName.get(Store.pick(x, "horaire_id"));
            String what = Store.pick(x, "mod_name_ar", "mod_name");
            busy.computeIfAbsent(rid, k -> new ArrayList<>())
                    .add((when == null || when.isEmpty() ? "" : when + " ")
                            + what);
        }
        section(col, "القاعات", rooms.length() + " قاعة");
        for (int i = 0; i < rooms.length(); i++) {
            JSONObject r = rooms.optJSONObject(i);
            if (r == null) continue;
            String name = Store.pick(r, "nom_salle", "name");
            java.util.List<String> b = busy.get(Store.pick(r, "id"));
            String meta = b == null || b.isEmpty() ? "حرة كل اليوم"
                    : "مشغولة: " + String.join(" · ", b);
            itemCard(col, Icons.BUILDING, name.isEmpty() ? "قاعة" : name, meta,
                    chip(b == null || b.isEmpty() ? "حرة" : "مشغولة",
                            b != null && !b.isEmpty()));
        }
        return col;
    }

    private View pmsTutorBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONObject t = Campus.pmsObj(this, "get_tutoring");
        JSONObject tu = t.optJSONObject("tutor");
        String name = tu == null ? "" : Store.pick(tu, "tutorNameAr", "tutorName");
        LinearLayout card = whiteCard();
        addRow(card, Icons.USER, name.isEmpty() ? "لا مشرف معين" : name,
                name.isEmpty() ? "" : "أستاذك الوصي", "", true);
        col.addView(card);
        JSONArray hist = t.optJSONArray("history");
        if (hist != null && hist.length() > 0) {
            section(col, "السجل", "");
            LinearLayout list = whiteCard();
            for (int i = 0; i < hist.length(); i++) {
                JSONObject h = hist.optJSONObject(i);
                if (h == null) continue;
                String title = Store.pick(h, "title", "subject", "titre");
                if (!title.isEmpty())
                    addRow(list, Icons.FILE, title,
                            cleanVal(Store.pick(h, "date", "created_at")), "",
                            i == hist.length() - 1);
            }
            col.addView(list);
        }
        return col;
    }

    private View pmsStageBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONObject s = Campus.pmsObj(this, "get_student_stage");
        LinearLayout head = whiteCard();
        addRow(head, Icons.WALLET, "التربص", "",
                s.optBoolean("is_open") ? "الترشح مفتوح" : "الترشح مغلق حاليا", true);
        col.addView(head);
        Object data = s.opt("data");
        JSONArray arr = data instanceof JSONArray ? (JSONArray) data
                : data instanceof JSONObject ? new JSONArray().put(data)
                : new JSONArray();
        if (arr.length() > 0) {
            LinearLayout list = whiteCard();
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(this, 12);
            list.setLayoutParams(lp);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.optJSONObject(i);
                if (x == null) continue;
                String title = Store.pick(x, "company_name", "theme", "subject");
                String meta = cleanVal(Store.pick(x, "start_date", "date"));
                addRow(list, Icons.WALLET, title.isEmpty() ? "تربص" : title, meta,
                        cleanVal(Store.pick(x, "status")), i == arr.length() - 1);
            }
            col.addView(list);
        }
        return col;
    }

    private View pmsDefenseBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONObject d = Campus.pmsObj(this, "get_student_defense");
        if (!d.optBoolean("has_defense")) {
            emptySmall(col, refreshing ? "جاري الجلب"
                    : "لا مناقشة مبرمجة — تظهر هنا اللجنة والقاعة فور برمجتها");
            return col;
        }
        LinearLayout card = whiteCard();
        String date = cleanVal(Store.pick(d, "scheduled_date", "meeting_date", "date"));
        String lieu = Store.pick(d, "lieu", "salle");
        addRow(card, Icons.BOOK, "المناقشة",
                (date + (lieu.isEmpty() ? "" : " · " + lieu)).trim(), "", false);
        String[][] roles = {{"president", "الرئيس"}, {"supervisor", "المشرف"},
                {"co_supervisor", "المشرف المساعد"}, {"examiners", "الممتحنون"},
                {"ext_examiners", "أعضاء خارجيون"}};
        for (String[] role : roles) {
            Object v = d.opt(role[0]);
            String who = "";
            if (v instanceof JSONArray) {
                java.util.List<String> names = new ArrayList<>();
                JSONArray a = (JSONArray) v;
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    String nm = o != null ? Store.pick(o, "name", "nameAr")
                            : a.optString(i).trim();
                    if (!nm.isEmpty()) names.add(nm);
                }
                who = String.join("، ", names);
            } else if (v instanceof JSONObject) {
                who = Store.pick((JSONObject) v, "name", "nameAr");
            } else if (v != null && v != JSONObject.NULL) {
                who = String.valueOf(v).trim();
            }
            if (!who.isEmpty() && !"null".equals(who))
                addRow(card, Icons.USER, role[1], who, "", false);
        }
        col.addView(card);
        return col;
    }

    private View pmsProfileBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONObject p = Campus.pmsObj(this, "api_student_profile");
        JSONObject data = p.optJSONObject("data");
        if (data != null) p = data;
        String name = Store.pick(p, "NomAr", "Nom", "nameAr", "name");
        String group = (Store.pick(p, "section") + " / "
                + Store.pick(p, "Groupe", "group")).trim();
        kvCard(col, new String[][]{
                {"الاسم", name},
                {"رقم التسجيل", Store.pick(p, "Matricule", "matricule")},
                {"التسجيل", Store.pick(p, "Inscription")},
                {"البكالوريا", Store.pick(p, "Bac")},
                {"تاريخ الميلاد", cleanVal(Store.pick(p, "date_naiss", "dateNaissance"))},
                {"الهاتف", Store.pick(p, "Tel", "phone", "telephone")},
                {"البريد", Store.pick(p, "email")},
                {"الدفعة / الفوج", group.equals("/") ? "" : group},
                {"التخصص", Store.pick(p, "specialtyNameAr", "specialite")},
                {"المستوى", Store.pick(p, "lvlYearStr", "niveau")},
        });
        return col;
    }

    private View modulesBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONArray mods = Campus.pmsRows(this, "get_student_modules");
        if (mods.length() == 0) {
            emptySmall(col, refreshing ? "جاري الجلب" : "لا مقاييس");
            return col;
        }
        int shown = 0;
        for (int i = 0; i < mods.length(); i++) {
            JSONObject m = mods.optJSONObject(i);
            if (m == null) continue;
            String mid = Store.pick(m, "id", "module_id");
            String name = Store.pick(m, "nameAr", "name");
            if (name.isEmpty()) continue;
            shown++;
            LinearLayout row = itemCard(col, Icons.BOOK, name,
                    mid.isEmpty() ? "" : "عرض المنهاج", null);
            if (!mid.isEmpty()) row.setOnClickListener(v -> {
                Toast.makeText(this, "جاري الجلب", Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    JSONObject syl = Campus.pmsSyllabus(this, mid);
                    runOnUiThread(() -> {
                        if (isFinishing()) return;
                        LinearLayout body = new LinearLayout(this);
                        body.setOrientation(LinearLayout.VERTICAL);
                        if (syl.length() == 0) {
                            emptySmall(body, "لا منهاج منشور");
                        } else {
                            LinearLayout l2 = whiteCard();
                            boolean[] first = {true};
                            jsonRows(l2, syl, first);
                            if (first[0]) addRow(l2, -1, "لا معطيات", "", "", true);
                            body.addView(l2);
                        }
                        subScreen(name, body);
                    });
                }).start();
            });
        }
        if (shown == 0) emptySmall(col, "لا مقاييس");
        return col;
    }

    private View campusBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        // فصل صارم: جامعتي من PMS فقط، صفر بروغرس (تصحيح محمد)
        JSONObject dash = Campus.pmsObj(this, "get_dashboard_data");
        JSONObject prof = Campus.pmsObj(this, "api_student_profile");
        JSONObject profData = prof.optJSONObject("data");
        if (profData != null) prof = profData;
        if (!Campus.pmsLinked(this)) {
            col.setTag("pmsLogin");
            col.addView(pmsLoginBody());
            return col;
        }
        boolean linked = true;
        String pmsErr = Campus.pmsError(this);
        if (!pmsErr.isEmpty()) {
            TextView errBar = Ui.text(this, pmsErr, 13, Ui.bold(this), Ui.RED);
            errBar.setGravity(Gravity.CENTER);
            errBar.setBackground(Ui.card(Ui.RED_BG, 0, 16, this));
            errBar.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                    Ui.dp(this, 14), Ui.dp(this, 10));
            LinearLayout.LayoutParams ebp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            ebp.bottomMargin = Ui.dp(this, 12);
            col.addView(errBar, ebp);
        }

        // بطاقة التخصص السوداء
        String filiere = Store.pick(dash, "specialtyNameAr", "specialtyNameFr");
        LinearLayout spec = new LinearLayout(this);
        spec.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable sg =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                        new int[]{Color.rgb(43, 42, 41), Color.rgb(11, 11, 10)});
        sg.setCornerRadius(Ui.dp(this, 24));
        spec.setBackground(sg);
        spec.setElevation(Ui.dp(this, 6));
        spec.setPadding(Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 18));
        spec.addView(Ui.text(this, "تخصصك", 12.5f, Ui.bold(this), Color.rgb(207, 203, 194)));
        LinearLayout specRow = new LinearLayout(this);
        specRow.setOrientation(LinearLayout.HORIZONTAL);
        specRow.setGravity(Gravity.CENTER_VERTICAL);
        Icons cap = new Icons(this, Icons.BOOK, Color.WHITE, 1.9f);
        LinearLayout.LayoutParams capP = new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32));
        capP.setMarginEnd(Ui.dp(this, 12));
        specRow.addView(cap, capP);
        specRow.addView(Ui.text(this,
                filiere.isEmpty() ? "جامعة 8 ماي 1945 — قالمة" : filiere,
                23, Ui.black(this), Color.WHITE));
        LinearLayout.LayoutParams srp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        srp.topMargin = Ui.dp(this, 4);
        spec.addView(specRow, srp);
        if (!filiere.isEmpty()) {
            TextView sub = Ui.text(this, "جامعة 8 ماي 1945 — قالمة", 12.5f, Ui.med(this),
                    Color.rgb(185, 180, 168));
            LinearLayout.LayoutParams subP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            subP.topMargin = Ui.dp(this, 6);
            spec.addView(sub, subP);
        }
        LinearLayout.LayoutParams specP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        specP.topMargin = linked || refreshing ? 0 : Ui.dp(this, 14);
        col.addView(spec, specP);

        // 4 بطاقات: دفعة/فوج، غيابات، مستوى، أستاذ وصي
        String sec = Store.pick(dash, "section");
        if (sec.isEmpty()) sec = Store.pick(prof, "section");
        String grp = Store.pick(dash, "group");
        if (grp.isEmpty()) grp = Store.pick(prof, "Groupe");
        String group = sec.isEmpty() && grp.isEmpty() ? ""
                : "دفعة " + (sec.isEmpty() ? "—" : sec)
                + " / فوج " + (grp.isEmpty() ? "—" : grp);
        String absTxt = Store.pick(dash, "totalAbsences");
        int abs = absTxt.matches("\\d+") ? Integer.parseInt(absTxt)
                : pmsNum(Campus.pmsObj(this, "get_student_absences"), "total_all");
        String levelNum = Store.pick(dash, "lvlYearStr").replaceAll("[^0-9]", "");
        String tutor = Store.pick(dash, "tutorNameAr", "tutorName");
        if (tutor.isEmpty()) {
            JSONArray tut = Campus.pmsRows(this, "get_tutoring");
            if (tut.length() > 0 && tut.optJSONObject(0) != null)
                tutor = Store.pick(tut.optJSONObject(0), "tutorNameAr", "tutorName",
                        "teacherName", "enseignant", "nameAr", "name", "tuteur");
        }
        grid2(col,
                statCard(Icons.USER, group.isEmpty() ? "—" : group, "الدفعة / الفوج"),
                statCard(Icons.CLOCK, String.valueOf(abs), "إجمالي الغيابات"), 12);
        grid2(col,
                statCard(Icons.LAYERS, levelNum.isEmpty() ? "—" : levelNum, "المستوى"),
                statCard(Icons.PEN, tutor.isEmpty() ? "غير معين" : tutor, "أستاذي الوصي"), 12);

        // جدول اليوم بخط زمني
        section(col, "جدول اليوم", "");
        col.addView(timelineCard(Campus.pmsToday(this), false));

        // وصول سريع
        capLabel(col, "وصول سريع");
        LinearLayout sched = qaWide(Icons.CALENDAR, "رزنامتي", "الشبكة الأسبوعية");
        sched.setOnClickListener(v -> subScreen("رزنامتي", scheduleBody()));
        col.addView(sched);
        LinearLayout mods = qaTile(Icons.BOOK, "موديولاتي", "");
        mods.setOnClickListener(v -> subScreen("موديولاتي", modulesBody()));
        LinearLayout exams = qaTile(Icons.FILE, "امتحاناتي", "");
        exams.setOnClickListener(v -> subScreen("امتحاناتي",
                pmsExamsBody()));
        grid2(col, mods, exams, 12);
        LinearLayout news = qaWide(Icons.FILE, "الأخبار", "أخبار الجامعة والإدارة");
        news.setOnClickListener(v -> subScreen("الأخبار",
                pmsNewsBody()));
        LinearLayout.LayoutParams newsP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        newsP.topMargin = Ui.dp(this, 12);
        col.addView(news, newsP);

        capLabel(col, "الخدمات · النتائج الدراسية");
        LinearLayout absRow = qaWide(Icons.CLOCK, "غياباتي", "");
        absRow.setOnClickListener(v -> subScreen("غياباتي",
                pmsAbsencesBody()));
        col.addView(absRow);

        capLabel(col, "الحياة الجامعية");
        LinearLayout rooms = qaWide(Icons.BUILDING, "القاعات", "");
        rooms.setOnClickListener(v -> subScreen("القاعات",
                pmsRoomsBody()));
        col.addView(rooms);

        capLabel(col, "الملف الجامعي");
        LinearLayout sup = qaTile(Icons.USER, "المشرف", "");
        sup.setOnClickListener(v -> subScreen("المشرف",
                pmsTutorBody()));
        LinearLayout stage = qaTile(Icons.WALLET, "التربص", "");
        stage.setOnClickListener(v -> subScreen("التربص",
                pmsStageBody()));
        grid2(col, sup, stage, 0);
        LinearLayout def = qaTile(Icons.BOOK, "المناقشة", "");
        def.setOnClickListener(v -> subScreen("المناقشة",
                pmsDefenseBody()));
        int nc = notifCount();
        LinearLayout notif = qaTile(Icons.BELL, "تنبيهاتي", nc > 0 ? String.valueOf(nc) : "");
        notif.setOnClickListener(v -> {
            notifTab = 1;
            subScreen("تنبيهاتي", notificationsBody());
        });
        grid2(col, def, notif, 12);
        LinearLayout mine = qaWide(Icons.CARD, "ملفي", "");
        mine.setOnClickListener(v -> subScreen("ملفي",
                pmsProfileBody()));
        LinearLayout.LayoutParams mineP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mineP.topMargin = Ui.dp(this, 12);
        col.addView(mine, mineP);

        LinearLayout pmsOut = qaWide(Icons.LOGOUT, "تسجيل الخروج من PMS", "");
        LinearLayout.LayoutParams outP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        outP.topMargin = Ui.dp(this, 18);
        pmsOut.setOnClickListener(v -> {
            Campus.pmsLogout(this);
            subScreen("PMS", campusBody());
        });
        col.addView(pmsOut, outP);

        return col;
    }

    /**
     * واجهة دخول PMS كيما اللوكال المعتمد 2026-12-29 وكيما دخول
     * بوابة الطالب: موجة سوداء وبيج، شعار، PMS، أهلا بعودتك،
     * حقول منحنية بلا placeholders، عين صغيرة، وملاحظة قالمة أسفل.
     * الزر يبين حالة الربط والخطأ يظهر أحمر، بلا صمت.
     */
    private View pmsLoginBody() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        // الموجة كاملة العرض: الشاشة الفرعية بلا حشو جانبي لهذه الشاشة
        // (وسم pmsLogin في showSub)، فلا هوامش سالبة تقصها مربعة.

        FrameLayout waveBox = new FrameLayout(this);
        WaveView wave = new WaveView(this);
        waveBox.addView(wave, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        LogoView logo = new LogoView(this);
        logo.setDarkTile(false);
        logo.setElevation(Ui.dp(this, 8));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Ui.dp(this, 64), Ui.dp(this, 64));
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.topMargin = Ui.dp(this, 18);
        lp.setMarginStart(Ui.dp(this, 28));
        waveBox.addView(logo, lp);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView pmsTitle = Ui.text(this, "PMS", 30, Ui.black(this), Color.WHITE);
        pmsTitle.setTextDirection(View.TEXT_DIRECTION_LTR);
        pmsTitle.setGravity(Gravity.RIGHT);
        pmsTitle.setTextAlignment(View.TEXT_ALIGNMENT_TEXT_END);
        titles.setGravity(Gravity.START);
        titles.addView(pmsTitle, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView welcome = Ui.text(this, "أهلاً بعودتك", 13.5f, Ui.med(this),
                Color.rgb(199, 194, 180));
        welcome.setGravity(Gravity.RIGHT);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        wp.topMargin = Ui.dp(this, 4);
        titles.addView(welcome, wp);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        tp.gravity = Gravity.TOP | Gravity.START;
        tp.topMargin = Ui.dp(this, 94);
        tp.setMarginStart(Ui.dp(this, 28));
        tp.setMarginEnd(Ui.dp(this, 28));
        waveBox.addView(titles, tp);
        root.addView(waveBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 268)));
        wave.start();

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(Ui.dp(this, 26), Ui.dp(this, 10),
                Ui.dp(this, 26), Ui.dp(this, 18));
        root.addView(form);

        String[] vault = Session.readVault(this);
        form.addView(loginLabel("رقم التسجيل"));
        EditText user = loginInput(InputType.TYPE_CLASS_NUMBER);
        user.setId(View.generateViewId());
        user.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
        user.setImeActionLabel("التالي",
                android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
        if (vault != null) user.setText(Campus.pmsUsername(vault[0]));
        form.addView(loginCard(user));

        TextView passLabel = loginLabel("كلمة السر");
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Ui.dp(this, 15);
        passLabel.setLayoutParams(plp);
        form.addView(passLabel);
        EditText pass = loginInput(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pass.setId(View.generateViewId());
        pass.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        pass.setImeActionLabel("دخول",
                android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        pass.setTransformationMethod(
                android.text.method.PasswordTransformationMethod.getInstance());
        user.setNextFocusDownId(pass.getId());
        user.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_NEXT) {
                pass.requestFocus();
                return true;
            }
            return false;
        });
        LinearLayout passCard = loginCard(pass);
        Icons eye = new Icons(this, Icons.EYE_OFF, Ui.MUTED, 1.6f);
        eye.setContentDescription("إظهار كلمة السر");
        LinearLayout.LayoutParams eyeP = new LinearLayout.LayoutParams(
                Ui.dp(this, 27), Ui.dp(this, 27));
        eyeP.setMarginStart(Ui.dp(this, 2));
        passCard.addView(eye, eyeP);
        Ui.press(eye);
        final boolean[] shown = {false};
        eye.setOnClickListener(v -> {
            shown[0] = !shown[0];
            int sel = pass.getSelectionStart();
            pass.setTransformationMethod(shown[0]
                    ? android.text.method.HideReturnsTransformationMethod.getInstance()
                    : android.text.method.PasswordTransformationMethod.getInstance());
            if (sel >= 0) pass.setSelection(Math.min(sel, pass.length()));
            eye.setKind(shown[0] ? Icons.EYE : Icons.EYE_OFF);
            eye.setContentDescription(shown[0] ? "إخفاء كلمة السر" : "إظهار كلمة السر");
        });
        form.addView(passCard);

        TextView error = Ui.text(this, Campus.pmsError(this), 13.5f,
                Ui.bold(this), Ui.RED);
        error.setVisibility(error.getText().length() == 0
                ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams errP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        errP.topMargin = Ui.dp(this, 14);
        form.addView(error, errP);

        TextView btn = Ui.text(this, "ربط PMS", 15.5f, Ui.bold(this), Ui.ON_INK);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(Ui.card(Ui.INK, 0, 18, this));
        btn.setElevation(Ui.dp(this, 6));
        Ui.press(btn);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 54));
        bp.topMargin = Ui.dp(this, 20);
        form.addView(btn, bp);
        btn.setOnClickListener(v -> {
            String u = user.getText().toString().trim();
            String pw = pass.getText().toString();
            if (u.isEmpty() || pw.isEmpty()) {
                error.setText("أدخل رقم التسجيل وكلمة سر PMS");
                error.setVisibility(View.VISIBLE);
                return;
            }
            btn.setText("جاري الربط…");
            btn.setEnabled(false);
            btn.setAlpha(0.55f);
            error.setVisibility(View.GONE);
            new Thread(() -> {
                boolean ok = Campus.pmsLink(this, u, pw);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    if (ok && Campus.pmsLinked(this)) {
                        Toast.makeText(this, "تم ربط PMS", Toast.LENGTH_SHORT).show();
                        replaceTop("PMS", campusBody());
                    } else {
                        btn.setText("ربط PMS");
                        btn.setEnabled(true);
                        btn.setAlpha(1f);
                        String e = Campus.pmsError(this);
                        error.setText(e.isEmpty()
                                ? "فشل الربط: تأكد من الرقم وكلمة السر" : e);
                        error.setVisibility(View.VISIBLE);
                    }
                });
            }).start();
        });
        pass.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                btn.performClick();
                return true;
            }
            return false;
        });

        TextView note = Ui.text(this, "قسم PMS خاص بطلبة جامعة قالمة فقط",
                12.5f, Ui.med(this), Ui.MUTED);
        note.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        np.topMargin = Ui.dp(this, 18);
        form.addView(note, np);
        return root;
    }

    private TextView loginLabel(String s) {
        TextView t = Ui.text(this, s, 13.5f, Ui.bold(this), Ui.MUTED);
        t.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), Ui.dp(this, 7));
        return t;
    }

    private EditText loginInput(int type) {
        EditText e = new EditText(this);
        e.setInputType(type);
        e.setTypeface(Ui.med(this));
        e.setTextSize(15.5f);
        e.setTextColor(Ui.INK);
        e.setBackground(null);
        e.setSingleLine(true);
        e.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        e.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        return e;
    }

    private LinearLayout loginCard(EditText input) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        c.setBackground(Ui.card(Ui.CARD, Ui.LINE, 18, this));
        c.setElevation(Ui.dp(this, 2));
        c.addView(input, new LinearLayout.LayoutParams(0, Ui.dp(this, 56), 1f));
        return c;
    }

    private void rssSection(LinearLayout col, String title, String cacheName) {
        String rss = Store.cached(this, cacheName);
        if (rss == null || !rss.contains("<item>")) return;
        section(col, title, "");
        LinearLayout list = whiteCard();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<item>([\\s\\S]*?)</item>").matcher(rss);
        java.util.List<String[]> items = new ArrayList<>();
        while (m.find() && items.size() < 15) {
            String block = m.group(1);
            java.util.regex.Matcher tm = java.util.regex.Pattern
                    .compile("<title>(?:<!\\[CDATA\\[)?([\\s\\S]*?)(?:\\]\\]>)?</title>")
                    .matcher(block);
            java.util.regex.Matcher lm = java.util.regex.Pattern
                    .compile("<link>(?:<!\\[CDATA\\[)?([\\s\\S]*?)(?:\\]\\]>)?</link>")
                    .matcher(block);
            String itemTitle = tm.find() ? tm.group(1).trim() : "";
            String link = lm.find() ? lm.group(1).trim() : "";
            if (!itemTitle.isEmpty()) items.add(new String[]{itemTitle, link});
        }
        int n = 0;
        for (String[] item : items) {
            n++;
            LinearLayout row = addRow(list, Icons.BELL, item[0], "", "",
                    n == items.size());
            if (item[1].startsWith("http"))
                row.setOnClickListener(v -> openUrl(item[1]));
        }
        if (items.isEmpty()) addRow(list, -1, "لا إعلانات", "", "", true);
        col.addView(list);
    }

    private void openUrl(String url) {
        try {
            if (url == null || !url.startsWith("https://"))
                throw new IllegalArgumentException("scheme");
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "تعذر فتح الرابط", Toast.LENGTH_SHORT).show();
        }
    }

    /** طلب اعتراض: نوع النقطة + رقم المادة + السبب (كما sec-profile recours). */
    private View recoursBody() {
        return recoursBodyState("exam", 1);
    }

    private View recoursBodyState(final String kind, final int motif) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout list = whiteCard();
        addRow(list, Icons.FILE, "نوع النقطة", "",
                "exam".equals(kind) ? "امتحان" : "تقييم مستمر", false)
                .setOnClickListener(v -> subScreen("طلب اعتراض",
                        recoursBodyState("exam".equals(kind) ? "cc" : "exam", motif)));
        addRow(list, Icons.PEN, "سبب الاعتراض", "",
                motif == 1 ? "عدم ظهور النقطة" : "خطأ في الرصد", true)
                .setOnClickListener(v -> subScreen("طلب اعتراض",
                        recoursBodyState(kind, motif == 1 ? 2 : 1)));
        col.addView(list);
        section(col, "رقم المادة", "");
        EditText input = new EditText(this);
        input.setHint("MC ID");
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setTextColor(Ui.INK);
        input.setTypeface(Ui.bold(this));
        input.setBackground(Ui.card(Ui.CARD, Ui.LINE, 18, this));
        input.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        col.addView(input);
        LinearLayout send = whiteCard();
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = Ui.dp(this, 14);
        send.setLayoutParams(sp);
        addRow(send, Icons.CHECK, "إرسال الطلب", "", "", true)
                .setOnClickListener(v -> {
                    long mcId;
                    try { mcId = Long.parseLong(input.getText().toString().trim()); }
                    catch (Exception e) { mcId = 0; }
                    if (mcId <= 0) {
                        Toast.makeText(this, "أدخل رقم المادة", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Toast.makeText(this, "جاري الإرسال", Toast.LENGTH_SHORT).show();
                    final long id = mcId;
                    new Thread(() -> {
                        Net.Result r = Services.recours(this, kind, id, motif);
                        runOnUiThread(() -> {
                            if (isFinishing()) return;
                            Toast.makeText(this, r != null && r.code >= 200 && r.code < 300
                                    ? "تم إرسال طلب الاعتراض" : "تعذر إرسال الطلب",
                                    Toast.LENGTH_SHORT).show();
                        });
                    }).start();
                });
        col.addView(send);
        return col;
    }

    /** تجديد الإقامة: عرض الإقامة الحالية وزر إرسال (كما sec-profile onRenew). */
    private View renewBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONObject res = Services.residence(this);
        LinearLayout list = whiteCard();
        String name = Services.residenceName(res);
        addRow(list, Icons.BUILDING, "الإقامة", name.isEmpty() ? "لا يوجد سكن مرتبط" : name,
                "", false);
        String aff = Services.affectation(res);
        addRow(list, Icons.HOME, "الجناح والغرفة", aff, "", true);
        col.addView(list);
        LinearLayout send = whiteCard();
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = Ui.dp(this, 14);
        send.setLayoutParams(sp);
        addRow(send, Icons.CHECK, "إرسال طلب التجديد", "", "", true)
                .setOnClickListener(v -> {
                    Toast.makeText(this, "جاري الإرسال", Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        Net.Result r = Services.renewResidenceResult(this);
                        runOnUiThread(() -> {
                            if (isFinishing()) return;
                            Toast.makeText(this, r != null && r.code >= 200 && r.code < 300
                                    ? "تم إرسال طلب التجديد" : "تعذر إرسال الطلب",
                                    Toast.LENGTH_SHORT).show();
                        });
                    }).start();
                });
        col.addView(send);
        return col;
    }

    // ================= الإشعارات =================
    // سبب الخام الفرنسي (لقطة محمد 2026-12-29): PMS يرسل إشعارات
    // امتحانات آلية عنوانها في titleAr نفسه اسم مقياس فرنسي ونصها
    // contenu_json = "Salle: H2.6 (normal)"، والعرض القديم كان يطبع
    // الحقول كما هي بلا ترجمة ولا تصنيف ولا مقروء/حذف. الرسمي يصنف
    // ويعرض بالعربي. دروك: تصنيف وترجمة مقياس وجملة عربية مفهومة.
    private int notifTab = 0;

    /** الإشعارات بتبويبين منفصلين بلا خلط: بوابة الطالب / PMS. */
    private View notificationsBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        fillNotifications(col, true);
        return col;
    }

    /** إشعارات PMS وحدها بلا تبويبات (قسم المسؤول). */
    private View pmsNotificationsBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        fillNotifications(col, false);
        return col;
    }

    private java.util.Set<String> notifLocalSet(String key) {
        return new java.util.HashSet<>(getSharedPreferences("upp_notify",
                MODE_PRIVATE).getStringSet(key, new java.util.HashSet<>()));
    }

    private void notifLocalSave(String key, java.util.Set<String> set) {
        getSharedPreferences("upp_notify", MODE_PRIVATE).edit()
                .putStringSet(key, set).apply();
    }

    private static String notifId(JSONObject o) {
        String id = Store.pick(o, "id", "id_notif", "notification_id");
        if (!id.isEmpty()) return id;
        return Store.pick(o, "titleAr", "titre", "title") + "|"
                + Store.pick(o, "created_at", "date", "date_creation");
    }

    private void fillNotifications(LinearLayout col, boolean tabbed) {
        col.removeAllViews();
        if (tabbed) {
            // تبويبان كيما النقاط: كشف النقاط / التقويم
            LinearLayout tabs = new LinearLayout(this);
            tabs.setOrientation(LinearLayout.HORIZONTAL);
            tabs.setBackground(Ui.card(Ui.BEIGE, 0, 999, this));
            tabs.setPadding(Ui.dp(this, 4), Ui.dp(this, 4),
                    Ui.dp(this, 4), Ui.dp(this, 4));
            if (notifTab > 1) notifTab = 0;
            String[] tabNames = {"بوابة الطالب", "PMS"};
            for (int t = 0; t < tabNames.length; t++) {
                final int tab = t;
                TextView tv = chip(tabNames[t], notifTab == t);
                tv.setPadding(Ui.dp(this, 8), Ui.dp(this, 8),
                        Ui.dp(this, 8), Ui.dp(this, 8));
                tv.setOnClickListener(v -> {
                    notifTab = tab;
                    fillNotifications(col, true);
                });
                tabs.addView(tv, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            }
            LinearLayout.LayoutParams tabsP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            tabsP.topMargin = Ui.dp(this, 12);
            col.addView(tabs, tabsP);
        }
        if (!tabbed || notifTab == 1) fillPmsNotifications(col, tabbed);
        else fillPortalNotifications(col);
    }

    /** شريط إجراءات تبويب: تعليم الكل كمقروءة + حذف الكل. */
    private LinearLayout notifActions(Runnable readAll, Runnable delAll) {
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        TextView ra = chip("تعليم الكل كمقروءة", true);
        ra.setOnClickListener(v -> readAll.run());
        actions.addView(ra);
        TextView da = chip("حذف الكل", false);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        dp.setMarginStart(Ui.dp(this, 8));
        da.setOnClickListener(v -> delAll.run());
        actions.addView(da, dp);
        return actions;
    }

    private static String portalNotifId(JSONObject o) {
        long id = o.optLong("id");
        if (id > 0) return "srv-" + id;
        return o.optString("title") + "|" + o.optLong("ts");
    }

    /** تبويب بوابة الطالب: إشعارات الخادم وحدها، مقروء/حذف محليان. */
    private void fillPortalNotifications(LinearLayout col) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        col.addView(box);
        section(box, "إشعارات بوابة الطالب", "");
        emptySmall(box, "جاري الجلب");
        Stats.fetchNotifications(this, (r, err) -> {
            if (box.getParent() == null) return;
            JSONArray all = r == null ? null : r.optJSONArray("notifications");
            box.removeAllViews();
            if (err != null || all == null) {
                section(box, "إشعارات بوابة الطالب", "");
                emptySmall(box, "لا إشعارات");
                return;
            }
            Notify.scanServer(this, all);
            Notify.clearServerUnseen(this);
            final java.util.Set<String> read = notifLocalSet("read_portal_notifs_");
            final java.util.Set<String> deleted =
                    notifLocalSet("deleted_portal_notifs_");
            // أول جلب: الموجود كان يظهر مقروءا قبل الفصل، يبقى مقروءا
            if (!getSharedPreferences("upp_notify", MODE_PRIVATE)
                    .getBoolean("portal_seeded", false)) {
                for (int i = 0; i < all.length(); i++) {
                    JSONObject o = all.optJSONObject(i);
                    if (o != null) read.add(portalNotifId(o));
                }
                notifLocalSave("read_portal_notifs_", read);
                getSharedPreferences("upp_notify", MODE_PRIVATE).edit()
                        .putBoolean("portal_seeded", true).apply();
            }
            final java.util.List<JSONObject> rows = new ArrayList<>();
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.optJSONObject(i);
                if (o != null && !deleted.contains(portalNotifId(o))) rows.add(o);
            }
            rows.sort((a, b) -> Long.compare(b.optLong("ts"), a.optLong("ts")));
            final java.util.Set<String> unreadIds = new java.util.HashSet<>();
            for (JSONObject o : rows)
                if (!read.contains(portalNotifId(o))) unreadIds.add(portalNotifId(o));
            notifLocalSave("portal_unread_", unreadIds);
            section(box, "إشعارات بوابة الطالب",
                    rows.isEmpty() ? "" : unreadIds.isEmpty()
                            ? "الكل مقروء" : unreadIds.size() + " غير مقروء");
            if (rows.isEmpty()) {
                emptySmall(box, "لا إشعارات");
                return;
            }
            box.addView(notifActions(
                    () -> {
                        for (JSONObject o : rows) read.add(portalNotifId(o));
                        notifLocalSave("read_portal_notifs_", read);
                        notifLocalSave("portal_unread_", new java.util.HashSet<>());
                        fillNotifications(col, true);
                    },
                    () -> {
                        for (JSONObject o : rows) deleted.add(portalNotifId(o));
                        notifLocalSave("deleted_portal_notifs_", deleted);
                        notifLocalSave("portal_unread_", new java.util.HashSet<>());
                        fillNotifications(col, true);
                    }));
            for (JSONObject o : rows) {
                String id = portalNotifId(o);
                boolean isRead = read.contains(id);
                String when = new SimpleDateFormat("yyyy-MM-dd HH:mm",
                        Locale.US).format(new java.util.Date(o.optLong("ts") * 1000L));
                box.addView(notifCard("إعلان",
                        o.optString("title").isEmpty() ? "إشعار" : o.optString("title"),
                        "بوابة الطالب", o.optString("body"), when, isRead,
                        () -> {
                            read.add(id);
                            notifLocalSave("read_portal_notifs_", read);
                            unreadIds.remove(id);
                            notifLocalSave("portal_unread_", unreadIds);
                            fillNotifications(col, true);
                        },
                        () -> {
                            deleted.add(id);
                            notifLocalSave("deleted_portal_notifs_", deleted);
                            unreadIds.remove(id);
                            notifLocalSave("portal_unread_", unreadIds);
                            fillNotifications(col, true);
                        }));
            }
        });
    }

    /** تبويب PMS: إشعارات PMS وحدها، بالعربي مصنفة كيما 0.9.18. */
    private void fillPmsNotifications(LinearLayout col, boolean tabbed) {
        JSONArray notifs = Campus.pmsRows(this, "get_all_notifications");
        final java.util.Set<String> read = notifLocalSet("read_notifs_");
        final java.util.Set<String> deleted = notifLocalSet("deleted_notifs_");
        final java.util.List<JSONObject> rows = new ArrayList<>();
        for (int i = 0; i < notifs.length(); i++) {
            JSONObject o = notifs.optJSONObject(i);
            if (o != null && !deleted.contains(notifId(o))) rows.add(o);
        }
        rows.sort((a, b) -> Store.pick(b, "created_at", "date", "date_creation")
                .compareTo(Store.pick(a, "created_at", "date", "date_creation")));
        int unread = 0;
        for (JSONObject o : rows) if (!notifRead(o, read)) unread++;
        section(col, "إشعارات PMS",
                rows.isEmpty() ? "" : unread > 0 ? unread + " غير مقروء" : "الكل مقروء");
        if (rows.isEmpty()) {
            emptySmall(col, refreshing ? "جاري الجلب" : "لا إشعارات");
            return;
        }
        col.addView(notifActions(
                () -> {
                    for (JSONObject o : rows) read.add(notifId(o));
                    notifLocalSave("read_notifs_", read);
                    new Thread(() -> Campus.pmsNotificationAction(
                            this, "read_all", null)).start();
                    fillNotifications(col, tabbed);
                },
                () -> {
                    for (JSONObject o : rows) deleted.add(notifId(o));
                    notifLocalSave("deleted_notifs_", deleted);
                    for (JSONObject o : rows) {
                        String id = Store.pick(o, "id", "id_notif", "notification_id");
                        if (!id.isEmpty()) new Thread(() ->
                                Campus.pmsNotificationAction(this, "delete", id)).start();
                    }
                    fillNotifications(col, tabbed);
                }));
        java.util.Map<String, String> frAr = frArMap();
        for (JSONObject o : rows) {
            String[] n = notifText(o, frAr);
            boolean isRead = notifRead(o, read);
            String id = notifId(o);
            col.addView(notifCard(n[0], n[1], n[2], n[3], n[4], isRead,
                    () -> {
                        read.add(id);
                        notifLocalSave("read_notifs_", read);
                        String nid = Store.pick(o, "id", "id_notif", "notification_id");
                        if (!nid.isEmpty()) new Thread(() ->
                                Campus.pmsNotificationAction(this, "read_single", nid)).start();
                        fillNotifications(col, tabbed);
                    },
                    () -> {
                        deleted.add(id);
                        notifLocalSave("deleted_notifs_", deleted);
                        String nid = Store.pick(o, "id", "id_notif", "notification_id");
                        if (!nid.isEmpty()) new Thread(() ->
                                Campus.pmsNotificationAction(this, "delete", nid)).start();
                        fillNotifications(col, tabbed);
                    }));
        }
    }

    private static boolean notifRead(JSONObject o, java.util.Set<String> read) {
        if (read.contains(notifId(o))) return true;
        String v = Store.pick(o, "is_read", "read", "lu", "isRead", "seen")
                .trim().toLowerCase(Locale.ROOT);
        return v.equals("1") || v.equals("true") || v.equals("oui");
    }

    /** [تصنيف، عنوان، مرسل، نص، تاريخ] بالعربي، بلا فرنسي خام. */
    private String[] notifText(JSONObject o, java.util.Map<String, String> frAr) {
        String titleRaw = Store.pick(o, "titleAr", "titre", "title", "sujet", "objet");
        String bodyRaw = cleanVal(Store.pick(o, "contenu_json", "content", "message",
                "contenu", "texte", "description", "body"));
        String sender = Store.pick(o, "senderAr", "sender");
        if (!hasArabic(sender)) sender = sender.isEmpty() ? "الإدارة" : "الإدارة";
        String date = cleanVal(Store.pick(o, "created_at", "date",
                "date_creation", "dateEnvoi"));
        if (date.length() > 16) date = date.substring(0, 16);
        String cat = Store.pick(o, "category", "type", "typeAr", "categorie")
                .toLowerCase(Locale.ROOT);
        String all = (titleRaw + " " + bodyRaw + " " + cat).toLowerCase(Locale.ROOT);
        boolean exam = all.contains("salle") || cat.contains("exam")
                || all.contains("examen") || bodyRaw.matches("(?is).*\\bH\\d+\\.\\d+.*");
        boolean absence = all.contains("غياب") || all.contains("absence");
        String kind = absence ? "تنبيه غياب" : exam ? "إشعار امتحان"
                : (cat.contains("annonce") || cat.contains("إعلان")) ? "إعلان" : "إشعار";
        String title = hasArabic(titleRaw) ? titleRaw
                : arName("", titleRaw, frAr);
        if (!hasArabic(title)) title = exam ? "موعد امتحان" : "إشعار من الإدارة";
        String body = bodyRaw;
        java.util.regex.Matcher room = java.util.regex.Pattern
                .compile("(?i)salle\\s*:\\s*([A-Za-z0-9.\\-]+)(\\s*\\(normal\\))?")
                .matcher(body);
        if (exam && room.find()) {
            String when = date;
            String day = when.length() >= 10 ? when.substring(0, 10) : when;
            String time = when.length() >= 16 ? when.substring(11, 16) : "";
            body = "امتحان " + title + " يوم " + day
                    + (time.isEmpty() ? "" : " على الساعة " + time)
                    + " في القاعة " + room.group(1) + ".";
        } else if (!hasArabic(body)) {
            body = body.replaceAll("(?i)salle\\s*:", "القاعة ")
                    .replaceAll("(?i)\\(normal\\)", "").trim();
            if (!hasArabic(body) && body.matches(".*[A-Za-z]{4,}.*"))
                body = "وصل إشعار جديد من " + sender + ".";
        }
        if (body.isEmpty()) body = "وصل إشعار جديد من " + sender + ".";
        return new String[]{kind, title, sender, body, date};
    }

    private View notifCard(String kind, String title, String sender, String body,
                           String date, boolean isRead,
                           Runnable onRead, Runnable onDelete) {
        LinearLayout card = whiteCard();
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(this, title, 15.5f, Ui.bold(this), Ui.INK),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(chip(kind, !isRead));
        card.addView(head);
        if (sender != null && !sender.isEmpty()) {
            TextView sv = Ui.text(this, sender, 12, Ui.bold(this), Ui.MUTED);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            sp.topMargin = Ui.dp(this, 3);
            card.addView(sv, sp);
        }
        if (body != null && !body.isEmpty()) {
            TextView bv = Ui.text(this, body, 13.5f, Ui.med(this), Ui.INK);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            bp.topMargin = Ui.dp(this, 7);
            card.addView(bv, bp);
        }
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fp.topMargin = Ui.dp(this, 10);
        foot.addView(Ui.text(this, isRead ? "مقروء" : "غير مقروء", 12,
                        Ui.bold(this), isRead ? Ui.MUTED : Ui.INK),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (date != null && !date.isEmpty())
            foot.addView(Ui.text(this, date, 12, Ui.med(this), Ui.MUTED));
        if (onDelete != null) {
            TextView del = chip("حذف", false);
            LinearLayout.LayoutParams delp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            delp.setMarginStart(Ui.dp(this, 8));
            del.setOnClickListener(v -> onDelete.run());
            foot.addView(del, delp);
        }
        card.addView(foot, fp);
        if (onRead != null && !isRead) {
            card.setOnClickListener(v -> onRead.run());
            Ui.press(card);
        }
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.topMargin = Ui.dp(this, 10);
        card.setLayoutParams(cp);
        return card;
    }

    // ================= قسم المسؤول =================
    // لوحة التحكم نفسها معاد ترتيبها بتصميم مسؤول وجبات الجامعة:
    // رأس أسود، بطاقات أرقام، تبويبات نظرة عامة/الإشعارات/الدعم/الإعلانات.
    // يظهر لحساب المسؤول فقط ومحمي بكلمة مروره، ولا ينشر في أي سطح عام.
    private int dashTab = 0;
    private JSONObject adminStats;
    private String adminStatsError;
    private boolean adminStatsLoading;
    private long adminStatsAt;


    /** بطاقة منقطة كيما مسؤول وجبات الجامعة: خلفية مدورة ونقاط خفيفة. */
    private class DottedLayout extends LinearLayout {
        private final int fill;
        private final float radiusDp;
        DottedLayout(int fill, float radiusDp) {
            super(MainActivity.this);
            this.fill = fill;
            this.radiusDp = radiusDp;
            setWillNotDraw(false);
        }
        @Override protected void onDraw(Canvas canvas) {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            float r = Ui.dp(MainActivity.this, radiusDp);
            paint.setColor(fill);
            canvas.drawRoundRect(new RectF(0, 0, getWidth(), getHeight()), r, r, paint);
            paint.setColor((fill == Ui.INK) != Ui.dark
                    ? Color.argb(46, 255, 255, 255) : Color.argb(30, 20, 19, 17));
            float step = Ui.dp(MainActivity.this, 17);
            float dot = Ui.dp(MainActivity.this, 1.4f);
            for (float y = step / 2; y < getHeight(); y += step)
                for (float x = step / 2; x < getWidth(); x += step)
                    canvas.drawCircle(x, y, dot, paint);
            super.onDraw(canvas);
        }
    }

    private int distTab = 0;

    /** بطاقات أرقام كبيرة 2×2 كيما مسؤول الوجبات. */
    private void adminStatCards(LinearLayout col, JSONObject st) {
        long installs = st == null ? -1 : st.optLong("installs");
        long logins = st == null ? -1 : st.optLong("loginsToday");
        long week = st == null ? -1 : st.optLong("activeWeek");
        long wilayas = st == null ? -1 : st.optLong("supportUnread", -1);
        String[][] cards = {
                {"إجمالي التثبيتات", installs < 0 ? "—" : String.valueOf(installs),
                        "معرفات تثبيت مجهولة", "1"},
                {"نشطون اليوم", logins < 0 ? "—" : String.valueOf(logins),
                        "سجلوا دخولهم اليوم", "0"},
                {"نشطون آخر 7 أيام", week < 0 ? "—" : String.valueOf(week),
                        "فتحوا التطبيق هذا الأسبوع", "0"},
                {"دعم غير مقروء", wilayas < 0 ? "—" : String.valueOf(wilayas),
                        "رسائل تنتظر الرد", "0"},
        };
        int[] icons = {Icons.GRID, Icons.USER, Icons.CALENDAR, Icons.PEN};
        long[] vals = {installs, logins, week, wilayas};
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = r * 2; i < r * 2 + 2; i++) {
                boolean dark = cards[i][3].equals("1");
                DottedLayout card = new DottedLayout(dark ? Ui.INK : Ui.CARD, 26);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setElevation(Ui.dp(this, 2));
                card.setPadding(Ui.dp(this, 17), Ui.dp(this, 16),
                        Ui.dp(this, 17), Ui.dp(this, 16));
                FrameLayout box = new FrameLayout(this);
                box.setBackground(Ui.card(dark ? Ui.ON_INK : Ui.INK, 0, 14, this));
                Icons icon = new Icons(this, icons[i], dark ? Ui.INK : Ui.ON_INK, 2f);
                FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(
                        Ui.dp(this, 24), Ui.dp(this, 24));
                ip.gravity = Gravity.CENTER;
                box.addView(icon, ip);
                card.addView(box, new LinearLayout.LayoutParams(
                        Ui.dp(this, 46), Ui.dp(this, 46)));
                TextView lab = Ui.text(this, cards[i][0], 13.5f, Ui.bold(this),
                        dark ? Ui.MUTED_ON_INK : Ui.MUTED);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.topMargin = Ui.dp(this, 13);
                card.addView(lab, lp);
                card.addView(Ui.text(this, cards[i][1], 36, Ui.black(this),
                        dark ? Ui.ON_INK : Ui.INK));
                TextView desc = Ui.text(this, cards[i][2], 12, Ui.med(this),
                        dark ? Ui.MUTED_ON_INK : Ui.FAINT);
                LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                dp.topMargin = Ui.dp(this, 3);
                card.addView(desc, dp);
                float frac = installs > 0 && vals[i] >= 0
                        ? Math.min(1f, vals[i] / (float) installs) : 0f;
                LinearLayout track = new LinearLayout(this);
                track.setOrientation(LinearLayout.HORIZONTAL);
                track.setBackground(Ui.card(dark ? Ui.alpha(Ui.ON_INK, 58)
                        : Ui.LINE, 0, 999, this));
                View fillBar = new View(this);
                fillBar.setBackground(Ui.card(dark ? Ui.ON_INK : Ui.INK,
                        0, 999, this));
                track.addView(fillBar, new LinearLayout.LayoutParams(
                        0, Ui.dp(this, 5), Math.max(0.02f, frac)));
                track.addView(new View(this), new LinearLayout.LayoutParams(
                        0, Ui.dp(this, 5), Math.max(0.02f, 1f - frac)));
                LinearLayout.LayoutParams trp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                trp.topMargin = Ui.dp(this, 12);
                card.addView(track, trp);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (i > r * 2) cp.setMarginStart(Ui.dp(this, 11));
                row.addView(card, cp);
            }
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rp.topMargin = Ui.dp(this, r == 0 ? 13 : 11);
            col.addView(row, rp);
        }
    }

    /** توزيع حسب النسخة/الولاية بأشرطة ونسب كيما مسؤول الوجبات. */
    private void adminDistribution(LinearLayout col, JSONObject st) {
        DottedLayout card = new DottedLayout(Ui.CARD, 26);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setElevation(Ui.dp(this, 2));
        card.setPadding(Ui.dp(this, 18), Ui.dp(this, 16),
                Ui.dp(this, 18), Ui.dp(this, 16));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout box = new FrameLayout(this);
        box.setBackground(Ui.card(Ui.INK, 0, 13, this));
        Icons icon = new Icons(this, Icons.POINTS, Ui.ON_INK, 2f);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(
                Ui.dp(this, 22), Ui.dp(this, 22));
        ip.gravity = Gravity.CENTER;
        box.addView(icon, ip);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                Ui.dp(this, 42), Ui.dp(this, 42));
        bp.setMarginEnd(Ui.dp(this, 12));
        head.addView(box, bp);
        head.addView(Ui.text(this, "التوزيع", 17, Ui.black(this), Ui.INK),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout toggle = new LinearLayout(this);
        toggle.setOrientation(LinearLayout.HORIZONTAL);
        toggle.setBackground(Ui.card(Ui.BEIGE, 0, 999, this));
        toggle.setPadding(Ui.dp(this, 4), Ui.dp(this, 4),
                Ui.dp(this, 4), Ui.dp(this, 4));
        String[] names = {"حسب النسخة", "حسب الولاية"};
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            TextView t = Ui.text(this, names[i], 12.5f, Ui.bold(this),
                    distTab == i ? Ui.ON_INK : Ui.MUTED);
            t.setGravity(Gravity.CENTER);
            if (distTab == i) t.setBackground(Ui.card(Ui.INK, 0, 999, this));
            t.setPadding(Ui.dp(this, 14), Ui.dp(this, 7),
                    Ui.dp(this, 14), Ui.dp(this, 7));
            t.setOnClickListener(v -> { distTab = idx; dashFill(col); });
            Ui.press(t);
            toggle.addView(t);
        }
        head.addView(toggle);
        card.addView(head);
        JSONObject map = st == null ? null : st.optJSONObject(
                distTab == 0 ? "versions" : "wilayas");
        if (map == null || map.length() == 0) {
            TextView empty = Ui.text(this, "لا معطيات بعد", 13.5f,
                    Ui.med(this), Ui.MUTED);
            LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            ep.topMargin = Ui.dp(this, 14);
            card.addView(empty, ep);
        } else {
            long total = 0;
            java.util.List<String> keys = new java.util.ArrayList<>();
            java.util.Iterator<String> it = map.keys();
            while (it.hasNext()) {
                String k = it.next();
                keys.add(k);
                total += map.optLong(k);
            }
            keys.sort((a, b) -> Long.compare(map.optLong(b), map.optLong(a)));
            for (String k : keys) {
                long n = map.optLong(k);
                int pct = total > 0 ? Math.round(100f * n / total) : 0;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                rp.topMargin = Ui.dp(this, 14);
                row.addView(Ui.text(this, k, 14, Ui.bold(this), Ui.INK),
                        new LinearLayout.LayoutParams(Ui.dp(this, 74),
                                LinearLayout.LayoutParams.WRAP_CONTENT));
                LinearLayout track = new LinearLayout(this);
                track.setOrientation(LinearLayout.HORIZONTAL);
                track.setBackground(Ui.card(Ui.LINE, 0, 999, this));
                View fillBar = new View(this);
                fillBar.setBackground(Ui.card(Ui.INK, 0, 999, this));
                track.addView(fillBar, new LinearLayout.LayoutParams(
                        0, Ui.dp(this, 7), Math.max(0.02f, pct / 100f)));
                track.addView(new View(this), new LinearLayout.LayoutParams(
                        0, Ui.dp(this, 7), Math.max(0.02f, 1f - pct / 100f)));
                LinearLayout.LayoutParams trp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                trp.setMarginStart(Ui.dp(this, 10));
                trp.setMarginEnd(Ui.dp(this, 10));
                row.addView(track, trp);
                row.addView(Ui.text(this, n + " · " + pct + "%", 13,
                        Ui.bold(this), Ui.MUTED));
                card.addView(row, rp);
            }
        }
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.topMargin = Ui.dp(this, 11);
        col.addView(card, cp);
    }

    /**
     * تفصيل التثبيتات: سطر لكل معرف تثبيت مجهول (أول/آخر ظهور،
     * أول/آخر نسخة، الولاية، أيام الدخول) حتى يعرف المسؤول من أين
     * جاء كل عدد. سجلات التجربة القديمة مستبعدة خادميا.
     */
    private void adminInstallDetail(LinearLayout col, JSONObject st) {
        org.json.JSONArray detail = st == null ? null
                : st.optJSONArray("installDetail");
        if (detail == null || detail.length() == 0) return;
        section(col, "تفصيل التثبيتات", "");
        LinearLayout card = whiteCard();
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 8),
                Ui.dp(this, 16), Ui.dp(this, 8));
        for (int i = 0; i < detail.length(); i++) {
            JSONObject d = detail.optJSONObject(i);
            if (d == null) continue;
            if (i > 0) divider(card);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            String wilaya = d.optString("wilaya");
            row.addView(Ui.text(this,
                    "ولاية " + (wilaya.isEmpty() ? "غير معروفة" : wilaya)
                            + " · " + d.optString("version", "—")
                            + " · " + d.optString("id"),
                    14.5f, Ui.bold(this), Ui.INK));
            TextView sub = Ui.text(this,
                    "أول ظهور " + d.optString("firstDay")
                            + " (" + d.optString("firstVersion", "—") + ")"
                            + " · آخر ظهور " + d.optString("lastDay")
                            + " · أيام دخول " + d.optLong("loginDays"),
                    12.5f, Ui.med(this), Ui.MUTED);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            sp.topMargin = Ui.dp(this, 3);
            row.addView(sub, sp);
            card.addView(row);
        }
        col.addView(card);
    }

    private View dashboardBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        Admin.restore(this);
        if (!Admin.isAdmin(this) && !adminBootstrap && !Admin.unlocked()) {
            emptySmall(col, "غير متاح");
            return col;
        }
        dashFill(col);
        return col;
    }

    /** حارس كل شاشات المسؤول: حساب المسؤول وجلسة مفتوحة معا. */
    private boolean adminAllowed() {
        return Admin.unlocked()
                && (Admin.isAdmin(this) || adminBootstrap);
    }

    private void dashFill(LinearLayout col) {
        col.removeAllViews();
        if (!Admin.isAdmin(this) && !adminBootstrap && !Admin.unlocked()) {
            emptySmall(col, "غير متاح");
            return;
        }
        if (!Admin.unlocked()) {
            col.addView(adminGate(col));
            return;
        }
        // رأس أسود كيما مسؤول وجبات الجامعة
        DottedLayout head = new DottedLayout(Ui.INK, 28);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setElevation(Ui.dp(this, 3));
        head.setPadding(Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 18));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView eyebrow = Ui.text(this, "UPP · بوابة الطالب", 11.5f,
                Ui.bold(this), Ui.MUTED_ON_INK);
        titles.addView(eyebrow);
        TextView h1 = Ui.text(this, "مرحبًا، المشرف", 24, Ui.black(this),
                Ui.ON_INK);
        LinearLayout.LayoutParams h1p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        h1p.topMargin = Ui.dp(this, 5);
        titles.addView(h1, h1p);
        TextView sv = Ui.text(this, "لوحة التحكم الإدارية · الإصدار "
                + Updater.installedName(this), 12.5f, Ui.med(this),
                Ui.MUTED_ON_INK);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = Ui.dp(this, 3);
        titles.addView(sv, sp);
        head.addView(titles, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        // جرس كيما مسؤول الوجبات: نقطة بعدد الدعم غير المقروء،
        // والضغط يفتح تبويب الدعم مباشرة.
        FrameLayout bell = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable bellBg =
                new android.graphics.drawable.GradientDrawable();
        bellBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        bellBg.setColor(Color.TRANSPARENT);
        bellBg.setStroke(Math.max(1, Ui.dp(this, 1.5f)),
                Ui.alpha(Ui.ON_INK, 120));
        bell.setBackground(bellBg);
        bell.setContentDescription("رسائل الدعم");
        Icons bellIcon = new Icons(this, Icons.BELL, Ui.ON_INK, 1.9f);
        FrameLayout.LayoutParams bip = new FrameLayout.LayoutParams(
                Ui.dp(this, 23), Ui.dp(this, 23), Gravity.CENTER);
        bell.addView(bellIcon, bip);
        JSONObject stHead = adminStats == null ? null
                : adminStats.optJSONObject("stats");
        long unreadHead = stHead == null ? 0
                : stHead.optLong("supportUnread", 0);
        if (unreadHead > 0) {
            TextView dot = Ui.text(this,
                    unreadHead > 99 ? "99+" : String.valueOf(unreadHead),
                    10, Ui.black(this), Ui.INK);
            dot.setGravity(Gravity.CENTER);
            dot.setBackground(Ui.card(Ui.ON_INK, Ui.INK, 999, this));
            dot.setPadding(Ui.dp(this, 5), Ui.dp(this, 1),
                    Ui.dp(this, 5), Ui.dp(this, 1));
            FrameLayout.LayoutParams dotP = new FrameLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END);
            bell.addView(dot, dotP);
        }
        bell.setOnClickListener(v -> { dashTab = 2; dashFill(col); });
        Ui.press(bell);
        LinearLayout.LayoutParams bellP = new LinearLayout.LayoutParams(
                Ui.dp(this, 52), Ui.dp(this, 52));
        bellP.setMarginStart(Ui.dp(this, 14));
        head.addView(bell, bellP);
        col.addView(head);
        // الأرقام تجدد عند فتح القسم إن مرت دقيقة على آخر جلب،
        // وإلا بقي عدد التثبيتات القديم معروضا ولو زاد في الخادم.
        if (!adminStatsLoading && (adminStats == null
                && adminStatsError == null
                || System.currentTimeMillis() - adminStatsAt > 60000))
            loadAdminStats(col);

        JSONObject st = adminStats == null ? null
                : adminStats.optJSONObject("stats");
        adminStatCards(col, st);

        String[] tabs = {"نظرة عامة", "الإشعارات", "الدعم", "الإعلانات"};
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(Ui.card(Ui.BEIGE, 0, 999, this));
        bar.setPadding(Ui.dp(this, 5), Ui.dp(this, 5), Ui.dp(this, 5), Ui.dp(this, 5));
        LinearLayout.LayoutParams barP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        barP.topMargin = Ui.dp(this, 14);
        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            TextView t = Ui.text(this, tabs[i], 12.5f, Ui.bold(this),
                    dashTab == i ? Ui.ON_INK : Ui.MUTED);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            if (dashTab == i) t.setBackground(Ui.card(Ui.INK, 0, 999, this));
            t.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            t.setOnClickListener(v -> { dashTab = idx; dashFill(col); });
            Ui.press(t);
            bar.addView(t, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        col.addView(bar, barP);

        if (dashTab == 1) adminNotifications(col);
        else if (dashTab == 2) adminSupport(col);
        else if (dashTab == 3) adminAnnouncements(col);
        else adminOverview(col, st);
    }

    /** بوابة كلمة مرور المسؤول: تحديد أول مرة بتأكيد، ثم دخول بها. */
    private View adminGate(LinearLayout col) {
        LinearLayout box = whiteCard();
        box.setPadding(Ui.dp(this, 18), Ui.dp(this, 18),
                Ui.dp(this, 18), Ui.dp(this, 18));
        boolean first = !Admin.passwordSet(this);
        box.addView(Ui.text(this, first ? "تحديد كلمة مرور المسؤول"
                : "كلمة مرور المسؤول", 17, Ui.black(this), Ui.INK));
        EditText pass = adminField("كلمة المرور");
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        pp.topMargin = Ui.dp(this, 14);
        box.addView(pass, pp);
        EditText confirm = null;
        if (first) {
            confirm = adminField("تأكيد كلمة المرور");
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            cp.topMargin = Ui.dp(this, 10);
            box.addView(confirm, cp);
        }
        final EditText confirmRef = confirm;
        TextView gateMsg = Ui.text(this, "", 13, Ui.bold(this), Ui.MUTED);
        gateMsg.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams gmP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        gmP.topMargin = Ui.dp(this, 10);
        long gateWait = Admin.lockRemainingMs(this);
        if (!first && gateWait > 0)
            gateMsg.setText("محاولات كثيرة، حاول بعد "
                    + AttemptLimit.waitText(gateWait));
        box.addView(gateMsg, gmP);
        TextView open = adminButton(first ? "تحديد والدخول" : "دخول");
        open.setOnClickListener(v -> {
            String p = pass.getText().toString();
            if (!first && Admin.lockRemainingMs(this) > 0) {
                pass.setText("");
                long wait = Admin.lockRemainingMs(this);
                gateMsg.setText("محاولات كثيرة، حاول بعد "
                        + AttemptLimit.waitText(wait));
                Toast.makeText(this, "محاولات كثيرة، حاول بعد "
                        + AttemptLimit.waitText(wait),
                        Toast.LENGTH_LONG).show();
                return;
            }
            if (first) {
                if (!p.equals(confirmRef.getText().toString())) {
                    Toast.makeText(this, "كلمتا المرور غير متطابقتين",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                if (Admin.setPassword(this, p)) claimThenFill(col);
                else Toast.makeText(this, "كلمة المرور 6 أحرف فأكثر",
                        Toast.LENGTH_SHORT).show();
            } else if (Admin.unlock(this, p)) {
                claimThenFill(col);
            } else {
                pass.setText("");
                long left = Admin.lockRemainingMs(this);
                if (left > 0) {
                    gateMsg.setText("محاولات كثيرة، حاول بعد "
                            + AttemptLimit.waitText(left));
                    Toast.makeText(this, "محاولات كثيرة، حاول بعد "
                            + AttemptLimit.waitText(left),
                            Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, "كلمة مرور غير صحيحة",
                            Toast.LENGTH_SHORT).show();
                }
            }
        });
        box.addView(open);
        return box;
    }

    /** أول دخول مسؤول يثبت كلمته على الخادم، وبعدها هي كلمة الخادم. */
    private void claimThenFill(LinearLayout col) {
        if (!adminAllowed()) { dashFill(col); return; }
        Stats.claimAdmin(this, (r, err) -> {
            if (!adminAllowed()) { dashFill(col); return; }
            if (err != null) {
                Toast.makeText(this,
                        "كلمة مرور الخادم غير مطابقة، الأرقام قد لا تظهر",
                        Toast.LENGTH_LONG).show();
                adminStats = null;
                adminStatsError = null;
                dashFill(col);
                return;
            }
            // كلمة الخادم ثبتت: تسجل هوية هذا الحساب عنده وتخزن
            // محليا مشفرة، فيظهر مدخل المسؤول لهذا الحساب وحده.
            Stats.registerAdminIdentity(this, (r2, err2) -> {
                if (err2 == null) {
                    Admin.cacheIdentity(this, true);
                    adminBootstrap = false;
                }
                adminStats = null;
                adminStatsError = null;
                dashFill(col);
            });
        });
    }

    private EditText adminField(String hint) {
        EditText f = new EditText(this);
        f.setHint(hint);
        f.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        f.setTextSize(15);
        f.setTypeface(Ui.bold(this));
        f.setTextColor(Ui.INK);
        f.setHintTextColor(Ui.MUTED);
        f.setBackground(Ui.card(Ui.BEIGE, 0, 16, this));
        f.setPadding(Ui.dp(this, 14), Ui.dp(this, 13),
                Ui.dp(this, 14), Ui.dp(this, 13));
        return f;
    }

    private EditText adminTextField(String hint, int lines) {
        EditText f = new EditText(this);
        f.setHint(hint);
        f.setTextSize(14);
        f.setTypeface(Ui.med(this));
        f.setTextColor(Ui.INK);
        f.setHintTextColor(Ui.MUTED);
        f.setBackground(Ui.card(Ui.BEIGE, 0, 16, this));
        f.setPadding(Ui.dp(this, 14), Ui.dp(this, 12),
                Ui.dp(this, 14), Ui.dp(this, 12));
        f.setMinLines(lines);
        if (lines > 1) f.setGravity(Gravity.TOP);
        return f;
    }

    private TextView adminButton(String label) {
        TextView b = Ui.text(this, label, 15, Ui.bold(this), Ui.ON_INK);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.card(Ui.INK, 0, 999, this));
        b.setPadding(Ui.dp(this, 22), Ui.dp(this, 13),
                Ui.dp(this, 22), Ui.dp(this, 13));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(this, 14);
        b.setLayoutParams(bp);
        Ui.press(b);
        return b;
    }

    private void adminOverview(LinearLayout col, JSONObject st) {
        if (!adminAllowed()) { emptySmall(col, "غير متاح"); return; }
        section(col, "الإحصائيات", "");
        if (Stats.serverUrl(this).isEmpty()) {
            LinearLayout box = whiteCard();
            box.setPadding(Ui.dp(this, 16), Ui.dp(this, 14),
                    Ui.dp(this, 16), Ui.dp(this, 14));
            box.addView(Ui.text(this, "خادم الإحصائيات غير منشور بعد",
                    15, Ui.bold(this), Ui.INK));
            TextView d = Ui.text(this,
                    "انشر server/ ثم ضع رابطه هنا، وتبدأ التثبيتات والدخول "
                            + "والولايات والنسخ بالوصول. بلا خادم لا أرقام.",
                    12.5f, Ui.med(this), Ui.MUTED);
            LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            dp.topMargin = Ui.dp(this, 5);
            box.addView(d, dp);
            col.addView(box);
        } else if (st == null) {
            emptySmall(col, adminStatsError == null ? "جاري جلب الإحصائيات"
                    : "تعذر جلب الإحصائيات من الخادم");
            if (adminStatsError == null) loadAdminStats(col);
            else {
                // بلا زر إعادة كانت الشاشة تعلق على الخطأ حتى
                // إعادة إنشاء القسم بعد دقيقة.
                TextView retry = adminGhostButton("إعادة المحاولة");
                retry.setOnClickListener(v -> {
                    adminStatsError = null;
                    adminStatsAt = 0;
                    dashFill(col);
                });
                col.addView(retry);
            }
        } else {
            adminDistribution(col, st);
            adminInstallDetail(col, st);
        }

        if (st != null) {
            adminSystemStatus(col, st);
            adminQuickStats(col, st);
        }
        // «إدارة النظام» كيما مسؤول الوجبات: عنوان وخط، ثم البطاقات
        LinearLayout mgmt = new LinearLayout(this);
        mgmt.setOrientation(LinearLayout.HORIZONTAL);
        mgmt.setGravity(Gravity.CENTER_VERTICAL);
        mgmt.addView(Ui.text(this, "إدارة النظام", 18, Ui.black(this),
                Ui.INK));
        View rule = new View(this);
        rule.setBackgroundColor(Ui.LINE);
        LinearLayout.LayoutParams ruleP = new LinearLayout.LayoutParams(
                0, Math.max(1, Ui.dp(this, 1)), 1f);
        ruleP.setMarginStart(Ui.dp(this, 12));
        mgmt.addView(rule, ruleP);
        LinearLayout.LayoutParams mgmtP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        mgmtP.topMargin = Ui.dp(this, 26);
        mgmtP.bottomMargin = Ui.dp(this, 4);
        col.addView(mgmt, mgmtP);

        section(col, "خادم المسؤول", "");
        LinearLayout srv = whiteCard();
        srv.setPadding(Ui.dp(this, 16), Ui.dp(this, 14),
                Ui.dp(this, 16), Ui.dp(this, 14));
        EditText url = adminTextField("رابط الخادم https://…", 1);
        url.setText(Stats.serverUrl(this));
        url.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        srv.addView(url, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView saveSrv = adminButton("حفظ الرابط");
        saveSrv.setOnClickListener(v -> {
            if (Stats.setServerUrl(this, url.getText().toString())) {
                adminStats = null;
                adminStatsError = null;
                Stats.reportAsync(this);
                Toast.makeText(this, "حفظ رابط الخادم",
                        Toast.LENGTH_SHORT).show();
                dashFill(col);
            } else {
                Toast.makeText(this, "الرابط لازم يبدأ بـ https://",
                        Toast.LENGTH_SHORT).show();
            }
        });
        srv.addView(saveSrv);
        col.addView(srv);

        section(col, "نسخة تجريبية للمسؤول", "");
        LinearLayout upd = whiteCard();
        addRow(upd, Icons.CHECK, "الإصدار الحالي",
                Updater.installedName(this), "", false);
        divider(upd);
        LinearLayout trialRow = new LinearLayout(this);
        trialRow.setOrientation(LinearLayout.HORIZONTAL);
        trialRow.setGravity(Gravity.CENTER_VERTICAL);
        trialRow.setPadding(0, Ui.dp(this, 11), 0, Ui.dp(this, 11));
        trialRow.addView(Ui.text(this, "قناة التجربة", 14.5f,
                Ui.bold(this), Ui.INK), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        boolean trial = Updater.trialChannel(this);
        TextView trialToggle = chip(trial ? "مفعلة" : "معطلة", trial);
        trialToggle.setOnClickListener(v -> {
            boolean now = !Updater.trialChannel(this);
            Updater.prefs(this).edit().putBoolean("trial", now)
                    .remove("cached_update").putLong("last_check", 0).apply();
            trialToggle.setText(now ? "مفعلة" : "معطلة");
            trialToggle.setBackground(Ui.card(now ? Ui.INK : Ui.BEIGE, 0, 999, this));
            trialToggle.setTextColor(now ? Ui.ON_INK : Ui.INK);
        });
        Ui.press(trialToggle);
        trialRow.addView(trialToggle);
        upd.addView(trialRow);
        divider(upd);
        addRow(upd, Icons.SEARCH, "فحص القناة التجريبية", "قناة خاصة بك، لا تظهر للطلبة", "", true)
                .setOnClickListener(v -> {
                    Toast.makeText(this, "جاري الفحص", Toast.LENGTH_SHORT).show();
                    Updater.checkNow(this, updateCallback(), () ->
                            Toast.makeText(this, "لا تحديث متوفر",
                                    Toast.LENGTH_SHORT).show());
                });
        col.addView(upd);

        section(col, "Firebase", "");
        LinearLayout fb = whiteCard();
        addRow(fb, Icons.BELL, "إشعارات FCM",
                Push.firebasePresent() ? "مربوطة" : "غير مربوطة بعد",
                "", true);
        col.addView(fb);

        section(col, "كلمة سر المسؤول", "");
        LinearLayout sec = whiteCard();
        addRow(sec, Icons.PIN, "تغيير كلمة مرور المسؤول", "", "", false)
                .setOnClickListener(v -> subScreen("كلمة مرور المسؤول",
                        adminChangePasswordBody(col)));
        divider(sec);
        addRow(sec, Icons.EYE_OFF, "قفل قسم المسؤول", "", "", true)
                .setOnClickListener(v -> { Admin.lock(this); dashFill(col); });
        col.addView(sec);
    }


    /** حالة النظام كيما مسؤول الوجبات: نسبة نشاط اليوم وصفوف حالة. */
    private void adminSystemStatus(LinearLayout col, JSONObject st) {
        long installs = st.optLong("installs");
        long today = st.optLong("loginsToday");
        int pct = installs > 0 ? Math.round(100f * today / installs) : 0;
        section(col, "حالة النظام", "");
        LinearLayout card = whiteCard();
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14),
                Ui.dp(this, 16), Ui.dp(this, 14));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout ring = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable ringBg =
                new android.graphics.drawable.GradientDrawable();
        ringBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        ringBg.setColor(Ui.CARD);
        ringBg.setStroke(Ui.dp(this, 7), Ui.INK);
        ring.setBackground(ringBg);
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        TextView big = Ui.text(this, pct + "%", 24, Ui.black(this), Ui.INK);
        big.setGravity(Gravity.CENTER);
        center.addView(big);
        TextView small = Ui.text(this, "نشاط اليوم", 10.5f, Ui.bold(this),
                Ui.FAINT);
        small.setGravity(Gravity.CENTER);
        center.addView(small);
        ring.addView(center, new FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        row.addView(ring, new LinearLayout.LayoutParams(
                Ui.dp(this, 104), Ui.dp(this, 104)));
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rowsP = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        rowsP.setMarginStart(Ui.dp(this, 18));
        row.addView(rows, rowsP);
        statusRow(rows, "فتحوا التطبيق اليوم", String.valueOf(today), true);
        statusRow(rows, "رسائل دعم غير مقروءة",
                String.valueOf(st.optLong("supportUnread")), true);
        statusRow(rows, "إشعارات FCM",
                Push.firebasePresent() ? "مربوطة" : "غير مربوطة", false);
        card.addView(row);
        col.addView(card);
    }

    private void statusRow(LinearLayout parent, String label, String value,
                           boolean dividerBelow) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
        View pip = new View(this);
        android.graphics.drawable.GradientDrawable pipBg =
                new android.graphics.drawable.GradientDrawable();
        pipBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        pipBg.setColor(Ui.INK);
        pip.setBackground(pipBg);
        row.addView(pip, new LinearLayout.LayoutParams(
                Ui.dp(this, 8), Ui.dp(this, 8)));
        TextView k = Ui.text(this, label, 12.5f, Ui.med(this), Ui.MUTED);
        LinearLayout.LayoutParams kP = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        kP.setMarginStart(Ui.dp(this, 8));
        row.addView(k, kP);
        row.addView(Ui.text(this, value, 14.5f, Ui.black(this), Ui.INK));
        parent.addView(row);
        if (dividerBelow) divider(parent);
    }

    /** إحصائيات سريعة 2×2 كيما مسؤول الوجبات، بأرقام UPP الحقيقية. */
    private void adminQuickStats(LinearLayout col, JSONObject st) {
        section(col, "إحصائيات سريعة", "");
        JSONObject versions = st.optJSONObject("versions");
        String latest = "—";
        long latestCount = -1;
        if (versions != null) {
            java.util.Iterator<String> it = versions.keys();
            while (it.hasNext()) {
                String v = it.next();
                if (latest.equals("—") || v.compareTo(latest) > 0) {
                    latest = v;
                    latestCount = versions.optLong(v);
                }
            }
        }
        JSONObject wilayas = st.optJSONObject("wilayas");
        long guelma = wilayas == null ? 0
                : wilayas.optLong("24", wilayas.optLong("قالمة", 0));
        String[][] cells = {
                {"نشطون آخر 7 أيام", String.valueOf(st.optLong("activeWeek"))},
                {"أحدث نسخة", latest + (latestCount >= 0
                        ? " · " + latestCount : "")},
                {"من قالمة", String.valueOf(guelma)},
                {"ولايات فيها طلبة", String.valueOf(
                        wilayas == null ? 0 : wilayas.length())},
        };
        LinearLayout card = whiteCard();
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 12),
                Ui.dp(this, 16), Ui.dp(this, 12));
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = r * 2; i < r * 2 + 2; i++) {
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setPadding(Ui.dp(this, 4), Ui.dp(this, 8),
                        Ui.dp(this, 4), Ui.dp(this, 8));
                cell.addView(Ui.text(this, cells[i][0], 12, Ui.bold(this),
                        Ui.FAINT));
                TextView v = Ui.text(this, cells[i][1], 20, Ui.black(this),
                        Ui.INK);
                LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                vp.topMargin = Ui.dp(this, 4);
                cell.addView(v, vp);
                row.addView(cell, new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            }
            card.addView(row);
            if (r == 0) divider(card);
        }
        TextView note = Ui.text(this,
                "النشاط يعني فتح التطبيق، والأرقام مجهولة بلا أسماء.",
                11.5f, Ui.med(this), Ui.FAINT);
        LinearLayout.LayoutParams noteP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        noteP.topMargin = Ui.dp(this, 8);
        card.addView(note, noteP);
        TextView refresh = adminGhostButton("تحديث البيانات");
        refresh.setOnClickListener(v -> {
            adminStats = null;
            adminStatsError = null;
            adminStatsAt = 0;
            dashFill(col);
        });
        card.addView(refresh);
        col.addView(card);
    }

    /** زر حبة شفاف بحد، كيما أزرار مسؤول الوجبات الثانوية. */
    private TextView adminGhostButton(String label) {
        TextView b = Ui.text(this, label, 14, Ui.bold(this), Ui.INK);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.card(Ui.CARD, Ui.BORDER, 999, this));
        b.setPadding(Ui.dp(this, 18), Ui.dp(this, 10),
                Ui.dp(this, 18), Ui.dp(this, 10));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(this, 12);
        b.setLayoutParams(bp);
        Ui.press(b);
        return b;
    }

    /** حبة صغيرة لإجراءات الدعم والسجل. */
    private TextView adminPill(String label, boolean dark) {
        TextView b = Ui.text(this, label, 13, Ui.bold(this),
                dark ? Ui.ON_INK : Ui.INK);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.card(dark ? Ui.INK : Ui.CARD,
                dark ? 0 : Ui.BORDER, 999, this));
        b.setPadding(Ui.dp(this, 16), Ui.dp(this, 8),
                Ui.dp(this, 16), Ui.dp(this, 8));
        Ui.press(b);
        return b;
    }

    private String fmtTs(long sec) {
        if (sec <= 0) return "";
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                .format(new java.util.Date(sec * 1000L));
    }

    /** فقاعة محادثة: رد المسؤول داكنة مزاحة، ومتابعة الطالب بيضاء. */
    private LinearLayout supportBubble(String who, String text, long ts,
                                       boolean fromAdmin) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 9),
                Ui.dp(this, 12), Ui.dp(this, 9));
        row.setBackground(Ui.card(fromAdmin ? Ui.BEIGE : Ui.CARD,
                fromAdmin ? 0 : Ui.LINE, 14, this));
        row.addView(Ui.text(this, who, 11.5f, Ui.bold(this), Ui.FAINT));
        TextView t = Ui.text(this, text, 14, Ui.med(this), Ui.INK);
        t.setTextIsSelectable(true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.topMargin = Ui.dp(this, 4);
        row.addView(t, tp);
        if (ts > 0) {
            TextView when = Ui.text(this, fmtTs(ts), 11, Ui.med(this),
                    Ui.FAINT);
            LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            wp.topMargin = Ui.dp(this, 4);
            row.addView(when, wp);
        }
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.topMargin = Ui.dp(this, 8);
        if (fromAdmin) rp.setMarginStart(Ui.dp(this, 28));
        else rp.setMarginEnd(Ui.dp(this, 28));
        row.setLayoutParams(rp);
        return row;
    }

    private void loadAdminStats(LinearLayout col) {
        if (!adminAllowed() || adminStatsLoading) return;
        adminStatsLoading = true;
        Stats.fetchStats(this, (r, err) -> {
            adminStatsLoading = false;
            adminStatsAt = System.currentTimeMillis();
            if (!adminAllowed()) return;
            if (err == null) adminStats = r;
            else adminStatsError = err;
            dashFill(col);
        });
    }

    private void adminBreakdown(LinearLayout col, String title, JSONObject map) {
        section(col, title, "");
        LinearLayout list = whiteCard();
        if (map == null || map.length() == 0) {
            addRow(list, -1, "لا معطيات بعد", "", "", true);
        } else {
            java.util.List<String> keys = new java.util.ArrayList<>();
            java.util.Iterator<String> it = map.keys();
            while (it.hasNext()) keys.add(it.next());
            keys.sort((a, b) -> Long.compare(map.optLong(b), map.optLong(a)));
            for (int i = 0; i < keys.size(); i++) {
                String k = keys.get(i);
                addRow(list, -1, k, "", String.valueOf(map.optLong(k)),
                        i == keys.size() - 1);
            }
        }
        col.addView(list);
    }

    private View adminChangePasswordBody(LinearLayout dashCol) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        if (!adminAllowed()) {
            emptySmall(col, "غير متاح");
            return col;
        }
        LinearLayout box = whiteCard();
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 14),
                Ui.dp(this, 16), Ui.dp(this, 14));
        EditText pass = adminField("كلمة المرور الجديدة");
        box.addView(pass, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        EditText confirm = adminField("تأكيد كلمة المرور");
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.topMargin = Ui.dp(this, 10);
        box.addView(confirm, cp);
        TextView save = adminButton("حفظ");
        save.setOnClickListener(v -> {
            if (!pass.getText().toString()
                    .equals(confirm.getText().toString())) {
                Toast.makeText(this, "كلمتا المرور غير متطابقتين",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            String next = pass.getText().toString();
            if (next.length() >= 6) {
                Stats.changeAdminPassword(this, next, (r, err) -> {
                    if (err == null && Admin.setPassword(this, next)) {
                        Toast.makeText(this, "بدلت كلمة مرور المسؤول",
                                Toast.LENGTH_SHORT).show();
                        adminStats = null;
                        adminStatsError = null;
                        goBack();
                    } else {
                        Toast.makeText(this, "تعذر تبديل كلمة مرور الخادم",
                                Toast.LENGTH_LONG).show();
                    }
                });
            } else {
                Toast.makeText(this, "كلمة المرور 6 أحرف فأكثر",
                        Toast.LENGTH_SHORT).show();
            }
        });
        box.addView(save);
        col.addView(box);
        return col;
    }

    private long adminScheduleAtSec = 0;

    /** إشعار جديد وجدولة وسجل، كيما مسؤول وجبات الجامعة. */
    private void adminNotifications(LinearLayout col) {
        if (!adminAllowed()) { emptySmall(col, "غير متاح"); return; }
        section(col, "إشعار جديد", "");
        LinearLayout box = whiteCard();
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 14),
                Ui.dp(this, 16), Ui.dp(this, 14));
        EditText title = adminTextField("العنوان", 1);
        box.addView(title, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        EditText body = adminTextField("النص", 3);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(this, 10);
        box.addView(body, bp);
        TextView schedLabel = Ui.text(this, adminScheduleAtSec > 0
                ? "مجدول: " + fmtTs(adminScheduleAtSec)
                : "الإرسال فوري", 12.5f, Ui.bold(this), Ui.MUTED);
        LinearLayout.LayoutParams slP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        slP.topMargin = Ui.dp(this, 12);
        box.addView(schedLabel, slP);
        LinearLayout schedRow = new LinearLayout(this);
        schedRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView pick = adminPill("جدولة الإرسال", false);
        pick.setOnClickListener(v -> pickSchedule(col));
        schedRow.addView(pick);
        if (adminScheduleAtSec > 0) {
            TextView clear = adminPill("إلغاء الجدولة", false);
            clear.setOnClickListener(v -> {
                adminScheduleAtSec = 0;
                dashFill(col);
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            cp.setMarginStart(Ui.dp(this, 8));
            schedRow.addView(clear, cp);
        }
        LinearLayout.LayoutParams srP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        srP.topMargin = Ui.dp(this, 8);
        box.addView(schedRow, srP);
        TextView send = adminButton(adminScheduleAtSec > 0
                ? "حفظ الإشعار المجدول" : "إرسال الإشعار");
        send.setOnClickListener(v -> {
            send.setEnabled(false);
            Stats.sendNotification(this, title.getText().toString().trim(),
                    body.getText().toString().trim(), adminScheduleAtSec,
                    (r, err) -> {
                        send.setEnabled(true);
                        if (err != null) {
                            Toast.makeText(this, "تعذر الإرسال",
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(this, r != null
                                    && r.optBoolean("scheduled")
                                    ? "جدول الإشعار"
                                    : r != null && r.optBoolean("pushed")
                                            ? "أرسل الإشعار"
                                            : "سجل الإشعار",
                                    Toast.LENGTH_LONG).show();
                            adminScheduleAtSec = 0;
                            fetchServerNotifications();
                            dashFill(col);
                        }
                    });
        });
        box.addView(send);
        col.addView(box);
        adminHistory(col);
        section(col, "تنبيهات PMS", "");
        col.addView(pmsNotificationsBody());
    }

    private void pickSchedule(LinearLayout col) {
        Calendar cal = Calendar.getInstance();
        if (adminScheduleAtSec > 0)
            cal.setTimeInMillis(adminScheduleAtSec * 1000L);
        new android.app.DatePickerDialog(this, (view, y, m, d) -> {
            Calendar when = Calendar.getInstance();
            when.set(y, m, d, cal.get(Calendar.HOUR_OF_DAY),
                    cal.get(Calendar.MINUTE), 0);
            new android.app.TimePickerDialog(this, (tv, hh, mm) -> {
                when.set(Calendar.HOUR_OF_DAY, hh);
                when.set(Calendar.MINUTE, mm);
                if (when.getTimeInMillis() <= System.currentTimeMillis()) {
                    Toast.makeText(this, "اختر وقتا قادما",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                adminScheduleAtSec = when.getTimeInMillis() / 1000L;
                dashFill(col);
            }, when.get(Calendar.HOUR_OF_DAY),
                    when.get(Calendar.MINUTE), true).show();
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)).show();
    }

    /** سجل الإشعارات والإعلانات مع حذف، كيما مسؤول الوجبات. */
    private void adminHistory(LinearLayout col) {
        section(col, "سجل الإشعارات", "");
        LinearLayout card = whiteCard();
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 12),
                Ui.dp(this, 16), Ui.dp(this, 12));
        TextView note = Ui.text(this,
                "الحذف يزيله من جرس الطلبة عند تحديثهم. "
                        + "إشعار النظام الذي وصلهم فعلا لا يسترجع.",
                12, Ui.med(this), Ui.MUTED);
        card.addView(note);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 10);
        card.addView(list, lp);
        list.addView(Ui.text(this, "جاري جلب السجل", 13, Ui.bold(this),
                Ui.MUTED));
        col.addView(card);
        Stats.fetchHistory(this, (r, err) -> {
            if (!adminAllowed()) return;
            list.removeAllViews();
            if (err != null || r == null) {
                list.addView(Ui.text(this, "تعذر جلب السجل", 13,
                        Ui.bold(this), Ui.MUTED));
                return;
            }
            JSONArray notifs = r.optJSONArray("notifications");
            JSONArray anns = r.optJSONArray("announcements");
            int total = (notifs == null ? 0 : notifs.length())
                    + (anns == null ? 0 : anns.length());
            if (total == 0) {
                list.addView(Ui.text(this, "لا إشعارات مرسلة بعد", 13,
                        Ui.bold(this), Ui.MUTED));
                return;
            }
            historyRows(col, list, notifs, "notifications", "إشعار");
            historyRows(col, list, anns, "announcements", "إعلان");
        });
    }

    private void historyRows(LinearLayout col, LinearLayout list,
                             JSONArray rows, String kind, String kindLabel) {
        if (rows == null) return;
        long now = System.currentTimeMillis() / 1000L;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject m = rows.optJSONObject(i);
            if (m == null) continue;
            if (list.getChildCount() > 0) divider(list);
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            String title = m.optString("title");
            head.addView(Ui.text(this,
                    title.isEmpty() ? kindLabel : title, 14.5f,
                    Ui.black(this), Ui.INK),
                    new LinearLayout.LayoutParams(0,
                            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            long sched = m.optLong("scheduled_at", 0);
            String state = sched > now ? "مجدول"
                    : "announcements".equals(kind)
                            && m.optInt("enabled", 1) == 0 ? "مخفي"
                            : "أرسل";
            head.addView(chip(state, "أرسل".equals(state)));
            item.addView(head);
            String bodyText = m.optString("body");
            if (!bodyText.isEmpty()) {
                TextView b = Ui.text(this, bodyText, 13, Ui.med(this),
                        Ui.MUTED);
                LinearLayout.LayoutParams bP = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                bP.topMargin = Ui.dp(this, 4);
                item.addView(b, bP);
            }
            String when = fmtTs(sched > now ? sched : m.optLong("ts"));
            String wilaya = m.optString("wilaya", "");
            TextView meta = Ui.text(this, kindLabel + " · " + when
                    + (wilaya.isEmpty() ? "" : " · ولاية " + wilaya),
                    11.5f, Ui.med(this), Ui.FAINT);
            LinearLayout.LayoutParams mP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            mP.topMargin = Ui.dp(this, 5);
            item.addView(meta, mP);
            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            TextView del = adminPill("حذف", false);
            long id = m.optLong("id");
            del.setOnClickListener(v -> {
                del.setText("تأكيد الحذف");
                del.setOnClickListener(v2 -> Stats.deleteHistory(
                        this, kind, id, (r, err) -> {
                            Toast.makeText(this, err == null
                                    ? "حذف من السجل" : "تعذر الحذف",
                                    Toast.LENGTH_SHORT).show();
                            if (err == null) dashFill(col);
                        }));
            });
            actions.addView(del);
            LinearLayout.LayoutParams aP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            aP.topMargin = Ui.dp(this, 8);
            item.addView(actions, aP);
            list.addView(item);
        }
    }

    private boolean adminBannerOn = true;

    /** شريط إعلان الرئيسية: معاينة سوداء ونص وولاية وإظهار، كيما الوجبات. */
    private void adminAnnouncements(LinearLayout col) {
        if (!adminAllowed()) { emptySmall(col, "غير متاح"); return; }
        section(col, "شريط إعلان الرئيسية", "");
        LinearLayout box = whiteCard();
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 14),
                Ui.dp(this, 16), Ui.dp(this, 14));
        View strip = announcementStrip();
        if (strip != null) {
            box.addView(strip);
            TextView cur = Ui.text(this, "الشريط الحالي في الرئيسية",
                    11.5f, Ui.bold(this), Ui.FAINT);
            LinearLayout.LayoutParams curP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            curP.topMargin = Ui.dp(this, 6);
            box.addView(cur, curP);
        }
        EditText title = adminTextField("عنوان الإعلان", 1);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.topMargin = Ui.dp(this, 12);
        box.addView(title, tp);
        EditText body = adminTextField("نص الإعلان", 3);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(this, 10);
        box.addView(body, bp);
        EditText wilaya = adminTextField(
                "رقم الولاية المستهدفة، فارغ يعني كل الولايات", 1);
        wilaya.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        wp.topMargin = Ui.dp(this, 10);
        box.addView(wilaya, wp);
        LinearLayout toggleRow = new LinearLayout(this);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout toggleTexts = new LinearLayout(this);
        toggleTexts.setOrientation(LinearLayout.VERTICAL);
        toggleTexts.addView(Ui.text(this, "إظهار الشريط", 14,
                Ui.bold(this), Ui.INK));
        toggleTexts.addView(Ui.text(this, "يظهر في أعلى شاشة الرئيسية",
                11.5f, Ui.med(this), Ui.FAINT));
        toggleRow.addView(toggleTexts, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView toggle = chip(adminBannerOn ? "مفعّل" : "معطّل",
                adminBannerOn);
        toggle.setOnClickListener(v -> {
            adminBannerOn = !adminBannerOn;
            dashFill(col);
        });
        Ui.press(toggle);
        toggleRow.addView(toggle);
        LinearLayout.LayoutParams trP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        trP.topMargin = Ui.dp(this, 14);
        box.addView(toggleRow, trP);
        TextView send = adminButton("حفظ الإعلان");
        send.setOnClickListener(v -> {
            send.setEnabled(false);
            Stats.publishAnnouncement(this,
                    title.getText().toString().trim(),
                    body.getText().toString().trim(),
                    wilaya.getText().toString().trim(), adminBannerOn,
                    (r, err) -> {
                        send.setEnabled(true);
                        if (err != null) {
                            Toast.makeText(this, "تعذر حفظ الإعلان",
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(this, "حفظ الإعلان",
                                    Toast.LENGTH_SHORT).show();
                            Stats.fetchAnnouncements(this, (r2, err2) -> {
                                JSONArray srv = Stats.announcementsOf(r2);
                                if (srv.length() > 0) announcements = srv;
                                dashFill(col);
                            });
                        }
                    });
        });
        box.addView(send);
        col.addView(box);
    }

    /**
     * رسائل الدعم كيما مسؤول وجبات الجامعة: محادثة كاملة، رد يوصل
     * صاحب الرسالة، تعليم مقروءة، حذف، عمليات جماعية، عرض المزيد.
     * هوية المرسل (اسم/رقم تسجيل/ولاية) محجوبة خادميا: المرسل
     * مجهول في القائمة، والكشف بزر يعيد إدخال كلمة مرور المسؤول
     * ويتحقق عند الخادم ويسجل، والمسيء يحظر من رسالته.
     */
    private void adminSupport(LinearLayout col) {
        if (!adminAllowed()) { emptySmall(col, "غير متاح"); return; }
        section(col, "رسائل الدعم", "");
        LinearLayout card = whiteCard();
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 12),
                Ui.dp(this, 16), Ui.dp(this, 12));
        card.addView(Ui.text(this,
                "المرسل يظهر مجهولا: هويته محجوبة عند الخادم، ولا تكشفها إلا عند الحاجة أو الإساءة بإعادة إدخال كلمة مرورك، وكل كشف يسجل. الرد يوصل صاحب الرسالة في قسم الدعم عنده.",
                12, Ui.med(this), Ui.MUTED));
        LinearLayout bulk = new LinearLayout(this);
        bulk.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bulkP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bulkP.topMargin = Ui.dp(this, 12);
        card.addView(bulk, bulkP);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        card.addView(list);
        list.addView(Ui.text(this, "جاري جلب الرسائل", 13, Ui.bold(this),
                Ui.MUTED));
        TextView refresh = adminGhostButton("تحديث الرسائل");
        refresh.setOnClickListener(v -> dashFill(col));
        card.addView(refresh);
        col.addView(card);
        loadAdminSupport(col, bulk, list, 0, false);
    }

    private void loadAdminSupport(LinearLayout col, LinearLayout bulk,
                                  LinearLayout list, long offset,
                                  boolean append) {
        Stats.fetchSupportPage(this, offset, (r, err) -> {
            if (!adminAllowed()) return;
            JSONArray rows = r == null ? null : r.optJSONArray("support");
            if (err != null || rows == null) {
                if (!append) {
                    list.removeAllViews();
                    list.addView(Ui.text(this, "تعذر جلب الرسائل", 13,
                            Ui.bold(this), Ui.MUTED));
                } else {
                    Toast.makeText(this, "تعذر جلب المزيد",
                            Toast.LENGTH_SHORT).show();
                }
                return;
            }
            if (!append) {
                list.removeAllViews();
                renderSupportBulk(col, bulk, r.optLong("unread", 0),
                        r.optLong("total", rows.length()));
                if (rows.length() == 0) {
                    list.addView(Ui.text(this, "لا رسائل دعم بعد", 13,
                            Ui.bold(this), Ui.MUTED));
                    return;
                }
                TextView head = Ui.text(this,
                        "غير مقروءة: " + r.optLong("unread", 0)
                                + " · المجموع: " + r.optLong("total", 0),
                        12, Ui.bold(this), Ui.FAINT);
                list.addView(head);
            }
            for (int i = 0; i < rows.length(); i++) {
                JSONObject m = rows.optJSONObject(i);
                if (m != null) list.addView(supportItem(col, m));
            }
            if (r.optBoolean("hasMore", false)) {
                long next = r.optLong("nextOffset", -1);
                TextView more = adminGhostButton("عرض المزيد من الرسائل");
                more.setOnClickListener(v -> {
                    list.removeView(more);
                    loadAdminSupport(col, bulk, list, next, true);
                });
                list.addView(more);
            }
        });
    }

    private void renderSupportBulk(LinearLayout col, LinearLayout bulk,
                                   long unread, long total) {
        bulk.removeAllViews();
        if (total == 0) return;
        String[][] actions = {
                {"تعليم الكل كمقروءة", "read", "unread"},
                {"حذف المقروءة", "delete", "read"},
                {"حذف كل الرسائل", "delete", "all"},
        };
        for (String[] a : actions) {
            TextView pill = adminPill(a[0], false);
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            pp.topMargin = Ui.dp(this, 6);
            pill.setLayoutParams(pp);
            pill.setOnClickListener(v -> {
                if ("delete".equals(a[1])
                        && !pill.getText().toString().startsWith("تأكيد")) {
                    pill.setText("تأكيد: " + a[0]);
                    return;
                }
                pill.setEnabled(false);
                Stats.supportBulk(this, a[1], a[2], (r, err) -> {
                    Toast.makeText(this, err == null
                            ? "تم تنفيذ العملية" : "تعذر تنفيذ العملية",
                            Toast.LENGTH_SHORT).show();
                    adminStats = null;
                    adminStatsError = null;
                    dashFill(col);
                });
            });
            bulk.addView(pill);
        }
    }

    private LinearLayout supportItem(LinearLayout col, JSONObject m) {
        long id = m.optLong("id");
        boolean read = m.optBoolean("read", false);
        boolean canReply = m.optBoolean("canReply", false);
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
        divider(item);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        headP.topMargin = Ui.dp(this, 12);
        head.setLayoutParams(headP);
        // الهوية محجوبة خادميا ولا توجد في هذه القائمة أصلا:
        // المرسل مجهول دائما هنا، والكشف بزر مقفل بكلمة المرور
        // يعاد إدخالها ويتحقق عند الخادم ويسجل كل كشف.
        boolean hasIdentity = m.optBoolean("hasIdentity", false);
        boolean canBlock = m.optBoolean("canBlock", hasIdentity);
        long revealCount = m.optLong("revealCount", 0);
        boolean senderBlocked = m.optBoolean("senderBlocked", false);
        TextView senderTitle = Ui.text(this, "طالب مجهول",
                14.5f, Ui.black(this), Ui.MUTED);
        head.addView(senderTitle,
                new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (senderBlocked) head.addView(chip("محظور", true));
        if (!read) head.addView(chip("جديدة", true));
        item.addView(head);
        TextView whoView = Ui.text(this, hasIdentity
                ? "الهوية محجوبة عند الخادم"
                        + (revealCount > 0
                                ? " · كشفت " + revealCount + " مرة" : "")
                : "لا هوية مرفقة بهذه الرسالة",
                12.5f, Ui.bold(this), Ui.MUTED);
        whoView.setTextIsSelectable(true);
        LinearLayout.LayoutParams whoP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        whoP.topMargin = Ui.dp(this, 4);
        item.addView(whoView, whoP);
        if (hasIdentity) {
            LinearLayout revealRow = new LinearLayout(this);
            revealRow.setOrientation(LinearLayout.HORIZONTAL);
            revealRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView reveal = adminPill("كشف الهوية", false);
            revealRow.addView(reveal);
            LinearLayout.LayoutParams revealP =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
            revealP.topMargin = Ui.dp(this, 8);
            item.addView(revealRow, revealP);
            reveal.setOnClickListener(v -> {
                // قفل الكشف: كلمة مرور المسؤول تعاد إدخالها هنا
                // وتتحقق عند الخادم، لا تكفي جلسة القسم المفتوحة.
                revealRow.removeAllViews();
                EditText pw = adminTextField("كلمة مرور المسؤول", 1);
                pw.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType
                                .TYPE_TEXT_VARIATION_PASSWORD);
                revealRow.addView(pw, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                TextView confirm = adminPill("تأكيد الكشف", true);
                LinearLayout.LayoutParams confirmP =
                        new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT);
                confirmP.setMarginStart(Ui.dp(this, 8));
                confirm.setLayoutParams(confirmP);
                revealRow.addView(confirm);
                confirm.setOnClickListener(v2 -> {
                    String password = pw.getText().toString();
                    if (password.isEmpty()) {
                        Toast.makeText(this, "أدخل كلمة مرورك أولا",
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    confirm.setEnabled(false);
                    confirm.setText("جاري الكشف");
                    Stats.revealSupport(this, id, password, (r, err) -> {
                        if (err != null || r == null) {
                            confirm.setEnabled(true);
                            confirm.setText("تأكيد الكشف");
                            Toast.makeText(this,
                                    "reveal_auth".equals(err)
                                            ? "كلمة المرور غير صحيحة"
                                            : "تعذر كشف الهوية",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        String name = r.optString("senderName", "").trim();
                        String reg = r.optString("senderReg", "").trim();
                        String wilaya = r.optString("senderWilaya", "")
                                .trim();
                        if (!name.isEmpty()) {
                            senderTitle.setText(name);
                            senderTitle.setTextColor(Ui.INK);
                        }
                        StringBuilder who = new StringBuilder();
                        if (!reg.isEmpty())
                            who.append("رقم التسجيل ").append(reg);
                        if (!wilaya.isEmpty()) {
                            if (who.length() > 0) who.append(" · ");
                            who.append("الولاية ").append(wilaya);
                        }
                        if (who.length() == 0)
                            who.append("لا حقول هوية مخزنة");
                        who.append(" · كشفت ")
                                .append(r.optLong("revealCount", 1))
                                .append(" مرة، والكشف مسجل");
                        whoView.setText(who.toString());
                        revealRow.removeAllViews();
                        revealRow.addView(Ui.text(this,
                                "الهوية مكشوفة في هذه الشاشة فقط، "
                                        + "وتحجب من جديد عند تحديث القائمة.",
                                11.5f, Ui.med(this), Ui.FAINT));
                    });
                });
            });
        }
        String version = m.optString("version", "");
        TextView when = Ui.text(this, fmtTs(m.optLong("ts"))
                + (version.isEmpty() ? "" : " · النسخة " + version),
                11.5f, Ui.med(this), Ui.FAINT);
        LinearLayout.LayoutParams whenP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        whenP.topMargin = Ui.dp(this, 5);
        item.addView(when, whenP);
        TextView text = Ui.text(this, m.optString("text"), 14.5f,
                Ui.med(this), Ui.INK);
        text.setTextIsSelectable(true);
        LinearLayout.LayoutParams textP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        textP.topMargin = Ui.dp(this, 7);
        item.addView(text, textP);
        JSONArray replies = m.optJSONArray("replies");
        if (replies != null)
            for (int i = 0; i < replies.length(); i++) {
                JSONObject rep = replies.optJSONObject(i);
                if (rep == null) continue;
                boolean fromAdmin = "admin".equals(rep.optString("from"));
                item.addView(supportBubble(
                        fromAdmin ? "ردك" : "متابعة الطالب",
                        rep.optString("text"), rep.optLong("ts"), fromAdmin));
            }
        if (canReply) {
            EditText replyBox = adminTextField("اكتب الرد لصاحب الرسالة", 2);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rp.topMargin = Ui.dp(this, 10);
            item.addView(replyBox, rp);
            TextView sendReply = adminPill("إرسال الرد", true);
            LinearLayout.LayoutParams srP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            srP.topMargin = Ui.dp(this, 8);
            sendReply.setLayoutParams(srP);
            sendReply.setOnClickListener(v -> {
                String reply = replyBox.getText().toString().trim();
                if (reply.isEmpty()) {
                    Toast.makeText(this, "اكتب الرد أولا",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                sendReply.setEnabled(false);
                sendReply.setText("جاري الإرسال");
                Stats.replySupport(this, id, reply, (r, err) -> {
                    Toast.makeText(this, err == null
                            ? "وصل الرد لصاحب الرسالة"
                            : "تعذر إرسال الرد", Toast.LENGTH_LONG).show();
                    adminStats = null;
                    adminStatsError = null;
                    dashFill(col);
                });
            });
            item.addView(sendReply);
        } else {
            TextView noChannel = Ui.text(this,
                    "رسالة قبل تفعيل الردود، لا قناة رد لها.", 12,
                    Ui.med(this), Ui.FAINT);
            LinearLayout.LayoutParams ncP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            ncP.topMargin = Ui.dp(this, 8);
            item.addView(noChannel, ncP);
        }
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        TextView mark = adminPill(read ? "تعليم كغير مقروءة"
                : "تعليم كمقروءة", !read);
        mark.setOnClickListener(v -> {
            mark.setEnabled(false);
            Stats.supportRead(this, id, !read, (r, err) -> {
                adminStats = null;
                adminStatsError = null;
                dashFill(col);
            });
        });
        actions.addView(mark);
        if (canBlock) {
            TextView block = adminPill(senderBlocked
                    ? "رفع الحظر" : "حظر المرسل", false);
            LinearLayout.LayoutParams blockP =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
            blockP.setMarginStart(Ui.dp(this, 8));
            block.setLayoutParams(blockP);
            block.setOnClickListener(v -> {
                if (!senderBlocked
                        && !"تأكيد الحظر".contentEquals(block.getText())) {
                    block.setText("تأكيد الحظر");
                    return;
                }
                block.setEnabled(false);
                Stats.supportBlock(this, id, !senderBlocked, (r, err) -> {
                    Toast.makeText(this, err == null
                            ? (senderBlocked ? "رفع الحظر عن المرسل"
                                    : "حظر المرسل من الدعم")
                            : "تعذر تنفيذ الحظر",
                            Toast.LENGTH_SHORT).show();
                    adminStats = null;
                    adminStatsError = null;
                    dashFill(col);
                });
            });
            actions.addView(block);
        }
        TextView del = adminPill("حذف", false);
        LinearLayout.LayoutParams delP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        delP.setMarginStart(Ui.dp(this, 8));
        del.setLayoutParams(delP);
        del.setOnClickListener(v -> {
            if (!"تأكيد الحذف".contentEquals(del.getText())) {
                del.setText("تأكيد الحذف");
                return;
            }
            del.setEnabled(false);
            Stats.supportDelete(this, id, (r, err) -> {
                Toast.makeText(this, err == null
                        ? "حذفت رسالة الدعم" : "تعذر الحذف",
                        Toast.LENGTH_SHORT).show();
                adminStats = null;
                adminStatsError = null;
                dashFill(col);
            });
        });
        actions.addView(del);
        LinearLayout.LayoutParams actP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        actP.topMargin = Ui.dp(this, 10);
        item.addView(actions, actP);
        return item;
    }

    /** دعم الطالب: خدمات الاعتراض والتجديد والوصل، ومسودة محلية. */
    private View supportBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout list = whiteCard();
        addRow(list, Icons.PEN, "طلب اعتراض", "نقطة امتحان أو تقييم مستمر",
                "", false)
                .setOnClickListener(v -> subScreen("طلب اعتراض", recoursBody()));
        addRow(list, Icons.BUILDING, "تجديد الإقامة",
                Services.residenceName(Services.residence(this)), "", false)
                .setOnClickListener(v -> subScreen("تجديد الإقامة", renewBody()));
        addRow(list, Icons.FILE, "وصل التسجيل", "", "", false)
                .setOnClickListener(v -> openUrl(Services.quittanceUrl(this)));
        addRow(list, Icons.BUILDING, "PMS", "", "", false)
                .setOnClickListener(v -> subScreen("PMS", campusBody()));
        addRow(list, Icons.FOOD, "الوجبات", "", "", true)
                .setOnClickListener(v -> subScreen("الوجبات", mealsBody()));
        col.addView(list);
        section(col, "رسالة دعم", "");
        LinearLayout box = whiteCard();
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 14),
                Ui.dp(this, 16), Ui.dp(this, 14));
        EditText input = adminTextField("اكتب رسالتك", 3);
        android.content.SharedPreferences prefs =
                getSharedPreferences("upp_support", MODE_PRIVATE);
        String draft = Store.cached(this, "supportDraft");
        if (draft == null) {
            draft = prefs.getString("draft", "");
            if (!draft.isEmpty()) Store.put(this, "supportDraft", draft);
        }
        prefs.edit().remove("draft").apply();
        input.setText(draft == null ? "" : draft);
        box.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        // تنبيه واضح قبل الإرسال: الرسالة تظهر مجهولة للمسؤول،
        // لكن الهوية ترفق دائما محجوبة عند الخادم ولا تكشف إلا
        // عند الحاجة أو الإساءة بكلمة مرور المسؤول ويسجل الكشف.
        TextView idNote = Ui.text(this,
                "تصل رسالتك للمسؤول بلا اسم ظاهر، لكن اسمك ورقم تسجيلك وولايتك ترفق محجوبة عند الخادم. لا يكشفها المسؤول إلا عند الحاجة أو الإساءة، وبعد إعادة إدخال كلمة مروره، ويسجل كل كشف.",
                12, Ui.med(this), Ui.FAINT);
        LinearLayout.LayoutParams idNoteP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        idNoteP.topMargin = Ui.dp(this, 12);
        box.addView(idNote, idNoteP);
        TextView save = adminButton("إرسال الرسالة");
        save.setOnClickListener(v -> {
            String text = input.getText().toString().trim();
            if (text.isEmpty()) {
                Toast.makeText(this, "اكتب رسالتك أولا", Toast.LENGTH_SHORT).show();
                return;
            }
            save.setText("جاري الإرسال");
            Stats.sendSupport(this, text, (r, err) -> {
                save.setText("إرسال الرسالة");
                if (err != null) {
                    Store.put(this, "supportDraft", text);
                    Toast.makeText(this, "blocked".equals(err)
                            ? "حظرك المسؤول من رسائل الدعم"
                            : "تعذر الإرسال، حفظت كمسودة",
                            Toast.LENGTH_LONG).show();
                } else {
                    Store.remove(this, "supportDraft");
                    input.setText("");
                    Toast.makeText(this, "وصلت رسالتك، والرد يظهر في محادثاتي", Toast.LENGTH_LONG).show();
                }
            });
        });
        box.addView(save);
        TextView note = Ui.text(this,
                "إذا رد المسؤول تجد الرد هنا في محادثاتي.",
                12, Ui.med(this), Ui.FAINT);
        LinearLayout.LayoutParams noteP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        noteP.topMargin = Ui.dp(this, 10);
        box.addView(note, noteP);
        col.addView(box);
        section(col, "محادثاتي", "");
        LinearLayout convCard = whiteCard();
        convCard.setPadding(Ui.dp(this, 16), Ui.dp(this, 12),
                Ui.dp(this, 16), Ui.dp(this, 12));
        LinearLayout convBox = new LinearLayout(this);
        convBox.setOrientation(LinearLayout.VERTICAL);
        convCard.addView(convBox);
        col.addView(convCard);
        renderMySupport(col, convBox);
        return col;
    }

    /** محادثات الطالب وردود المسؤول ومتابعة، كيما وجبات الجامعة. */
    private void renderMySupport(LinearLayout col, LinearLayout convBox) {
        convBox.removeAllViews();
        if (!Stats.hasSupportThreads(this)) {
            convBox.addView(Ui.text(this, "لا محادثات بعد", 13,
                    Ui.bold(this), Ui.MUTED));
            return;
        }
        convBox.addView(Ui.text(this, "جاري جلب المحادثات", 13,
                Ui.bold(this), Ui.MUTED));
        Stats.fetchMySupport(this, (r, err) -> {
            convBox.removeAllViews();
            JSONArray convs = r == null ? null
                    : r.optJSONArray("conversations");
            if (err != null || convs == null) {
                convBox.addView(Ui.text(this, "تعذر جلب المحادثات", 13,
                        Ui.bold(this), Ui.MUTED));
                TextView retry = adminGhostButton("إعادة المحاولة");
                retry.setOnClickListener(v -> renderMySupport(col, convBox));
                convBox.addView(retry);
                return;
            }
            if (convs.length() == 0) {
                convBox.addView(Ui.text(this, "لا محادثات بعد", 13,
                        Ui.bold(this), Ui.MUTED));
                return;
            }
            for (int i = 0; i < convs.length(); i++) {
                JSONObject conv = convs.optJSONObject(i);
                if (conv == null) continue;
                long id = conv.optLong("id");
                LinearLayout item = new LinearLayout(this);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
                if (i > 0) divider(item);
                TextView mine = Ui.text(this, conv.optString("text"),
                        14.5f, Ui.bold(this), Ui.INK);
                mine.setTextIsSelectable(true);
                LinearLayout.LayoutParams mineP =
                        new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT);
                mineP.topMargin = Ui.dp(this, i > 0 ? 12 : 0);
                item.addView(mine, mineP);
                TextView when = Ui.text(this, fmtTs(conv.optLong("ts")),
                        11.5f, Ui.med(this), Ui.FAINT);
                item.addView(when);
                JSONArray replies = conv.optJSONArray("replies");
                boolean hasAdmin = false;
                if (replies != null)
                    for (int j = 0; j < replies.length(); j++) {
                        JSONObject rep = replies.optJSONObject(j);
                        if (rep == null) continue;
                        boolean fromAdmin = "admin".equals(
                                rep.optString("from"));
                        if (fromAdmin) hasAdmin = true;
                        item.addView(supportBubble(
                                fromAdmin ? "رد المسؤول" : "متابعتك",
                                rep.optString("text"), rep.optLong("ts"),
                                fromAdmin));
                    }
                if (!hasAdmin) {
                    TextView wait = Ui.text(this, "بانتظار رد المسؤول",
                            12, Ui.med(this), Ui.FAINT);
                    LinearLayout.LayoutParams waitP =
                            new LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT);
                    waitP.topMargin = Ui.dp(this, 8);
                    item.addView(wait, waitP);
                }
                TextView followNote = Ui.text(this,
                        "متابعتك تظهر مجهولة، وهويتك ترفق محجوبة عند الخادم ولا تكشف إلا عند الحاجة أو الإساءة بكلمة مرور المسؤول، ويسجل كل كشف.",
                        11.5f, Ui.med(this), Ui.FAINT);
                LinearLayout.LayoutParams followNoteP =
                        new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT);
                followNoteP.topMargin = Ui.dp(this, 10);
                item.addView(followNote, followNoteP);
                EditText follow = adminTextField("اكتب متابعة", 2);
                LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                fp.topMargin = Ui.dp(this, 10);
                item.addView(follow, fp);
                TextView sendFollow = adminPill("إرسال المتابعة", true);
                LinearLayout.LayoutParams sfP = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                sfP.topMargin = Ui.dp(this, 8);
                sendFollow.setLayoutParams(sfP);
                sendFollow.setOnClickListener(v -> {
                    String text = follow.getText().toString().trim();
                    if (text.isEmpty()) {
                        Toast.makeText(this, "اكتب المتابعة أولا",
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    sendFollow.setEnabled(false);
                    Stats.followUpSupport(this, id, text, (r2, err2) -> {
                        Toast.makeText(this, err2 == null
                                ? "وصلت متابعتك"
                                : "blocked".equals(err2)
                                        ? "حظرك المسؤول من رسائل الدعم"
                                        : "تعذر إرسال المتابعة",
                                Toast.LENGTH_SHORT).show();
                        renderMySupport(col, convBox);
                    });
                });
                item.addView(sendFollow);
                convBox.addView(item);
            }
        });
    }

    // ================= ملفي الشامل: تنظيم الأصلي بهوية الوجبات =================
    // ترويسة + تبويبات (تبرئة/ديون وغيابات/عطل/جدولي/بطاقات وطلبات/أخبار رسمية)

    private View emptyState(String title, String sub, boolean green) {
        LinearLayout card = whiteCard();
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(Ui.dp(this, 18), Ui.dp(this, 24), Ui.dp(this, 18), Ui.dp(this, 22));
        FrameLayout ic = new FrameLayout(this);
        Icons check = new Icons(this, Icons.CHECK,
                green ? Color.rgb(46, 125, 79) : Ui.MUTED, 2.2f);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 26));
        ip.gravity = Gravity.CENTER;
        ic.addView(check, ip);
        card.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)));
        TextView t = Ui.text(this, title, 16.5f, Ui.black(this),
                green ? Color.rgb(46, 125, 79) : Ui.INK);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.topMargin = Ui.dp(this, 10);
        card.addView(t, tp);
        if (sub != null && !sub.isEmpty()) {
            TextView d = Ui.text(this, sub, 12.5f, Ui.med(this), Ui.FAINT);
            d.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dp.topMargin = Ui.dp(this, 3);
            card.addView(d, dp);
        }
        return card;
    }

    private LinearLayout svcCard(int icon, String name, String status) {
        LinearLayout card = whiteCard();
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 16));
        FrameLayout tile = beigeTile(icon, 46, 23);
        card.addView(tile, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
        TextView n = Ui.text(this, name, 15, Ui.black(this), Ui.INK);
        n.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        np.topMargin = Ui.dp(this, 9);
        card.addView(n, np);
        String st = status == null || status.isEmpty() ? "غير محددة" : cleanVal(status);
        int bg = Ui.BEIGE, fg = Ui.MUTED;
        if (st.contains("مصادق") || st.contains("مقبول") || st.contains("مسدد")) {
            bg = Ui.GREEN_BG; fg = Ui.GREEN_FG;
        } else if (st.contains("مرفوض")) {
            bg = Ui.RED_BG; fg = Ui.RED;
        } else if (st.contains("انتظار") || st.contains("معالج")) {
            bg = Ui.AMBER_BG; fg = Ui.AMBER_FG;
        }
        TextView s = Ui.text(this, st, 12, Ui.bold(this), fg);
        s.setBackground(Ui.card(bg, 0, 999, this));
        s.setPadding(Ui.dp(this, 11), Ui.dp(this, 2), Ui.dp(this, 11), Ui.dp(this, 2));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = Ui.dp(this, 7);
        card.addView(s, sp);
        return card;
    }

    private View quitusPanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int qp = Services.quitusPercent(this);
        LinearLayout card = whiteCard();
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(Ui.dp(this, 18), Ui.dp(this, 24), Ui.dp(this, 18), Ui.dp(this, 20));
        FrameLayout ring = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable rd =
                new android.graphics.drawable.GradientDrawable();
        rd.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        rd.setColor(Ui.CARD);
        rd.setStroke(Ui.dp(this, 13), qp >= 100 ? Color.rgb(46, 125, 79) : Ui.BEIGE);
        ring.setBackground(rd);
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        TextView pct = Ui.text(this, qp >= 0 ? qp + "%" : "--%", 32, Ui.black(this), Ui.INK);
        pct.setGravity(Gravity.CENTER);
        center.addView(pct);
        TextView cap = Ui.text(this, "نسبة التبرئة", 12.5f, Ui.bold(this), Ui.FAINT);
        cap.setGravity(Gravity.CENTER);
        center.addView(cap);
        FrameLayout.LayoutParams ctp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        ctp.gravity = Gravity.CENTER;
        ring.addView(center, ctp);
        card.addView(ring, new LinearLayout.LayoutParams(Ui.dp(this, 168), Ui.dp(this, 168)));
        TextView t = Ui.text(this, "بطاقة التبرئة الجامعية", 18.5f, Ui.black(this), Ui.INK);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.topMargin = Ui.dp(this, 16);
        card.addView(t, tp);
        TextView d = Ui.text(this, "تلخص نسبة تصفية حساباتك لدى مختلف خدمات الجامعة.",
                12.5f, Ui.med(this), Ui.FAINT);
        d.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dp.topMargin = Ui.dp(this, 4);
        card.addView(d, dp);
        LinearLayout legend = new LinearLayout(this);
        legend.setOrientation(LinearLayout.HORIZONTAL);
        legend.setGravity(Gravity.CENTER);
        String[][] lg = {{"مقبولة", "46,125,79"}, {"مرفوضة", "198,40,40"},
                {"قيد الانتظار", "217,164,0"}};
        for (String[] e : lg) {
            String[] rgb = e[1].split(",");
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            View dot = new View(this);
            android.graphics.drawable.GradientDrawable dd =
                    new android.graphics.drawable.GradientDrawable();
            dd.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            dd.setColor(Color.rgb(Integer.parseInt(rgb[0]), Integer.parseInt(rgb[1]),
                    Integer.parseInt(rgb[2])));
            LinearLayout.LayoutParams dotP = new LinearLayout.LayoutParams(
                    Ui.dp(this, 9), Ui.dp(this, 9));
            dotP.setMarginEnd(Ui.dp(this, 5));
            item.addView(dot, dotP);
            item.addView(Ui.text(this, e[0], 12.5f, Ui.bold(this), Ui.MUTED));
            LinearLayout.LayoutParams itemP = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            itemP.setMarginStart(Ui.dp(this, 9));
            itemP.setMarginEnd(Ui.dp(this, 9));
            legend.addView(item, itemP);
        }
        LinearLayout.LayoutParams lgP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lgP.topMargin = Ui.dp(this, 14);
        card.addView(legend, lgP);
        col.addView(card);

        JSONObject quitus = Services.obj(this, "quitus");
        String[][] items = {
                {"sit_dep", "القسم", String.valueOf(Icons.BUILDING)},
                {"sit_bf", "مكتبة الكلية", String.valueOf(Icons.BOOK)},
                {"sit_bc", "المكتبة المركزية", String.valueOf(Icons.BUILDING)},
                {"sit_ru", "الإقامة", String.valueOf(Icons.HOME)},
                {"sit_brs", "خدمة المنحة", String.valueOf(Icons.WALLET)}};
        for (int i = 0; i < items.length; i += 2) {
            View a = svcCard(Integer.parseInt(items[i][2]), items[i][1],
                    quitusStatus(quitus, items[i][0]));
            if (i + 1 < items.length) {
                grid2(col, a, svcCard(Integer.parseInt(items[i + 1][2]), items[i + 1][1],
                        quitusStatus(quitus, items[i + 1][0])), 12);
            } else {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams pa = new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                pa.setMarginEnd(Ui.dp(this, 6));
                row.addView(a, pa);
                row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                rp.topMargin = Ui.dp(this, 12);
                col.addView(row, rp);
            }
        }
        return col;
    }

    private String quitusStatus(JSONObject quitus, String key) {
        JSONObject item = quitus.optJSONObject(key);
        if (item != null) return Store.pick(item, "statut", "status", "etat");
        return quitus.optString(key);
    }

    private View debtsPanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        section(col, "الديون المالية", "");
        JSONArray dettes = Services.rows(this, "dettes");
        if (dettes.length() == 0) {
            col.addView(emptyState("لا توجد ديون", "وضعك المالي سليم تماما", true));
        } else {
            LinearLayout list = whiteCard();
            boolean[] first = {true};
            for (int i = 0; i < Math.min(dettes.length(), 20); i++) {
                JSONObject o = dettes.optJSONObject(i);
                if (o != null) jsonRows(list, o, first);
            }
            if (first[0]) addRow(list, -1, "لا ديون مسجلة", "", "", true);
            col.addView(list);
        }
        section(col, "الغيابات", "");
        JSONArray abs = Services.rows(this, "absences");
        if (abs.length() == 0) {
            col.addView(emptyState("لا توجد غيابات مسجلة", "", false));
        } else {
            LinearLayout list = whiteCard();
            boolean[] first = {true};
            for (int i = 0; i < Math.min(abs.length(), 20); i++) {
                JSONObject o = abs.optJSONObject(i);
                if (o != null) jsonRows(list, o, first);
            }
            if (first[0]) addRow(list, -1, "لا غيابات مسجلة", "", "", true);
            col.addView(list);
        }
        section(col, "الاستبعادات", "");
        JSONArray exc = Services.rows(this, "exclusions");
        if (exc.length() == 0) {
            col.addView(emptyState("لا توجد قرارات استبعاد", "", false));
        } else {
            LinearLayout list = whiteCard();
            boolean[] first = {true};
            for (int i = 0; i < Math.min(exc.length(), 20); i++) {
                JSONObject o = exc.optJSONObject(i);
                if (o != null) jsonRows(list, o, first);
            }
            if (first[0]) addRow(list, -1, "لا إقصاءات مسجلة", "", "", true);
            col.addView(list);
        }
        return col;
    }

    private View leavePanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONArray conges = Services.rows(this, "conges");
        if (conges.length() == 0) {
            col.addView(emptyState("لا عطلة أكاديمية مسجلة",
                    "تظهر هنا العطل المصادق عليها إن وجدت", false));
        } else {
            LinearLayout list = whiteCard();
            boolean[] first = {true};
            for (int i = 0; i < Math.min(conges.length(), 20); i++) {
                JSONObject o = conges.optJSONObject(i);
                if (o != null) jsonRows(list, o, first);
            }
            if (first[0]) addRow(list, -1, "لا عطلة أكاديمية مسجلة", "", "", true);
            col.addView(list);
        }
        return col;
    }

    private View schedPanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        section(col, "اختر اليوم", "");
        int today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1;
        final int[] selDay = {today >= 0 && today <= 4 ? today : 0};
        LinearLayout days = new LinearLayout(this);
        days.setOrientation(LinearLayout.HORIZONTAL);
        int[] dayIcons = {Icons.SUN, Icons.SUN, Icons.CLOCK, Icons.CLOCK, Icons.MOON};
        TextView[] dayBtns = new TextView[5];
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        Runnable render = () -> {
            for (int i = 0; i < 5; i++) {
                boolean on = i == selDay[0];
                dayBtns[i].setBackground(Ui.card(on ? Ui.INK : Ui.CARD,
                        on ? 0 : Ui.LINE, 18, this));
                dayBtns[i].setTextColor(on ? Ui.ON_INK : Ui.INK);
            }
            holder.removeAllViews();
            section(holder, "جدول " + Schedule.dayName(selDay[0]), "");
            List<Schedule.Seance> day = new ArrayList<>();
            for (Schedule.Seance s : Campus.pmsSchedule(this, 0))
                if (s.dayIdx == selDay[0]) day.add(s);
            holder.addView(timelineCard(day, true));
        };
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            TextView b = Ui.text(this, Schedule.dayName(i), 13.5f, Ui.black(this), Ui.INK);
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, Ui.dp(this, 13), 0, Ui.dp(this, 13));
            b.setOnClickListener(v -> { selDay[0] = idx; render.run(); });
            dayBtns[i] = b;
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) bp.setMarginStart(Ui.dp(this, 8));
            days.addView(b, bp);
        }
        col.addView(days);
        // مبدل السداسي
        LinearLayout sem = new LinearLayout(this);
        sem.setOrientation(LinearLayout.HORIZONTAL);
        sem.setBackground(Ui.card(Ui.BEIGE, 0, 16, this));
        sem.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        TextView[] semBtns = new TextView[2];
        String[] semNames = {"السداسي 3", "السداسي 4"};
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            TextView b = Ui.text(this, semNames[i], 14.5f, Ui.black(this), Ui.MUTED);
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
            b.setOnClickListener(v -> {
                for (int j = 0; j < 2; j++) {
                    boolean on = j == idx;
                    semBtns[j].setBackground(on ? Ui.card(Ui.CARD, 0, 12, this) : null);
                    semBtns[j].setTextColor(on ? Ui.INK : Ui.MUTED);
                }
            });
            semBtns[i] = b;
            sem.addView(b, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        semBtns[0].setBackground(Ui.card(Ui.CARD, 0, 12, this));
        semBtns[0].setTextColor(Ui.INK);
        LinearLayout.LayoutParams semP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        semP.topMargin = Ui.dp(this, 12);
        col.addView(sem, semP);
        col.addView(holder);
        render.run();
        return col;
    }

    private View cardsPanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout list = whiteCard();
        addRow(list, Icons.CARD, "بطاقة الطالب والإقامة", "البطاقتان الرسميتان", "", false)
                .setOnClickListener(v -> select(2));
        addRow(list, Icons.BUS, "بطاقة النقل وطلب النقل",
                Services.transportStatus(this), "", false)
                .setOnClickListener(v -> subScreen("النقل الحي", transportBody()));
        addRow(list, Icons.PEN, "طلب اعتراض", "اعتراض على نقطة", "", false)
                .setOnClickListener(v -> subScreen("طلب اعتراض", recoursBody()));
        addRow(list, Icons.FILE, "وصل التسجيل", "وصل حقوق التسجيل", "", false)
                .setOnClickListener(v -> openUrl(Services.quittanceUrl(this)));
        addRow(list, Icons.HOME, "تجديد الإقامة", "طلب تجديد الإيواء", "", true)
                .setOnClickListener(v -> subScreen("تجديد الإقامة", renewBody()));
        col.addView(list);
        section(col, "تسجيلاتي", "");
        col.addView(registrationsBody());
        return col;
    }

    private View newsPanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        rssSection(col, "إعلانات الكلية", "facultyRss");
        if (col.getChildCount() == 0)
            col.addView(emptyState("لا أخبار رسمية",
                    "إعلانات الكلية تظهر هنا عند نشرها", false));
        return col;
    }

    private View profileBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONObject card = Identity.currentCard(this);
        String filiere = Store.pick(card, "ofLlFiliereArabe");

        // ترويسة كيما الأصلي
        LinearLayout head = whiteCard();
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16));
        FrameLayout badge = new FrameLayout(this);
        Icons bic = new Icons(this, Icons.CARD, Ui.INK, 1.9f);
        FrameLayout.LayoutParams bip = new FrameLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28));
        bip.gravity = Gravity.CENTER;
        badge.addView(bic, bip);
        LinearLayout.LayoutParams badgeP = new LinearLayout.LayoutParams(
                Ui.dp(this, 56), Ui.dp(this, 56));
        badgeP.setMarginEnd(Ui.dp(this, 14));
        head.addView(badge, badgeP);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(Ui.text(this, "ملفي الشامل", 19, Ui.black(this), Ui.INK));
        titles.addView(Ui.text(this,
                "طالب جامعي" + (filiere.isEmpty() ? "" : " — " + filiere),
                12.5f, Ui.bold(this), Ui.FAINT));
        head.addView(titles, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        FrameLayout refresh = circleBtn(Icons.CLOCK);
        refresh.setOnClickListener(v -> {
            Toast.makeText(this, "جاري التحديث", Toast.LENGTH_SHORT).show();
            refreshAll();
        });
        head.addView(refresh);
        col.addView(head);

        // تبويبات
        String[] tabNames = {"التبرئة", "الديون والغيابات", "العطل الأكاديمية",
                "جدولي الرسمي", "البطاقات والطلبات", "أخبار رسمية"};
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(Ui.dp(this, 2), Ui.dp(this, 14), Ui.dp(this, 2), Ui.dp(this, 4));
        TextView[] btns = new TextView[tabNames.length];
        LinearLayout panelHolder = new LinearLayout(this);
        panelHolder.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams holderP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        holderP.topMargin = Ui.dp(this, 8);
        panelHolder.setLayoutParams(holderP);
        Runnable[] show = new Runnable[1];
        final int[] sel = {0};
        show[0] = () -> {
            for (int i = 0; i < btns.length; i++) {
                boolean on = i == sel[0];
                btns[i].setBackground(Ui.card(on ? Ui.INK : Ui.CARD,
                        on ? 0 : Ui.LINE, 999, this));
                btns[i].setTextColor(on ? Ui.ON_INK : Ui.MUTED);
            }
            panelHolder.removeAllViews();
            View panel;
            switch (sel[0]) {
                case 1: panel = debtsPanel(); break;
                case 2: panel = leavePanel(); break;
                case 3: panel = schedPanel(); break;
                case 4: panel = cardsPanel(); break;
                case 5: panel = newsPanel(); break;
                default: panel = quitusPanel();
            }
            panelHolder.addView(panel);
        };
        for (int i = 0; i < tabNames.length; i++) {
            final int idx = i;
            TextView b = Ui.text(this, tabNames[i], 13.5f, Ui.black(this), Ui.MUTED);
            b.setPadding(Ui.dp(this, 16), Ui.dp(this, 9), Ui.dp(this, 16), Ui.dp(this, 9));
            b.setOnClickListener(v -> { sel[0] = idx; show[0].run(); });
            btns[i] = b;
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) bp.setMarginStart(Ui.dp(this, 8));
            tabRow.addView(b, bp);
        }
        hs.addView(tabRow);
        col.addView(hs);
        col.addView(panelHolder);
        show[0].run();
        return col;
    }

    private View registrationsBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        JSONArray cards = Identity.cardsCached(this);
        java.util.List<JSONObject> regs = new java.util.ArrayList<>();
        for (int i = 0; i < cards.length(); i++) {
            JSONObject c = cards.optJSONObject(i);
            if (c != null) regs.add(c);
        }
        if (regs.isEmpty()) {
            emptySmall(col, refreshing ? "جاري الجلب" : "لا توجد تسجيلات");
            return col;
        }
        // الأحدث أولا بالسنة الجامعية، فالأولى هي التسجيل الحالي
        regs.sort((a, b) -> regYear(b).compareTo(regYear(a)));
        col.addView(regCard(regs.get(0), true));
        if (regs.size() > 1) {
            section(col, "التسجيلات السابقة", "");
            for (int i = 1; i < regs.size(); i++) {
                LinearLayout card = regCard(regs.get(i), false);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                cp.topMargin = Ui.dp(this, 10);
                card.setLayoutParams(cp);
                col.addView(card);
            }
        }
        return col;
    }

    private String regYear(JSONObject c) {
        return Store.pick(c, "anneeAcademiqueCode", "anneeAcademique",
                "codeAnneeAcademique", "anneeAcademiqueLibelle");
    }

    /** بطاقة تسجيل كاملة كيما بروغرس بهوية التطبيق: بلا رقم خام وبلا قص. */
    private LinearLayout regCard(JSONObject c, boolean current) {
        int fg = current ? Ui.ON_INK : Ui.INK;
        int sub = current ? Ui.WAVE_BEIGE : Ui.MUTED;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.card(current ? Ui.INK : Ui.CARD,
                current ? 0 : Ui.LINE, 24, this));
        card.setElevation(Ui.dp(this, 1.5f));
        card.setPadding(Ui.dp(this, 18), Ui.dp(this, 16),
                Ui.dp(this, 18), Ui.dp(this, 16));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        String year = regYear(c);
        if (!year.isEmpty()) head.addView(chip(year, !current));
        TextView tag = Ui.text(this, current ? "التسجيل الحالي" : "تسجيل سابق",
                12, Ui.bold(this), sub);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMarginStart(Ui.dp(this, 10));
        head.addView(tag, tp);
        card.addView(head);

        String cycle = Store.pick(c, "libelleLongArCycle", "cycleLibelleAr",
                "niveauLibelleLongAr", "niveauLibelleAr");
        String level = Store.pick(c, "niveauCode", "codeNiveau",
                "niveauLibelleCourtAr", "niveauLibelleCourt");
        if (!level.isEmpty() && level.equals(cycle)) level = "";
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams trp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        trp.topMargin = Ui.dp(this, 12);
        titleRow.setLayoutParams(trp);
        TextView title = Ui.text(this, cycle.isEmpty() ? "تسجيل جامعي" : cycle,
                21, Ui.black(this), fg);
        titleRow.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (!level.isEmpty()) {
            TextView lv = chip(level, !current);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(Ui.dp(this, 10));
            titleRow.addView(lv, lp);
        }
        card.addView(titleRow);

        View div = new View(this);
        div.setBackgroundColor(current ? Ui.MUTED : Ui.LINE);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1);
        dp.topMargin = Ui.dp(this, 14);
        dp.bottomMargin = Ui.dp(this, 4);
        card.addView(div, dp);

        String etab = Store.pick(c, "etablissementLibelleAr",
                "llEtablissementArabe", "etablissementLibelle");
        String domaine = Store.pick(c, "ofLlDomaineArabe");
        String filiere = Store.pick(c, "ofLlFiliereArabe", "filiereLibelleAr");
        String spec = Store.pick(c, "ofLlSpecialiteArabe", "specialiteLibelleAr");
        regRow(card, "المؤسسة الجامعية", etab, fg, sub);
        regRow(card, "الميدان", domaine, fg, sub);
        regRow(card, "الفرع", filiere, fg, sub);
        if (!spec.isEmpty() && !spec.equals(filiere))
            regRow(card, "التخصص", spec, fg, sub);
        return card;
    }

    private void regRow(LinearLayout card, String label, String value,
                        int fg, int sub) {
        if (value == null || value.trim().isEmpty()) return;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.topMargin = Ui.dp(this, 10);
        row.setLayoutParams(rp);
        row.addView(Ui.text(this, label, 11.5f, Ui.bold(this), sub));
        TextView v = Ui.text(this, value.trim(), 15, Ui.bold(this), fg);
        v.setLineSpacing(0, 1.25f);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        vp.topMargin = Ui.dp(this, 2);
        row.addView(v, vp);
        card.addView(row);
    }


    /** أيقونات شريطي النظام: داكنة نهارا، فاتحة ليلا. */
    private void applySystemBars() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | (Ui.dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR));
    }

    /** صف الوضع الليلي: صف إعدادات عادي بنفس حجم القوائم ومفتاح كبسولي. */
    private void nightRow(LinearLayout list) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 11), 0, Ui.dp(this, 11));
        row.setMinimumHeight(Ui.dp(this, 62));
        FrameLayout box = new FrameLayout(this);
        box.setBackground(Ui.card(Ui.BEIGE, Ui.BORDER, 14, this));
        Icons icon = new Icons(this, Icons.MOON, Ui.INK, 2f);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(
                Ui.dp(this, 20), Ui.dp(this, 20));
        ip.gravity = Gravity.CENTER;
        box.addView(icon, ip);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                Ui.dp(this, 40), Ui.dp(this, 40));
        bp.setMarginEnd(Ui.dp(this, 15));
        row.addView(box, bp);
        TextView title = Ui.text(this, "الوضع الليلي", 15, Ui.bold(this), Ui.INK);
        row.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        // مفتاح كبسولي زجاجي: مسار بيج ومقبض حبر فيه شمس/هلال
        FrameLayout track = new FrameLayout(this);
        track.setBackground(Ui.card(Ui.BEIGE, Ui.BORDER, 999, this));
        track.setContentDescription("الوضع الليلي");
        FrameLayout knob = new FrameLayout(this);
        knob.setBackground(Ui.card(Ui.INK, 0, 999, this));
        Icons knobIcon = new Icons(this, Ui.dark ? Icons.MOON : Icons.SUN,
                Ui.ON_INK, 1.9f);
        FrameLayout.LayoutParams kip = new FrameLayout.LayoutParams(
                Ui.dp(this, 15), Ui.dp(this, 15));
        kip.gravity = Gravity.CENTER;
        knob.addView(knobIcon, kip);
        FrameLayout.LayoutParams kp = new FrameLayout.LayoutParams(
                Ui.dp(this, 26), Ui.dp(this, 26));
        kp.gravity = Gravity.CENTER_VERTICAL
                | (Ui.dark ? Gravity.END : Gravity.START);
        kp.setMarginStart(Ui.dp(this, 3));
        kp.setMarginEnd(Ui.dp(this, 3));
        track.addView(knob, kp);
        row.addView(track, new LinearLayout.LayoutParams(
                Ui.dp(this, 54), Ui.dp(this, 32)));
        row.setOnClickListener(v -> toggleNight(track));
        Ui.press(row);
        list.addView(row);
    }

    /**
     * تبديل الوضع الليلي بانتقال دائرة حادة من مركز المفتاح تغطي
     * الواجهة كلها: لقطة الثيم القديم فوق، ودائرة تتوسع تكشف الجديد
     * داخلها، بلا crossfade. أبطأ من اللوكال بطلب محمد.
     */
    private void toggleNight(View anchor) {
        View decor = getWindow().getDecorView();
        int w = decor.getWidth(), h = decor.getHeight();
        if (w <= 0 || h <= 0) return;
        Bitmap shot = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        decor.draw(new Canvas(shot));
        int[] aLoc = new int[2], dLoc = new int[2];
        anchor.getLocationOnScreen(aLoc);
        decor.getLocationOnScreen(dLoc);
        final float cx = aLoc[0] - dLoc[0] + anchor.getWidth() / 2f;
        final float cy = aLoc[1] - dLoc[1] + anchor.getHeight() / 2f;
        ScrollView oldScroll = findScroll(currentView);
        final int scrollY = oldScroll == null ? 0 : oldScroll.getScrollY();

        Ui.save(this, !Ui.dark);
        getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Ui.BG));
        applySystemBars();
        shellRef.setBackgroundColor(Ui.BG);
        rootRef.setBackgroundColor(Ui.BG);
        nav.setBackground(Ui.card(Ui.INK, 0, 26, this));
        topScrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Ui.BG, Color.TRANSPARENT}));
        suppressAnim = true;
        try {
            select(4);
            subScreen("الإعدادات", settingsBody());
        } finally {
            suppressAnim = false;
        }
        if (scrollY > 0) {
            ScrollView fresh = findScroll(currentView);
            if (fresh != null) fresh.post(() -> fresh.scrollTo(0, scrollY));
        }

        final float maxR = (float) Math.hypot(
                Math.max(cx, w - cx), Math.max(cy, h - cy));
        final float[] radius = {0f};
        View overlay = new View(this) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Path hole = new android.graphics.Path();

            @Override protected void onDraw(Canvas canvas) {
                hole.reset();
                hole.addCircle(cx, cy, radius[0], android.graphics.Path.Direction.CW);
                canvas.save();
                canvas.clipOutPath(hole);
                canvas.drawBitmap(shot, 0, 0, paint);
                canvas.restore();
            }
        };
        overlay.setClickable(true);
        shellRef.addView(overlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        android.animation.ValueAnimator anim =
                android.animation.ValueAnimator.ofFloat(0f, maxR);
        anim.setDuration(1600);
        anim.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
        anim.addUpdateListener(a -> {
            radius[0] = (Float) a.getAnimatedValue();
            overlay.invalidate();
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                shellRef.removeView(overlay);
                shot.recycle();
            }
        });
        anim.start();
    }

    private View settingsBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        android.content.SharedPreferences prefs =
                getSharedPreferences("upp_settings", MODE_PRIVATE);

        mealsSection(col, "الحساب");
        col.addView(accountCard());

        mealsSection(col, "الأمان");
        LinearLayout lockList = mealsCard();
        boolean lockOn = AppLock.enabled(this);
        mealsRow(lockList, Icons.LOCK, "قفل التطبيق", lockOn ? "مفعّل" : "متوقف", !lockOn)
                .setOnClickListener(v -> subScreen("رمز القفل", lockSetupBody()));
        if (lockOn)
            mealsRow(lockList, Icons.EYE_OFF, "إلغاء القفل", "", true)
                    .setOnClickListener(v -> {
                        AppLock.disable(this);
                        Toast.makeText(this, "ألغي القفل", Toast.LENGTH_SHORT).show();
                        goBack();
                    });
        col.addView(lockList);

        mealsSection(col, "التطبيق");
        LinearLayout list = mealsCard();
        nightRow(list);
        divider(list);
        String[][] rows = {
                {"الإشعارات", "notifications"},
                {"تذكير الحصص", "class_reminder"},
        };
        for (String[] r : rows) {
            String key = r[1];
            boolean on = prefs.getBoolean(key, true);
            LinearLayout row = mealsRow(list, Icons.BELL, r[0],
                    on ? "مفعلة" : "معطلة", false);
            row.setOnClickListener(v -> {
                boolean now = !prefs.getBoolean(key, true);
                prefs.edit().putBoolean(key, now).apply();
                ((TextView) row.getChildAt(2)).setText(now ? "مفعلة" : "معطلة");
                if ("class_reminder".equals(key)
                        || "notifications".equals(key))
                    ClassReminder.scheduleAll(this);
            });
        }
        if (Admin.isAdmin(this))
            mealsRow(list, Icons.SHIELD, "المسؤول", "", false)
                    .setOnClickListener(v -> subScreen("قسم المسؤول", dashboardBody()));
        mealsRow(list, Icons.INFO, "الدعم", "", false)
                .setOnClickListener(v -> subScreen("الدعم", supportBody()));
        mealsRow(list, Icons.LOCK, "سياسة الخصوصية", "", true)
                .setOnClickListener(v -> subScreen("سياسة الخصوصية", privacyBody()));
        col.addView(list);

        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vp.topMargin = Ui.dp(this, 18);
        col.addView(versionCard(), vp);
        col.addView(logoutPill());
        return col;
    }

    private View lockSetupBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout box = whiteCard();
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        EditText pin = new EditText(this);
        pin.setHint("رمز من 4 إلى 6 أرقام");
        pin.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setGravity(Gravity.CENTER);
        pin.setTextSize(18);
        pin.setTypeface(Ui.bold(this));
        pin.setTextColor(Ui.INK);
        pin.setHintTextColor(Ui.MUTED);
        pin.setBackground(Ui.card(Ui.BEIGE, 0, 16, this));
        pin.setPadding(Ui.dp(this, 14), Ui.dp(this, 13), Ui.dp(this, 14), Ui.dp(this, 13));
        box.addView(pin, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView save = Ui.text(this, "تفعيل القفل", 15, Ui.bold(this), Ui.ON_INK);
        save.setGravity(Gravity.CENTER);
        save.setBackground(Ui.card(Ui.INK, 0, 999, this));
        save.setPadding(Ui.dp(this, 22), Ui.dp(this, 13), Ui.dp(this, 22), Ui.dp(this, 13));
        LinearLayout.LayoutParams saveP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        saveP.topMargin = Ui.dp(this, 14);
        save.setOnClickListener(v -> {
            if (AppLock.setPin(this, pin.getText().toString().trim())) {
                Toast.makeText(this, "فعل القفل", Toast.LENGTH_SHORT).show();
                goBack();
            } else {
                Toast.makeText(this, "الرمز من 4 إلى 6 أرقام",
                        Toast.LENGTH_SHORT).show();
            }
        });
        Ui.press(save);
        box.addView(save, saveP);
        col.addView(box);
        return col;
    }
}
