package dz.guelma.upp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** دائرة تقدم التنزيل: مسار بيج وقوس حبر مدور الطرفين. */
public final class DownloadRing extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float fraction = 0f;

    public DownloadRing(Context c) {
        super(c);
        track.setStyle(Paint.Style.STROKE);
        track.setColor(Ui.BEIGE);
        track.setStrokeCap(Paint.Cap.ROUND);
        arc.setStyle(Paint.Style.STROKE);
        arc.setColor(Ui.INK);
        arc.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setFraction(float f) {
        fraction = Math.max(0f, Math.min(1f, f));
        invalidate();
    }

    @Override protected void onDraw(Canvas cv) {
        float s = Math.min(getWidth(), getHeight());
        float stroke = Ui.dp(getContext(), 10);
        track.setStrokeWidth(stroke);
        arc.setStrokeWidth(stroke);
        float inset = stroke / 2f + Ui.dp(getContext(), 2);
        RectF oval = new RectF(inset, inset, s - inset, s - inset);
        cv.drawArc(oval, -90, 360, false, track);
        if (fraction > 0f) cv.drawArc(oval, -90, 360 * fraction, false, arc);
    }
}
