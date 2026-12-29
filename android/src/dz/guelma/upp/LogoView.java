package dz.guelma.upp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** شعار 1: U عريض يترسم ثم النقطة تنبثق. progress 0..1 */
public class LogoView extends View {
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float progress = 1f;
    private boolean darkTile = true;

    public LogoView(Context c) {
        super(c);
        bg.setColor(Ui.INK);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setColor(Ui.BG);
        dot.setColor(Ui.BEIGE);
    }

    public void setDarkTile(boolean dark) {
        darkTile = dark;
        bg.setColor(dark ? Ui.INK : android.graphics.Color.WHITE);
        stroke.setColor(dark ? Ui.BG : android.graphics.Color.rgb(20, 19, 17));
        dot.setColor(dark ? Ui.BEIGE : android.graphics.Color.rgb(20, 19, 17));
        invalidate();
    }

    public void setProgress(float p) { progress = p; invalidate(); }

    public ValueAnimator animateDraw(long durationMs, long delayMs) {
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(durationMs);
        a.setStartDelay(delayMs);
        a.setInterpolator(new DecelerateInterpolator(1.4f));
        a.addUpdateListener(v -> setProgress((float) v.getAnimatedValue()));
        a.start();
        return a;
    }

    @Override protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        float s = Math.min(w, h);
        float ox = (w - s) / 2f, oy = (h - s) / 2f;
        float u = s / 120f;
        cv.drawRoundRect(new RectF(ox, oy, ox + s, oy + s), 30 * u, 30 * u, bg);

        Path path = new Path();
        path.moveTo(ox + 32 * u, oy + 28 * u);
        path.lineTo(ox + 32 * u, oy + 64 * u);
        path.arcTo(new RectF(ox + 32 * u, oy + 36 * u, ox + 88 * u, oy + 92 * u), 180, -180, false);
        path.lineTo(ox + 88 * u, oy + 28 * u);

        stroke.setStrokeWidth(13 * u);
        float drawP = Math.min(1f, progress / 0.82f);
        if (drawP > 0) {
            PathMeasure pm = new PathMeasure(path, false);
            Path seg = new Path();
            pm.getSegment(0, pm.getLength() * drawP, seg, true);
            cv.drawPath(seg, stroke);
        }
        float dotP = Math.max(0f, Math.min(1f, (progress - 0.82f) / 0.18f));
        if (dotP > 0) {
            float r = 7 * u * (0.4f + 0.6f * dotP);
            dot.setAlpha((int) (255 * dotP));
            cv.drawCircle(ox + 60 * u, oy + 58 * u, r, dot);
        }
    }
}
