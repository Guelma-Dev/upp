package dz.guelma.upp;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.util.Map;

/**
 * مستقبل FCM: إشعارات وإعلانات المسؤول توصل كإشعار نظام.
 * شريط الإعلان داخل التطبيق يبقى من announcements.json وخادم المسؤول.
 */
public class PushService extends FirebaseMessagingService {

    @Override
    public void onNewToken(String token) {
        try {
            getSharedPreferences("upp_push", MODE_PRIVATE).edit()
                    .putString("fcm_token", token == null ? "" : token).apply();
        } catch (Throwable ignored) { }
    }

    @Override
    public void onMessageReceived(RemoteMessage message) {
        try {
            Map<String, String> data = message.getData();
            String title = data.get("title");
            String body = data.get("body");
            if ((title == null || title.isEmpty()) && message.getNotification() != null)
                title = message.getNotification().getTitle();
            if ((body == null || body.isEmpty()) && message.getNotification() != null)
                body = message.getNotification().getBody();
            if (title == null) title = "";
            if (body == null) body = "";
            if (title.isEmpty() && body.isEmpty()) return;
            Notify.showPushOnce(this, data.get("id"), title, body);
        } catch (Throwable ignored) { }
    }
}
