# خادم مسؤول UPP

إحصائيات مجهولة (تثبيتات/دخول/ولايات/نسخ)، إعلانات شريط، إشعارات، ودعم.
التطبيق لا يعتمد عليه في الأساسيات، ولا يصله اسم ولا رقم تسجيل.

## النشر (Render)
- خدمة ويب بايثون، أمر التشغيل: `python3 app.py`
- متغيرات البيئة:
  - `ADMIN_PASSWORD` كلمة مرور المسؤول نفسها التي يحددها في قسم المسؤول
  - `DATABASE_URL` رابط Neon Postgres (في Render فقط) حتى لا تتصفر
    البيانات عند إعادة التشغيل، كيما وجبات الجامعة
  - `DATABASE_PATH` اختياري للتطوير المحلي برك (SQLite)
  - `FCM_PROJECT_ID` و`GOOGLE_APPLICATION_CREDENTIALS` اختياريان لدفع FCM
- بعد النشر: ضع رابط الخدمة HTTPS في قسم المسؤول داخل التطبيق.

البيانات في Neon عبر DATABASE_URL؛ بلا المتغير يرجع الخادم لملف SQLite
محلي تضيع بياناته عند إعادة التشغيل على Render.

## النقاط
- `POST /api/events` حدث تثبيت/دخول مجهول
- `GET /api/announcements` إعلانات الشريط
- `POST /api/support` رسالة دعم
- `GET /api/admin/stats` و`GET /api/admin/support` بكلمة مرور المسؤول
- `POST /api/admin/announcements` و`POST /api/admin/notifications`
