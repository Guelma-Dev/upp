package dz.guelma.upp;

import android.content.Context;

import com.google.firebase.messaging.FirebaseMessaging;

/**
 * Firebase Cloud Messaging مربوط فعليا (مشروع UPP App، حزمة dz.guelma.upp):
 * اشتراك موضوع الإعلانات وجلب التوكن عند فتح التطبيق.
 * مكتبات Firebase مضمنة في vendor/ وتدمج في build.sh بلا Gradle،
 * على نمط وجبات الجامعة. إرسال الخادم يحتاج مفتاح خدمة في Render
 * فقط (docs/admin.md)، وشريط الإعلان يخدم من announcements.json حتى يربط.
 */
final class Push {
    static final String TOPIC = "upp-announcements";

    private Push() { }

    static boolean firebasePresent() {
        return true;
    }

    /** موضوع محادثة دعم واحدة: upp-support-<أول 32 من هاش السر>. */
    static void subscribeSupport(String secret) {
        if (secret == null || secret.isEmpty()) return;
        try {
            String topic = "upp-support-"
                    + Crypto.sha256Hex(secret).substring(0, 32);
            FirebaseMessaging.getInstance().subscribeToTopic(topic);
        } catch (Throwable ignored) { }
    }

    static String token(Context c) {
        return c.getSharedPreferences("upp_push", Context.MODE_PRIVATE)
                .getString("fcm_token", "");
    }

    /** اشتراك موضوع الإعلانات وجلب التوكن. */
    static void init(Context c) {
        final Context app = c.getApplicationContext();
        try {
            FirebaseMessaging fm = FirebaseMessaging.getInstance();
            fm.subscribeToTopic(TOPIC);
            fm.getToken().addOnCompleteListener(task -> {
                try {
                    if (task.isSuccessful() && task.getResult() != null)
                        app.getSharedPreferences("upp_push", Context.MODE_PRIVATE)
                                .edit().putString("fcm_token", task.getResult()).apply();
                } catch (Throwable ignored) { }
            });
        } catch (Throwable ignored) { }
    }
}
