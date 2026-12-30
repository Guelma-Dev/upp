package dz.guelma.upp;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.animation.Animation;
import android.view.animation.TranslateAnimation;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * شاشة الدخول الأصلية كيما المعاينة المعتمدة:
 * موجة متحركة، بطاقات منحنية، اهتزاز أحمر، كيبورد سلس.
 */
public class LoginActivity extends Activity {
    private WaveView wave;
    private FrameLayout waveBox;
    private EditText userInput, passInput;
    private LinearLayout userCard, passCard;
    private TextView userLabel, passLabel, errorText, checkMark;
    private boolean remember = true;
    private boolean busy = false;
    private int waveFullH;
    private boolean keyboardOpen = false;
    private ValueAnimator waveAnim;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Ui.load(this);
        getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Ui.BG));
        // شاشة كاملة: العلوي أسود بأيقونات فاتحة فوق الموجة،
        // والسفلي بلون الخلفية بأيقونات داكنة، بلا فراغ أسود
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | (Ui.dark ? 0
                                : View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR));
        waveFullH = Ui.dp(this, 306);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.MATCH_PARENT));

        // الموجة + الشعار + الاسم
        waveBox = new FrameLayout(this);
        wave = new WaveView(this);
        waveBox.addView(wave, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        LogoView logo = new LogoView(this);
        logo.setDarkTile(false);
        logo.setElevation(Ui.dp(this, 8));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 64));
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.topMargin = Ui.dp(this, 30);
        lp.setMarginStart(Ui.dp(this, 28));
        waveBox.addView(logo, lp);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(Ui.text(this, "بوابة الطالب", 28, Ui.black(this), Color.WHITE));
        TextView welcome = Ui.text(this, "أهلاً بعودتك", 13.5f, Ui.med(this),
                Color.rgb(199, 194, 180));
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wp.topMargin = Ui.dp(this, 4);
        titles.addView(welcome, wp);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        tp.gravity = Gravity.TOP | Gravity.START;
        tp.topMargin = Ui.dp(this, 106);
        tp.setMarginStart(Ui.dp(this, 28));
        tp.setMarginEnd(Ui.dp(this, 28));
        waveBox.addView(titles, tp);
        root.addView(waveBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, waveFullH));
        wave.start();

        // فراغ مرن يوازن أسفل الشاشة وينكمش مع الكيبورد
        View spacer = new View(this);
        root.addView(spacer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 10), 1f));

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(Ui.dp(this, 26), Ui.dp(this, 4), Ui.dp(this, 26), Ui.dp(this, 34));
        root.addView(form);

        userLabel = label("رقم التسجيل");
        form.addView(userLabel);
        userInput = input(InputType.TYPE_CLASS_NUMBER);
        userInput.setId(View.generateViewId());
        userInput.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        userInput.setImeActionLabel("التالي", EditorInfo.IME_ACTION_NEXT);
        userInput.setAutofillHints(View.AUTOFILL_HINT_USERNAME);
        userCard = card(userInput);
        form.addView(userCard);

        passLabel = label("كلمة السر");
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Ui.dp(this, 15);
        passLabel.setLayoutParams(plp);
        form.addView(passLabel);
        passInput = input(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passInput.setId(View.generateViewId());
        passInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        passInput.setImeActionLabel("دخول", EditorInfo.IME_ACTION_DONE);
        passInput.setAutofillHints(View.AUTOFILL_HINT_PASSWORD);
        passInput.setTransformationMethod(PasswordTransformationMethod.getInstance());
        userInput.setNextFocusDownId(passInput.getId());
        userInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_NEXT) {
                passInput.requestFocus();
                return true;
            }
            return false;
        });
        passCard = card(passInput);
        // عين إظهار/إخفاء كلمة السر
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
            int sel = passInput.getSelectionStart();
            passInput.setTransformationMethod(shown[0]
                    ? HideReturnsTransformationMethod.getInstance()
                    : PasswordTransformationMethod.getInstance());
            if (sel >= 0) passInput.setSelection(Math.min(sel, passInput.length()));
            eye.setKind(shown[0] ? Icons.EYE : Icons.EYE_OFF);
            eye.setContentDescription(shown[0] ? "إخفاء كلمة السر" : "إظهار كلمة السر");
        });
        form.addView(passCard);

        watchClear(userInput, userCard, userLabel);
        watchClear(passInput, passCard, passLabel);

        errorText = Ui.text(this, "", 13.5f, Ui.bold(this), Ui.RED);
        errorText.setVisibility(View.GONE);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ep.topMargin = Ui.dp(this, 14);
        form.addView(errorText, ep);

        // تذكرني
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.topMargin = Ui.dp(this, 18);
        rp.bottomMargin = Ui.dp(this, 20);
        row.setLayoutParams(rp);
        checkMark = Ui.text(this, "✓", 14, Ui.black(this), Ui.ON_INK);
        checkMark.setGravity(Gravity.CENTER);
        checkMark.setBackground(Ui.card(Ui.INK, 0, 7, this));
        row.addView(checkMark, new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));
        TextView rememberText = Ui.text(this, "تذكرني", 13.5f, Ui.bold(this), Ui.INK);
        LinearLayout.LayoutParams rtp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rtp.setMarginStart(Ui.dp(this, 8));
        row.addView(rememberText, rtp);
        // تذكرني ثابت: لا خروج إلا بزر تسجيل الخروج
        form.addView(row);

        Button loginBtn = new Button(this);
        loginBtn.setText("تسجيل الدخول");
        loginBtn.setTextSize(16);
        loginBtn.setTypeface(Ui.bold(this));
        loginBtn.setTextColor(Ui.ON_INK);
        loginBtn.setAllCaps(false);
        loginBtn.setBackground(Ui.card(Ui.INK, 0, 18, this));
        loginBtn.setElevation(Ui.dp(this, 6));
        form.addView(loginBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 54)));
        Ui.press(loginBtn);
        loginBtn.setOnClickListener(v -> submit(loginBtn));
        passInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit(loginBtn);
                return true;
            }
            return false;
        });
        focusCard(userInput, userCard, scroll);
        focusCard(passInput, passCard, scroll);

        // الموجة تمتد تحت شريط الحالة الشفاف، والشعار والعناوين ينزلان بقدره
        getWindow().getDecorView().setOnApplyWindowInsetsListener((v, insets) -> {
            int top = insets.getSystemWindowInsetTop();
            waveFullH = Ui.dp(this, 306) + top;
            lp.topMargin = Ui.dp(this, 30) + top;
            logo.setLayoutParams(lp);
            tp.topMargin = Ui.dp(this, 106) + top;
            titles.setLayoutParams(tp);
            if (waveBox.getLayoutParams() != null && !keyboardOpen) {
                waveBox.getLayoutParams().height = waveFullH;
                waveBox.requestLayout();
            }
            form.setPadding(Ui.dp(this, 26), Ui.dp(this, 4), Ui.dp(this, 26),
                    Ui.dp(this, 34) + insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(scroll);

        // الكيبورد: الموجة تنكمش بسلاسة والمحتوى يطلع (adjustResize)
        scroll.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            android.graphics.Rect r = new android.graphics.Rect();
            scroll.getWindowVisibleDisplayFrame(r);
            int screenH = scroll.getRootView().getHeight();
            boolean kbOpen = screenH - r.bottom > screenH * 0.15;
            if (kbOpen == keyboardOpen) return;
            keyboardOpen = kbOpen;
            int target = kbOpen ? Ui.dp(this, 176) : waveFullH;
            if (waveAnim != null) waveAnim.cancel();
            waveAnim = ValueAnimator.ofInt(waveBox.getHeight(), target);
            waveAnim.setDuration(280);
            waveAnim.setInterpolator(new android.view.animation.DecelerateInterpolator());
            waveAnim.addUpdateListener(v -> {
                waveBox.getLayoutParams().height = (int) v.getAnimatedValue();
                waveBox.requestLayout();
            });
            waveAnim.start();
            View focused = getCurrentFocus();
            if (kbOpen && focused != null)
                scroll.postDelayed(() -> focused.requestRectangleOnScreen(
                        new android.graphics.Rect(0, 0, focused.getWidth(),
                                focused.getHeight()), false), 140);
        });
    }

    private TextView label(String s) {
        TextView t = Ui.text(this, s, 13.5f, Ui.bold(this), Ui.MUTED);
        t.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), Ui.dp(this, 7));
        return t;
    }

    private EditText input(int type) {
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

    private LinearLayout card(EditText input) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        c.setBackground(Ui.card(Ui.CARD, Ui.LINE, 18, this));
        c.setElevation(Ui.dp(this, 2));
        c.addView(input, new LinearLayout.LayoutParams(
                0, Ui.dp(this, 56), 1f));
        return c;
    }

    private void focusCard(EditText input, LinearLayout card, ScrollView scroll) {
        input.setOnFocusChangeListener((v, hasFocus) -> {
            card.setBackground(Ui.card(Ui.CARD,
                    hasFocus ? Ui.INK : Ui.LINE, 18, this));
            if (hasFocus) scroll.postDelayed(() -> card.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, card.getWidth(), card.getHeight()),
                    false), 200);
        });
    }

    private void watchClear(EditText input, LinearLayout card, TextView label) {
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                card.setBackground(Ui.card(Ui.CARD, Ui.LINE, 18, LoginActivity.this));
                label.setTextColor(Ui.MUTED);
                errorText.setVisibility(View.GONE);
            }
            public void afterTextChanged(Editable s) { }
        });
    }

    private void shakeError(LinearLayout card, TextView label) {
        card.setBackground(Ui.card(Ui.RED_BG, Ui.RED, 18, this));
        label.setTextColor(Ui.RED);
        TranslateAnimation shake = new TranslateAnimation(0, 0, 0, 0);
        shake.setDuration(450);
        shake.setInterpolator(t -> (float) (Math.sin(t * Math.PI * 5) * (1 - t)) * Ui.dp(this, 7)
                / Math.max(1, card.getWidth()));
        // اهتزاز أفقي حقيقي بالبكسل
        ObjectAnimator a = ObjectAnimator.ofFloat(card, "translationX",
                0, -Ui.dp(this, 7), Ui.dp(this, 6), -Ui.dp(this, 5), Ui.dp(this, 4), 0);
        a.setDuration(450);
        a.start();
    }

    private void submit(Button btn) {
        if (busy) return;
        String user = userInput.getText().toString().trim();
        String pass = passInput.getText().toString();
        boolean ok = true;
        if (user.isEmpty()) { shakeError(userCard, userLabel); ok = false; }
        if (pass.isEmpty()) { shakeError(passCard, passLabel); ok = false; }
        if (!ok) return;

        busy = true;
        btn.setEnabled(false);
        btn.setAlpha(0.55f);
        new Thread(() -> {
            try {
                Net.Result r = Net.login(user, pass);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    busy = false;
                    btn.setEnabled(true);
                    btn.setAlpha(1f);
                    if (r.code >= 200 && r.code < 300
                            && !r.json().optString("token").isEmpty()
                            && !r.json().optString("uuid").isEmpty()) {
                        Session.save(this, r.json());
                        // الجلسة تحفظ دائما: لا خروج إلا بزر تسجيل الخروج
                        Session.saveVault(this, user, pass);
                        startActivity(new Intent(this, MainActivity.class));
                        overridePendingTransition(0, 0);
                        finish();
                    } else if (r.code == 400 || r.code == 401 || r.code == 403) {
                        errorText.setText("بيانات الدخول غير صحيحة");
                        errorText.setVisibility(View.VISIBLE);
                        shakeError(passCard, passLabel);
                    } else {
                        errorText.setText("تعذر الاتصال بالخادم");
                        errorText.setVisibility(View.VISIBLE);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    busy = false;
                    btn.setEnabled(true);
                    btn.setAlpha(1f);
                    errorText.setText("تعذر الاتصال بالخادم");
                    errorText.setVisibility(View.VISIBLE);
                });
            }
        }).start();
    }

    @Override protected void onDestroy() {
        if (wave != null) wave.stop();
        super.onDestroy();
    }
}
