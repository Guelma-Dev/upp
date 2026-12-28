package dz.guelma.upp;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.util.Base64;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * صورة الطالب (api-map.md §4): طلب واحد مشترك، فشل الوزارة 500
 * يتذكر 6 ساعات بلا إعادة محاولات عمياء، والبديل حرف الاسم في الواجهة.
 * اسم ملف الصورة مهشم SHA-256 فلا يحمل uuid صريحا؛ ملف النسخ
 * القديمة يرحل للاسم المهشم ويمسح، وكذلك مفتاح تذكر الفشل.
 * صورة محلية يختارها الطالب من هاتفه بديلا عند فشل صورة الوزارة:
 * ملف منفصل، والرسمية كي تنجح تحل محلها في العرض دائما.
 */
public final class Photo {
    private static final long FAIL_TTL = 6L * 60 * 60 * 1000;
    private static Bitmap memory;
    private static String memoryUuid = "";
    private static Bitmap localMemory;
    private static String localUuid = "";
    private static boolean inFlight = false;

    private static File file(Context c) {
        return new File(c.getFilesDir(),
                "photo_" + Crypto.sha256Hex(Session.uuid(c)) + ".img");
    }

    private static File localFile(Context c) {
        return new File(c.getFilesDir(),
                "photo_local_" + Crypto.sha256Hex(Session.uuid(c)) + ".img");
    }

    private static File legacyFile(Context c) {
        return new File(c.getFilesDir(), "photo_" + Session.uuid(c) + ".img");
    }

    /** ترحيل ملف الصورة القديم (uuid صريح في الاسم) للاسم المهشم ومسحه. */
    private static void migrateLegacyFile(Context c) {
        try {
            File old = legacyFile(c);
            File now = file(c);
            if (!old.exists() || old.getAbsolutePath().equals(now.getAbsolutePath()))
                return;
            if (!now.exists() && old.renameTo(now)) return;
            old.delete();
        } catch (Exception ignored) { }
    }

    private static String failKey(Context c) {
        return "photo_fail_" + Crypto.sha256Hex(Session.uuid(c));
    }

    /** الصورة الرسمية من الذاكرة أو القرص، أو null. */
    public static synchronized Bitmap officialCached(Context c) {
        String uuid = Session.uuid(c);
        if (uuid.isEmpty()) return null;
        if (memory != null && uuid.equals(memoryUuid)) return memory;
        migrateLegacyFile(c);
        try {
            File f = file(c);
            if (f.exists() && f.length() > 0) {
                memory = BitmapFactory.decodeFile(f.getAbsolutePath());
                memoryUuid = uuid;
                return memory;
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** الصورة المحلية التي اختارها الطالب، أو null. */
    public static synchronized Bitmap localCached(Context c) {
        String uuid = Session.uuid(c);
        if (uuid.isEmpty()) return null;
        if (localMemory != null && uuid.equals(localUuid)) return localMemory;
        try {
            File f = localFile(c);
            if (f.exists() && f.length() > 0) {
                localMemory = BitmapFactory.decodeFile(f.getAbsolutePath());
                localUuid = uuid;
                return localMemory;
            }
        } catch (Exception ignored) { }
        return null;
    }

    public static boolean hasLocal(Context c) {
        return localCached(c) != null;
    }

    /** الصورة المعروضة: الرسمية أولا، والمحلية بديلها. */
    public static Bitmap cached(Context c) {
        Bitmap official = officialCached(c);
        return official != null ? official : localCached(c);
    }

    /**
     * حفظ صورة اختارها الطالب من هاتفه: تصغر لأقصى 1024،
     * تدور حسب EXIF، وتخزن JPEG محليا. ينادى في الخلفية.
     */
    public static boolean saveLocal(Context c, Uri uri) {
        String uuid = Session.uuid(c);
        if (uuid.isEmpty() || uri == null) return false;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                if (in == null) return false;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1024)
                sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp;
            try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                if (in == null) return false;
                bmp = BitmapFactory.decodeStream(in, null, opts);
            }
            if (bmp == null) return false;
            int rotation = 0;
            try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                if (in != null) {
                    int orientation = new ExifInterface(in).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL);
                    if (orientation == ExifInterface.ORIENTATION_ROTATE_90) rotation = 90;
                    else if (orientation == ExifInterface.ORIENTATION_ROTATE_180) rotation = 180;
                    else if (orientation == ExifInterface.ORIENTATION_ROTATE_270) rotation = 270;
                }
            } catch (Exception ignored) { }
            if (rotation != 0) {
                Matrix m = new Matrix();
                m.postRotate(rotation);
                Bitmap rotated = Bitmap.createBitmap(
                        bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
                if (rotated != bmp) bmp.recycle();
                bmp = rotated;
            }
            int max = Math.max(bmp.getWidth(), bmp.getHeight());
            if (max > 1024) {
                float scale = 1024f / max;
                Bitmap scaled = Bitmap.createScaledBitmap(bmp,
                        Math.max(1, Math.round(bmp.getWidth() * scale)),
                        Math.max(1, Math.round(bmp.getHeight() * scale)), true);
                if (scaled != bmp) bmp.recycle();
                bmp = scaled;
            }
            try (FileOutputStream os = new FileOutputStream(localFile(c))) {
                if (!bmp.compress(Bitmap.CompressFormat.JPEG, 88, os)) return false;
            }
            synchronized (Photo.class) {
                localMemory = bmp;
                localUuid = uuid;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** حذف الصورة المحلية برك، الرسمية ما تتمسش. */
    public static synchronized void deleteLocal(Context c) {
        localMemory = null;
        localUuid = "";
        try { localFile(c).delete(); } catch (Exception ignored) { }
    }

    /** جلب حي مرة واحدة. ينادى في الخلفية؛ يرجع true إذا وصلت صورة جديدة. */
    public static boolean refresh(Context c) {
        String uuid = Session.uuid(c);
        if (uuid.isEmpty()) return false;
        synchronized (Photo.class) {
            if (inFlight) return false;
            inFlight = true;
        }
        try {
            // المحلية ما تحبسش الرسمية: كي تنجح الرسمية تحل محلها
            if (officialCached(c) != null) return false;
            SharedPreferences p = c.getSharedPreferences("upp_cache", Context.MODE_PRIVATE);
            p.edit().remove(failKey(c)).apply(); // مفتاح قديم صريح
            long lastFail = p.getLong(failKey(c), 0);
            if (lastFail > 0 && System.currentTimeMillis() - lastFail < FAIL_TTL) return false;
            // cloud-copy patch: حتى 3 محاولات بفاصل 1.2/2.4 ثا، و404 يوقف فورا
            byte[] bytes = null;
            Bitmap bmp = null;
            for (int i = 0; i < 3; i++) {
                Net.Bytes r = Net.photoFetch(c);
                if (r.code == 404) break;
                bytes = r.data;
                bmp = decode(bytes);
                if (bmp != null) break;
                if (i < 2) {
                    try { Thread.sleep(1200L * (i + 1)); } catch (Exception ignored) { }
                }
            }
            if (bmp == null) {
                p.edit().putLong(failKey(c), System.currentTimeMillis()).apply();
                return false;
            }
            try (FileOutputStream os = new FileOutputStream(file(c))) {
                os.write(bytes);
            } catch (Exception ignored) { }
            try { legacyFile(c).delete(); } catch (Exception ignored) { }
            synchronized (Photo.class) {
                memory = bmp;
                memoryUuid = uuid;
            }
            p.edit().remove(failKey(c)).apply();
            return true;
        } finally {
            synchronized (Photo.class) { inFlight = false; }
        }
    }

    /** الرد قد يكون صورة خام أو base64 (كما في التطبيق القديم). */
    private static Bitmap decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        if (bmp != null) return bmp;
        try {
            String text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8).trim();
            int comma = text.indexOf(',');
            if (text.startsWith("data:") && comma > 0) text = text.substring(comma + 1);
            byte[] raw = Base64.decode(text, Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(raw, 0, raw.length);
        } catch (Exception e) {
            return null;
        }
    }

    // ===== شعار المؤسسة =====
    private static Bitmap logoMemory;
    private static String logoEtab = "";

    private static File logoFile(Context c) {
        return new File(c.getFilesDir(), "logo_" + Session.etab(c) + ".img");
    }

    public static synchronized Bitmap logoCached(Context c) {
        String etab = Session.etab(c);
        if (logoMemory != null && etab.equals(logoEtab)) return logoMemory;
        try {
            File f = logoFile(c);
            if (f.exists() && f.length() > 0) {
                logoMemory = BitmapFactory.decodeFile(f.getAbsolutePath());
                logoEtab = etab;
                return logoMemory;
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** جلب شعار المؤسسة مرة واحدة مع كاش قرص. ينادى في الخلفية. */
    public static boolean refreshLogo(Context c) {
        if (Session.etab(c).isEmpty() || logoCached(c) != null) return false;
        Net.Bytes r = Net.logoFetch(c);
        Bitmap bmp = decode(r.data);
        if (bmp == null) return false;
        try (FileOutputStream os = new FileOutputStream(logoFile(c))) {
            os.write(r.data);
        } catch (Exception ignored) { }
        synchronized (Photo.class) {
            logoMemory = bmp;
            logoEtab = Session.etab(c);
        }
        return true;
    }

    public static synchronized void clear(Context c) {
        memory = null;
        memoryUuid = "";
        localMemory = null;
        localUuid = "";
        try { file(c).delete(); } catch (Exception ignored) { }
        try { localFile(c).delete(); } catch (Exception ignored) { }
        try { legacyFile(c).delete(); } catch (Exception ignored) { }
    }
}
