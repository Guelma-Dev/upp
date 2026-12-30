package dz.guelma.upp;

import android.graphics.Bitmap;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.io.ByteArrayOutputStream;
import java.util.EnumMap;
import java.util.Map;

/**
 * توليد QR محليا بالكامل (ZXing core 3.5.3، Apache-2.0، في vendor/):
 * uuid الطالب وبطاقة SETRAM لا يرسلان لأي خدمة خارجية بعد اليوم.
 * كان التوليد عند api.qrserver.com فيسرب المعرف لطرف ثالث.
 */
final class Qr {
    private Qr() { }

    /** PNG محلي بحجم size×size، أو null إن تعذر الترميز. */
    static byte[] png(String data, int size) {
        if (data == null || data.isEmpty() || size <= 0) return null;
        try {
            Map<EncodeHintType, Object> hints =
                    new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            hints.put(EncodeHintType.MARGIN, 1);
            BitMatrix m = new QRCodeWriter().encode(
                    data, BarcodeFormat.QR_CODE, size, size, hints);
            Bitmap bmp = Bitmap.createBitmap(
                    m.getWidth(), m.getHeight(), Bitmap.Config.ARGB_8888);
            for (int y = 0; y < m.getHeight(); y++)
                for (int x = 0; x < m.getWidth(); x++)
                    bmp.setPixel(x, y, m.get(x, y) ? 0xFF141311 : 0xFFFFFFFF);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            bmp.recycle();
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }
}
