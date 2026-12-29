package dz.guelma.upp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** موجة الدخول السوداء/البيج، تتحرك ببطء وتنكمش مع الكيبورد. */
public class WaveView extends View {
    private final Paint beige = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint black = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float phase = 0f;
    private float shrink = 0f; // 0 عادي، 1 كيبورد مفتوح
    private ValueAnimator anim;

    public WaveView(Context c) {
        super(c);
        beige.setColor(Ui.WAVE_BEIGE);
        black.setColor(android.graphics.Color.rgb(20, 19, 17));
    }

    public void start() {
        if (anim != null) return;
        anim = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2));
        anim.setDuration(9000);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(v -> { phase = (float) v.getAnimatedValue(); invalidate(); });
        anim.start();
    }

    public void stop() { if (anim != null) { anim.cancel(); anim = null; } }

    public void setShrink(float s) { shrink = s; invalidate(); }

    private Path wave(float w, float baseY, float amp, float ph) {
        Path p = new Path();
        p.moveTo(0, 0);
        p.lineTo(w, 0);
        int steps = 48;
        for (int i = steps; i >= 0; i--) {
            float x = w * i / steps;
            float t = i / (float) steps;
            float y = baseY + (float) Math.sin(t * Math.PI * 1.15 + ph) * amp
                    - t * amp * 0.9f;
            p.lineTo(x, y);
        }
        p.close();
        return p;
    }

    @Override protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        float amp = h * 0.16f;
        cv.drawPath(wave(w, h * 0.78f, amp, phase), beige);
        cv.drawPath(wave(w, h * 0.66f, amp, phase + 0.7f), black);
    }
}
