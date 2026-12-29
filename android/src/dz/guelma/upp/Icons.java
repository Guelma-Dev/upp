package dz.guelma.upp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** أيقونات خطية مرسومة أصليا بهوية وجبات الجامعة، صفر إيموجي. */
public final class Icons extends View {
    public static final int HOME = 0, POINTS = 1, CARD = 2, BOOK = 3, USER = 4,
            BELL = 5, GRID = 6, LAYERS = 7, CALC = 8, CHEV = 9, SEARCH = 10,
            SETTINGS = 11, FILE = 12, LOGOUT = 13, CALENDAR = 14, CLOCK = 15,
            PIN = 16, CHECK = 17, WALLET = 18, BUS = 19, FOOD = 20, PERCENT = 21,
            BUILDING = 22, PEN = 23, BACK = 24, SUN = 25, MOON = 26, FORK = 27,
            EYE = 28, EYE_OFF = 29, SHIELD = 30, INFO = 31, LOCK = 32, GRAD = 33;

    private int kind;
    private final float strokeDp;
    private final float density;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    public Icons(Context c, int kind, int color, float strokeDp) {
        super(c);
        this.kind = kind;
        this.strokeDp = strokeDp;
        this.density = c.getResources().getDisplayMetrics().density;
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setColor(int color) { p.setColor(color); invalidate(); }
    public void setKind(int kind) { this.kind = kind; invalidate(); }

    @Override protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight(), u = Math.min(w, h) / 24f;
        // السمك بوحدات الرسم: الناتج النهائي strokeDp بالضبط، بلا تضاعف مع التكبير
        p.setStrokeWidth(strokeDp * density / Math.max(u, 0.01f));
        cv.translate((w - 24 * u) / 2f, (h - 24 * u) / 2f);
        cv.scale(u, u);
        Path path = new Path();
        switch (kind) {
            case HOME:
                path.moveTo(4, 11); path.lineTo(12, 4); path.lineTo(20, 11);
                path.moveTo(6, 9.5f); path.lineTo(6, 20); path.lineTo(18, 20); path.lineTo(18, 9.5f);
                path.moveTo(10, 20); path.lineTo(10, 14.5f); path.lineTo(14, 14.5f); path.lineTo(14, 20);
                break;
            case POINTS:
                path.moveTo(5, 20); path.lineTo(5, 12);
                path.moveTo(12, 20); path.lineTo(12, 5);
                path.moveTo(19, 20); path.lineTo(19, 9);
                path.moveTo(3, 20.5f); path.lineTo(21, 20.5f);
                break;
            case CARD:
                cv.drawRoundRect(new RectF(3, 6, 21, 18), 2.5f, 2.5f, p);
                path.moveTo(3, 10); path.lineTo(21, 10);
                path.moveTo(6.5f, 14.5f); path.lineTo(11, 14.5f);
                break;
            case BOOK:
                path.moveTo(12, 6.5f);
                path.cubicTo(9.5f, 4.8f, 6, 4.5f, 4, 5.2f); path.lineTo(4, 19);
                path.cubicTo(6, 18.3f, 9.5f, 18.6f, 12, 20.2f);
                path.cubicTo(14.5f, 18.6f, 18, 18.3f, 20, 19); path.lineTo(20, 5.2f);
                path.cubicTo(18, 4.5f, 14.5f, 4.8f, 12, 6.5f);
                path.moveTo(12, 6.5f); path.lineTo(12, 20.2f);
                break;
            case USER:
                cv.drawCircle(12, 8, 3.6f, p);
                path.moveTo(5, 20);
                path.cubicTo(5.8f, 16.2f, 8.6f, 14.8f, 12, 14.8f);
                path.cubicTo(15.4f, 14.8f, 18.2f, 16.2f, 19, 20);
                break;
            case BELL:
                path.moveTo(6, 16.5f); path.lineTo(18, 16.5f);
                path.cubicTo(16.8f, 15, 16.4f, 13.4f, 16.4f, 11.5f);
                path.cubicTo(16.4f, 8.2f, 14.5f, 5.8f, 12, 5.8f);
                path.cubicTo(9.5f, 5.8f, 7.6f, 8.2f, 7.6f, 11.5f);
                path.cubicTo(7.6f, 13.4f, 7.2f, 15, 6, 16.5f);
                path.moveTo(10.2f, 19.2f);
                path.cubicTo(10.8f, 20.2f, 13.2f, 20.2f, 13.8f, 19.2f);
                break;
            case GRID:
                cv.drawRoundRect(new RectF(4, 4, 10.5f, 10.5f), 2, 2, p);
                cv.drawRoundRect(new RectF(13.5f, 4, 20, 10.5f), 2, 2, p);
                cv.drawRoundRect(new RectF(4, 13.5f, 10.5f, 20), 2, 2, p);
                cv.drawRoundRect(new RectF(13.5f, 13.5f, 20, 20), 2, 2, p);
                break;
            case LAYERS:
                path.moveTo(12, 4); path.lineTo(20.5f, 8.2f); path.lineTo(12, 12.4f); path.lineTo(3.5f, 8.2f);
                path.close();
                path.moveTo(4.5f, 12.6f); path.lineTo(12, 16.3f); path.lineTo(19.5f, 12.6f);
                path.moveTo(4.5f, 16.8f); path.lineTo(12, 20.5f); path.lineTo(19.5f, 16.8f);
                break;
            case CALC:
                cv.drawRoundRect(new RectF(6, 3.5f, 18, 20.5f), 2.5f, 2.5f, p);
                path.moveTo(9, 7.5f); path.lineTo(15, 7.5f);
                for (float y : new float[]{12, 15.5f})
                    for (float x : new float[]{9.3f, 12, 14.7f})
                        cv.drawPoint(x, y, p);
                break;
            case CHEV:
                path.moveTo(14.5f, 5.5f); path.lineTo(8, 12); path.lineTo(14.5f, 18.5f);
                break;
            case BACK:
                path.moveTo(9.5f, 5.5f); path.lineTo(16, 12); path.lineTo(9.5f, 18.5f);
                break;
            case SEARCH:
                cv.drawCircle(10.5f, 10.5f, 6.2f, p);
                path.moveTo(15.2f, 15.2f); path.lineTo(20.5f, 20.5f);
                break;
            case SETTINGS:
                cv.drawCircle(12, 12, 3.2f, p);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    float x1 = 12 + (float) Math.cos(a) * 6.4f, y1 = 12 + (float) Math.sin(a) * 6.4f;
                    float x2 = 12 + (float) Math.cos(a) * 8.6f, y2 = 12 + (float) Math.sin(a) * 8.6f;
                    path.moveTo(x1, y1); path.lineTo(x2, y2);
                }
                break;
            case FILE:
                path.moveTo(7, 3.5f); path.lineTo(14, 3.5f); path.lineTo(18, 7.5f);
                path.lineTo(18, 20.5f); path.lineTo(7, 20.5f); path.close();
                path.moveTo(14, 3.5f); path.lineTo(14, 7.5f); path.lineTo(18, 7.5f);
                path.moveTo(9.8f, 12.5f); path.lineTo(15.2f, 12.5f);
                path.moveTo(9.8f, 16.2f); path.lineTo(15.2f, 16.2f);
                break;
            case LOGOUT:
                path.moveTo(14, 4.5f); path.lineTo(6.5f, 4.5f); path.lineTo(6.5f, 19.5f); path.lineTo(14, 19.5f);
                path.moveTo(10.5f, 12); path.lineTo(20, 12);
                path.moveTo(16.8f, 8.4f); path.lineTo(20.2f, 12); path.lineTo(16.8f, 15.6f);
                break;
            case CALENDAR:
                cv.drawRoundRect(new RectF(4, 5.5f, 20, 20), 2.5f, 2.5f, p);
                path.moveTo(4, 10); path.lineTo(20, 10);
                path.moveTo(8.5f, 3.5f); path.lineTo(8.5f, 7.5f);
                path.moveTo(15.5f, 3.5f); path.lineTo(15.5f, 7.5f);
                break;
            case CLOCK:
                cv.drawCircle(12, 12, 8.2f, p);
                path.moveTo(12, 7.5f); path.lineTo(12, 12.2f); path.lineTo(15.2f, 14);
                break;
            case PIN:
                path.moveTo(12, 21);
                path.cubicTo(12, 21, 5.5f, 15.6f, 5.5f, 10.2f);
                path.cubicTo(5.5f, 6.4f, 8.4f, 3.8f, 12, 3.8f);
                path.cubicTo(15.6f, 3.8f, 18.5f, 6.4f, 18.5f, 10.2f);
                path.cubicTo(18.5f, 15.6f, 12, 21, 12, 21);
                cv.drawCircle(12, 10.2f, 2.6f, p);
                break;
            case CHECK:
                path.moveTo(5, 12.8f); path.lineTo(10, 17.8f); path.lineTo(19.5f, 6.5f);
                break;
            case WALLET:
                cv.drawRoundRect(new RectF(3.5f, 6, 20.5f, 18), 2.5f, 2.5f, p);
                path.moveTo(3.5f, 10); path.lineTo(20.5f, 10);
                cv.drawPoint(16.8f, 14.2f, p);
                break;
            case BUS:
                cv.drawRoundRect(new RectF(4.5f, 4, 19.5f, 17), 2.5f, 2.5f, p);
                path.moveTo(4.5f, 11.5f); path.lineTo(19.5f, 11.5f);
                cv.drawPoint(8.3f, 14.3f, p); cv.drawPoint(15.7f, 14.3f, p);
                path.moveTo(7, 17); path.lineTo(7, 20);
                path.moveTo(17, 17); path.lineTo(17, 20);
                break;
            case FOOD:
                path.moveTo(4.5f, 17.5f); path.lineTo(19.5f, 17.5f);
                path.moveTo(6, 17.5f);
                path.cubicTo(6.4f, 12.8f, 9, 9.8f, 12, 9.8f);
                path.cubicTo(15, 9.8f, 17.6f, 12.8f, 18, 17.5f);
                path.moveTo(12, 9.8f); path.lineTo(12, 7.6f);
                cv.drawPoint(12, 6, p);
                path.moveTo(3.5f, 20.5f); path.lineTo(20.5f, 20.5f);
                break;
            case PERCENT:
                path.moveTo(18.5f, 5.5f); path.lineTo(5.5f, 18.5f);
                cv.drawCircle(7.8f, 7.8f, 2.7f, p);
                cv.drawCircle(16.2f, 16.2f, 2.7f, p);
                break;
            case BUILDING:
                path.moveTo(5, 20.5f); path.lineTo(5, 9); path.lineTo(19, 9); path.lineTo(19, 20.5f);
                path.moveTo(3.5f, 20.5f); path.lineTo(20.5f, 20.5f);
                path.moveTo(12, 4); path.lineTo(20, 9); path.lineTo(4, 9); path.close();
                path.moveTo(10, 20.5f); path.lineTo(10, 15); path.lineTo(14, 15); path.lineTo(14, 20.5f);
                break;
            case PEN:
                path.moveTo(16.8f, 4.8f); path.lineTo(19.2f, 7.2f); path.lineTo(9, 17.4f);
                path.lineTo(5, 18.6f); path.lineTo(6.2f, 14.6f); path.close();
                path.moveTo(14.8f, 6.8f); path.lineTo(17.2f, 9.2f);
                break;
            case SUN: // كيما ic_sun في وجبات الجامعة (صف الفطور)
                cv.drawCircle(12, 12, 4, p);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    float x1 = 12 + (float) Math.cos(a) * 6.6f, y1 = 12 + (float) Math.sin(a) * 6.6f;
                    float x2 = 12 + (float) Math.cos(a) * 8.8f, y2 = 12 + (float) Math.sin(a) * 8.8f;
                    path.moveTo(x1, y1); path.lineTo(x2, y2);
                }
                break;
            case MOON: // كيما ic_moon في وجبات الجامعة (صف العشاء)
                path.moveTo(19.5f, 14.5f);
                path.cubicTo(17.8f, 17.6f, 14.8f, 19.5f, 11.6f, 19.5f);
                path.cubicTo(7.4f, 19.5f, 4, 16.1f, 4, 12);
                path.cubicTo(4, 7.9f, 7.4f, 4.5f, 11.6f, 4.5f);
                path.cubicTo(10.4f, 6.2f, 9.8f, 8.3f, 9.8f, 10.4f);
                path.cubicTo(9.8f, 14.2f, 12.9f, 17.2f, 16.7f, 17.2f);
                path.cubicTo(17.7f, 17.2f, 18.6f, 16.9f, 19.5f, 14.5f);
                break;
            case FORK: // كيما ic_fork في وجبات الجامعة (صف الغداء/شارة البطاقة)
                path.moveTo(6.5f, 3.5f); path.lineTo(6.5f, 8);
                path.cubicTo(6.5f, 9.8f, 7.6f, 10.8f, 9, 11);
                path.moveTo(9, 3.5f); path.lineTo(9, 20.5f);
                path.moveTo(11.5f, 3.5f); path.lineTo(11.5f, 8);
                path.cubicTo(11.5f, 9.8f, 10.4f, 10.8f, 9, 11);
                path.moveTo(16.8f, 3.5f);
                path.cubicTo(15.2f, 6.2f, 15, 9.8f, 16.8f, 12);
                path.lineTo(16.8f, 20.5f);
                break;
            case EYE:
            case EYE_OFF:
                path.moveTo(2.5f, 12);
                path.cubicTo(5.5f, 6.8f, 8.8f, 4.8f, 12, 4.8f);
                path.cubicTo(15.2f, 4.8f, 18.5f, 6.8f, 21.5f, 12);
                path.cubicTo(18.5f, 17.2f, 15.2f, 19.2f, 12, 19.2f);
                path.cubicTo(8.8f, 19.2f, 5.5f, 17.2f, 2.5f, 12);
                cv.drawCircle(12, 12, 3.2f, p);
                if (kind == EYE_OFF) { path.moveTo(4, 20); path.lineTo(20, 4); }
                break;
            case SHIELD:
                path.moveTo(12, 3.5f);
                path.cubicTo(14.5f, 5.2f, 17, 5.8f, 19.5f, 5.8f);
                path.lineTo(19.5f, 11.5f);
                path.cubicTo(19.5f, 16.2f, 16.2f, 19.2f, 12, 20.8f);
                path.cubicTo(7.8f, 19.2f, 4.5f, 16.2f, 4.5f, 11.5f);
                path.lineTo(4.5f, 5.8f);
                path.cubicTo(7, 5.8f, 9.5f, 5.2f, 12, 3.5f);
                path.moveTo(8.8f, 11.8f); path.lineTo(11.2f, 14.2f); path.lineTo(15.4f, 9.4f);
                break;
            case INFO:
                cv.drawCircle(12, 12, 8.4f, p);
                cv.drawPoint(12, 8.2f, p);
                path.moveTo(12, 11.4f); path.lineTo(12, 16.4f);
                break;
            case LOCK:
                cv.drawRoundRect(new RectF(5.5f, 10.5f, 18.5f, 20), 2.5f, 2.5f, p);
                path.moveTo(8.5f, 10.5f); path.lineTo(8.5f, 8);
                path.cubicTo(8.5f, 5.6f, 10.1f, 4, 12, 4);
                path.cubicTo(13.9f, 4, 15.5f, 5.6f, 15.5f, 8);
                path.lineTo(15.5f, 10.5f);
                cv.drawPoint(12, 15.2f, p);
                break;
            case GRAD: // قبعة تخرج (بطاقة البحوث)
                path.moveTo(12, 4); path.lineTo(2.5f, 8.5f); path.lineTo(12, 13);
                path.lineTo(21.5f, 8.5f); path.close();
                path.moveTo(6.5f, 10.8f); path.lineTo(6.5f, 16);
                path.cubicTo(6.5f, 17.5f, 9, 19, 12, 19);
                path.cubicTo(15, 19, 17.5f, 17.5f, 17.5f, 16);
                path.lineTo(17.5f, 10.8f);
                path.moveTo(21.5f, 8.5f); path.lineTo(21.5f, 14);
                break;
            default:
                cv.drawCircle(12, 12, 7, p);
        }
        cv.drawPath(path, p);
    }
}
