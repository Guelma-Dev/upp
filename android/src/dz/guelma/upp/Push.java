package dz.guelma.upp;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * تجهيز ربط Firebase Cloud Messaging للإشعارات وشريط الإعلان.
 *
 * الحالة: مكتبات Firebase غير مضمنة بعد (البناء بلا Gradle)، فهذا الملف
 * يهيئ الربط بالانعكاس: إن وجدت مكتبة FirebaseMessaging في التطبيق
 * اشترك في موضوع الإعلانات وخزن التوكن، وإن غابت لا يحدث شيء ويبقى
 * شريط الإعلان من announcements.json وخادم المسؤول خداما.
 *
 * ما يحتاجه الربط الكامل (docs/admin.md): مشروع Firebase، تطبيق أندرويد
 * بحزمة dz.guelma.upp، ملف google-services.json، وتضمين مكتبات Firebase
 * في build.sh على نمط وجبات الجامعة، ومفتاح خدمة في خادم المسؤول.
 */
final class Push {
    static final String TOPIC = "upp-announcements";

    private Push() { }

    static boolean firebasePresent() {
        try {
            Class.forName("com.google.firebase.messaging.FirebaseMessaging");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static String token(Context c) {
        return c.getSharedPreferences("upp_push", Context.MODE_PRIVATE)
                .getString("fcm_token", "");
    }

    /** اشتراك موضوع الإعلانات وجلب التوكن إن حضرت مكتبة Firebase. */
    static void init(Context c) {
        final Context app = c.getApplicationContext();
        try {
            Class<?> fmClass = Class.forName(
                    "com.google.firebase.messaging.FirebaseMessaging");
            Object fm = fmClass.getMethod("getInstance").invoke(null);
            fmClass.getMethod("subscribeToTopic", String.class)
                    .invoke(fm, TOPIC);
            Object task = fmClass.getMethod("getToken").invoke(fm);
            Class<?> listener = Class.forName(
                    "com.google.android.gms.tasks.OnCompleteListener");
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(
                    Push.class.getClassLoader(), new Class<?>[]{listener},
                    (p, method, args) -> {
                        try {
                            Object t = args[0];
                            boolean ok = (Boolean) t.getClass()
                                    .getMethod("isSuccessful").invoke(t);
                            Object result = ok ? t.getClass()
                                    .getMethod("getResult").invoke(t) : null;
                            if (result != null) {
                                SharedPreferences sp = app.getSharedPreferences(
                                        "upp_push", Context.MODE_PRIVATE);
                                sp.edit().putString("fcm_token",
                                        String.valueOf(result)).apply();
                            }
                        } catch (Throwable ignored) { }
                        return null;
                    });
            task.getClass().getMethod("addOnCompleteListener", listener)
                    .invoke(task, proxy);
        } catch (Throwable ignored) {
            // Firebase غير مربوط بعد: التطبيق يخدم كيما هو
        }
    }
}
