package dz.guelma.upp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * البطاقة الرسمية نفسها كيما التطبيق القديم والمعاينة v10:
 * خلفية carteetu/carteback، بطاقة أفقية مدورة ‎-90°‎ داخل إطار عمودي،
 * تقلب بالضغط وجه/ظهر، حقول 25/50/25 بلا تداخل مع المطبوع.
 */
public final class StudentCardView extends View {
    private Bitmap frontBg, backBg, photo, qrFront, qrBack;
    private final List<String[]> rows = new ArrayList<>(); // وجه: طالب
    private final List<String[]> backRows = new ArrayList<>(); // ظهر: إقامة
    private String reg = "", year = "", initial = "ط";
    private float angle = 0f;      // 0 وجه، 180 ظهر
    private boolean flipped = false;
    private ValueAnimator anim;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(
            Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

    public StudentCardView(Context c) {
        super(c);
        frontBg = asset(c, "carte-front.jpg");
        backBg = asset(c, "carte-back.jpg");
        setOnClickListener(v -> flip());
        setContentDescription("بطاقة الطالب");
    }

    private static Bitmap asset(Context c, String name) {
        try (InputStream in = c.getAssets().open(name)) {
            return BitmapFactory.decodeStream(in);
        } catch (Exception e) { return null; }
    }

    public void bind(JSONObject card, Bitmap photoBmp, String initialLetter) {
        rows.clear();
        // كيما المعاينة v10: كل قيمة سطر لاتيني وسطر عربي، ماشي سطر مضغوط
        addRow("اللقب", Store.pick(card, "individuNomLatin"),
                Store.pick(card, "individuNomArabe"));
        addRow("الاسم", Store.pick(card, "individuPrenomLatin"),
                Store.pick(card, "individuPrenomArabe"));
        addRow("تاريخ ومكان الميلاد", dateOnly(Store.pick(card, "individuDateNaissance")),
                Store.pick(card, "individuLieuNaissanceArabe", "individuLieuNaissance"));
        addRow("الميدان", Store.pick(card, "ofLlDomaineArabe",
                "niveauLibelleLongAr", "niveauLibelleLongLt"), "");
        addRow("الفرع", Store.pick(card, "ofLlFiliereArabe", "ofLlFiliere"), "");
        backRows.clear();
        addTo(backRows, "اللقب", Store.pick(card, "individuNomLatin"),
                Store.pick(card, "individuNomArabe"));
        addTo(backRows, "الاسم", Store.pick(card, "individuPrenomLatin"),
                Store.pick(card, "individuPrenomArabe"));
        addTo(backRows, "تاريخ ومكان الميلاد",
                dateOnly(Store.pick(card, "individuDateNaissance")),
                Store.pick(card, "individuLieuNaissanceArabe", "individuLieuNaissance"));
        reg = Store.pick(card, "numeroInscription");
        year = Store.pick(card, "anneeAcademiqueCode");
        photo = photoBmp;
        if (initialLetter != null && !initialLetter.isEmpty())
            initial = initialLetter.substring(0, 1);
        invalidate();
    }

    private void addRow(String label, String line1, String line2) {
        addTo(rows, label, line1, line2);
    }

    private static void addTo(List<String[]> list, String label,
                              String line1, String line2) {
        String a = line1 == null ? "" : line1.trim();
        String b = line2 == null ? "" : line2.trim();
        if (!a.isEmpty() || !b.isEmpty())
            list.add(new String[]{label, a, b});
    }

    /** بيانات بطاقة الإقامة الحية لظهر البطاقة. صفر قيم مخترعة. */
    public void bindResidence(JSONObject res) {
        // احذف صفوف إقامة سابقة وأبق صفوف الهوية الثلاثة الأولى
        while (backRows.size() > 3) backRows.remove(backRows.size() - 1);
        if (res != null) {
            addTo(backRows, "الإقامة", Services.residenceName(res), "");
            addTo(backRows, "الجناح والغرفة", Services.affectation(res), "");
            addTo(backRows, "المديرية", Services.dou(res), "");
        }
        invalidate();
    }

    public boolean isFlipped() { return flipped; }

    public void showFace(boolean backFace) {
        if (flipped != backFace) flip();
    }

    private static String dateOnly(String s) {
        if (s == null) return "";
        int sp = s.indexOf(' ');
        return sp > 0 ? s.substring(0, sp) : s;
    }

    public void setQr(Bitmap front, Bitmap back) {
        if (front != null) qrFront = front;
        if (back != null) qrBack = back;
        invalidate();
    }

    private void flip() {
        if (anim != null && anim.isRunning()) return;
        flipped = !flipped;
        float from = angle, to = flipped ? 180f : 0f;
        anim = ValueAnimator.ofFloat(from, to);
        anim.setDuration(520);
        anim.setInterpolator(new DecelerateInterpolator(1.4f));
        anim.addUpdateListener(a -> { angle = (Float) a.getAnimatedValue(); invalidate(); });
        anim.start();
    }

    @Override protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        int h = Math.round(w * 1012f / 638f);
        setMeasuredDimension(w, h);
    }

    @Override protected void onDraw(Canvas cv) {
        float pw = getWidth(), ph = getHeight();
        // البطاقة الأفقية: عرضها = ارتفاع الإطار، وارتفاعها = عرض الإطار
        float cw = ph, ch = pw;
        boolean back = angle > 90f;
        float cos = (float) Math.cos(Math.toRadians(angle));
        cv.save();
        cv.translate(pw / 2f, ph / 2f);
        cv.rotate(-90f);
        // القلب: انضغاط أفقي فقط، والوجه يتبدل عند 90 — الظهر يبان صحيح القراءة ماشي مرآة
        cv.scale(Math.max(Math.abs(cos), 0.02f), 1f);
        // حواف بطاقة بلاستيكية حقيقية: زاوية متناسبة مع الضلع القصير
        float r = ch * 0.055f;
        RectF cardRect = new RectF(-cw / 2f, -ch / 2f, cw / 2f, ch / 2f);
        // ظل ناعم متدرج بطبقات
        paint.setStyle(Paint.Style.FILL);
        for (int i = 5; i >= 1; i--) {
            float grow = ch * 0.004f * i;
            paint.setColor(Color.argb(9, 20, 19, 17));
            cv.drawRoundRect(new RectF(cardRect.left - grow,
                    cardRect.top - grow + ch * 0.014f,
                    cardRect.right + grow,
                    cardRect.bottom + grow + ch * 0.014f), r + grow, r + grow, paint);
        }
        int saved = cv.save();
        // قص البطاقة
        Path clip = new Path();
        clip.addRoundRect(cardRect, r, r, Path.Direction.CW);
        cv.clipPath(clip);
        paint.setColor(Color.WHITE);
        cv.drawRect(cardRect, paint);
        Bitmap bg = back ? backBg : frontBg;
        bitmapPaint.setAlpha(255);
        if (bg != null)
            cv.drawBitmap(bg, null, cardRect, bitmapPaint);
        // لمعة بلاستيك خفيفة مائلة على الخلفية برك، قبل وجه البطاقة:
        // ما تجيش فوق الصورة فما تبانش باهتة/شفافة.
        paint.setShader(new android.graphics.LinearGradient(
                -cw / 2f, -ch / 2f, cw * 0.18f, ch / 2f,
                new int[]{Color.argb(38, 255, 255, 255),
                        Color.argb(10, 255, 255, 255),
                        Color.argb(0, 255, 255, 255)},
                new float[]{0f, 0.42f, 0.72f},
                android.graphics.Shader.TileMode.CLAMP));
        cv.drawRect(cardRect, paint);
        paint.setShader(null);
        cv.save();
        cv.translate(-cw / 2f, -ch / 2f);
        drawFace(cv, cw, ch, back);
        cv.restore();
        cv.restoreToCount(saved);
        // حد رفيع وإضاءة حافة داخلية
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, ch * 0.0035f));
        paint.setColor(Color.argb(70, 20, 19, 17));
        cv.drawRoundRect(cardRect, r, r, paint);
        float inset = Math.max(1.5f, ch * 0.006f);
        paint.setColor(Color.argb(90, 255, 255, 255));
        cv.drawRoundRect(new RectF(cardRect.left + inset, cardRect.top + inset,
                cardRect.right - inset, cardRect.bottom - inset),
                Math.max(0f, r - inset), Math.max(0f, r - inset), paint);
        paint.setStyle(Paint.Style.FILL);
        cv.restore();
    }

    private void drawFace(Canvas cv, float cw, float ch, boolean back) {
        float em = cw / 100f; // 1em = 1% من عرض البطاقة كيما القديم
        // بلا عنوان مرسوم: «بطاقة الطالب/الإقامة» مطبوعة في الخلفية أصلا،
        // ورسمها ثانية يكررها فوق المعلومات (لقطة محمد 0.6.0).
        // الجسم تحت العنوان المطبوع (ينتهي ~27%) وفوق الموجة الخضراء (~86%)
        float bodyTop = ch * 0.295f, bodyH = ch * 0.545f;
        // الصورة
        float photoW = cw * 0.25f * 0.72f;
        float photoH = photoW * 4.05f / 3f;
        float photoX = cw - cw * 0.25f + (cw * 0.25f - photoW) / 2f; // RTL: الصورة يمينا
        float photoY = bodyTop + (bodyH - photoH) / 2f;
        RectF photoRect = new RectF(photoX, photoY, photoX + photoW, photoY + photoH);
        paint.setStyle(Paint.Style.FILL);
        // خلفية معتمة، والصورة بفرشاة مستقلة معتمة تماما:
        // قبل كانت ترسم بفرشاة الخلفية الشفافة (alpha 110) فبانت باهتة.
        paint.setColor(photo != null ? Color.WHITE : Color.rgb(236, 233, 226));
        cv.drawRoundRect(photoRect, 1.2f * em, 1.2f * em, paint);
        if (photo != null) {
            cv.save();
            Path pc = new Path();
            pc.addRoundRect(photoRect, 1.2f * em, 1.2f * em, Path.Direction.CW);
            cv.clipPath(pc);
            Rect src = centerCrop(photo, photoW / photoH);
            bitmapPaint.setAlpha(255);
            cv.drawBitmap(photo, src, photoRect, bitmapPaint);
            cv.restore();
        } else {
            text.setColor(Color.rgb(154, 163, 181));
            text.setTypeface(Ui.black(getContext()));
            text.setTextSize(9f * em);
            text.setTextAlign(Paint.Align.CENTER);
            cv.drawText(initial, photoRect.centerX(), photoRect.centerY() + 3.15f * em, text);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, 0.28f * em));
        paint.setColor(Color.WHITE);
        cv.drawRoundRect(photoRect, 1.2f * em, 1.2f * em, paint);
        paint.setStyle(Paint.Style.FILL);

        // الحقول كيما المعاينة: تسمية 33% يمينا، قيمة بسطرين، فجوة 1.2em بين الصفوف
        // أضيق ومزاحة يمينا حتى لا تدخل في عنوان الخلفية المطبوع يسارا
        float fieldsX = cw * 0.255f;
        float fieldsW = cw * 0.49f;
        List<String[]> faceRows = back ? backRows : rows;
        float labelW = fieldsW * 0.30f;
        float valueW0 = fieldsW - labelW - 1.5f * em;
        // خط يتقلص حتى تدخل كل الصفوف في الجسم: ظهر الإقامة 6 صفوف
        // كانت تفيض فوق العنوان المطبوع بخط ثابت (سبب ازدحام لقطة محمد)
        float font = 2.04f * em, lineH, gap, totalH;
        java.util.List<Integer> heights = new ArrayList<>();
        while (true) {
            lineH = font * 1.42f;
            gap = font * 0.55f;
            heights.clear();
            totalH = -gap;
            for (String[] row : faceRows) {
                int lines = 0;
                for (int i = 1; i < row.length; i++)
                    if (!row[i].isEmpty()) lines += wrapCount(row[i], valueW0, font);
                heights.add(Math.max(lines, 1));
                totalH += Math.max(lines, 1) * lineH + gap;
            }
            if (totalH <= bodyH || font <= 1.35f * em) break;
            font -= 0.07f * em;
        }
        float y = bodyTop + Math.max(0f, (bodyH - totalH) / 2f) + font;
        int rowIdx = 0;
        for (String[] row : faceRows) {
            text.setColor(Color.BLACK);
            text.setTypeface(Ui.med(getContext()));
            text.setTextSize(font);
            text.setTextAlign(Paint.Align.RIGHT);
            drawFitted(cv, row[0], fieldsX + fieldsW, y, labelW, font);
            text.setTypeface(Ui.bold(getContext()));
            float valueRight = fieldsX + fieldsW - labelW - 1.2f * em;
            float valueW = fieldsW - labelW - 1.5f * em;
            float vy = y;
            for (int i = 1; i < row.length; i++) {
                if (row[i].isEmpty()) continue;
                drawWrapped(cv, row[i], valueRight, vy, valueW, font, lineH);
                vy += lineH * wrapCount(row[i], valueW, font);
            }
            y += heights.get(rowIdx++) * lineH + gap;
        }

        // QR
        Bitmap qr = back ? qrBack : qrFront;
        float qrSize = cw * 0.25f * 0.57f;
        float qrX = (cw * 0.25f - qrSize) / 2f; // RTL: QR يسارا
        float qrY = bodyTop + bodyH - qrSize - ch * 0.025f;
        if (qr != null) {
            paint.setColor(Color.WHITE);
            cv.drawRect(qrX - 0.6f * em, qrY - 0.6f * em,
                    qrX + qrSize + 0.6f * em, qrY + qrSize + 0.6f * em, paint);
            bitmapPaint.setAlpha(255);
            cv.drawBitmap(qr, null, new RectF(qrX, qrY, qrX + qrSize, qrY + qrSize), bitmapPaint);
        }

        // قدم 12%: رقم التسجيل والسنة
        float footY = ch * 0.94f;
        text.setTypeface(Ui.bold(getContext()));
        text.setTextSize(2.3f * em);
        text.setColor(Color.rgb(68, 68, 76));
        text.setTextAlign(Paint.Align.LEFT);
        if (!reg.isEmpty()) cv.drawText(reg, cw * 0.057f, footY, text);
        text.setColor(Color.rgb(20, 20, 24));
        text.setTextAlign(Paint.Align.RIGHT);
        if (!year.isEmpty()) cv.drawText("السنة الجامعية " + year, cw * 0.943f, footY, text);
    }

    /** نص يصغر حتى يدخل عرضه، بلا خروج عن البطاقة. */
    private void drawFitted(Canvas cv, String s, float rightX, float y, float maxW, float size) {
        float sz = size;
        text.setTextSize(sz);
        while (text.measureText(s) > maxW && sz > size * 0.55f) {
            sz -= size * 0.06f;
            text.setTextSize(sz);
        }
        cv.drawText(s, rightX, y, text);
        text.setTextSize(size);
    }

    /** لف النص على كلمات كيما المعاينة، بلا تصغير الخط. */
    private java.util.List<String> wrap(String s, float maxW, float size) {
        text.setTypeface(Ui.bold(getContext()));
        text.setTextSize(size);
        java.util.List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : s.split("\\s+")) {
            String trial = cur.length() == 0 ? word : cur + " " + word;
            if (text.measureText(trial) > maxW && cur.length() > 0) {
                lines.add(cur.toString());
                cur = new StringBuilder(word);
            } else cur = new StringBuilder(trial);
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines.isEmpty() ? java.util.Collections.singletonList(s) : lines;
    }

    private int wrapCount(String s, float maxW, float size) {
        return wrap(s, maxW, size).size();
    }

    private void drawWrapped(Canvas cv, String s, float rightX, float y,
                             float maxW, float size, float lineH) {
        text.setTypeface(Ui.bold(getContext()));
        text.setTextSize(size);
        text.setTextAlign(Paint.Align.RIGHT);
        for (String line : wrap(s, maxW, size)) {
            cv.drawText(line, rightX, y, text);
            y += lineH;
        }
    }

    private static Rect centerCrop(Bitmap bmp, float targetRatio) {
        int bw = bmp.getWidth(), bh = bmp.getHeight();
        float ratio = (float) bw / bh;
        if (ratio > targetRatio) {
            int w = Math.round(bh * targetRatio);
            return new Rect((bw - w) / 2, 0, (bw + w) / 2, bh);
        }
        int h = Math.round(bw / targetRatio);
        return new Rect(0, (bh - h) / 2, bw, (bh + h) / 2);
    }
}
