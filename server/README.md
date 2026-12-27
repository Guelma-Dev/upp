# خادم مسؤول UPP

إحصائيات مجهولة (تثبيتات/دخول/ولايات/نسخ)، إعلانات شريط، إشعارات، ودعم.
التطبيق لا يعتمد عليه في الأساسيات، ولا يصله اسم ولا رقم تسجيل.

## النشر (Render)
- خدمة ويب بايثون، أمر التشغيل: `python3 app.py`
- متغيرات البيئة:
  - `ADMIN_PASSWORD` كلمة مرور المسؤول نفسها التي يحددها في قسم المسؤول
  - `DATABASE_PATH` اختياري، مسار ملف SQLite على قرص ثابت إن توفر
  - `FCM_PROJECT_ID` و`GOOGLE_APPLICATION_CREDENTIALS` اختياريان لدفع FCM
- بعد النشر: ضع رابط الخدمة HTTPS في قسم المسؤول داخل التطبيق.

بلا قرص ثابت تضيع الإحصائيات عند إعادة تشغيل الخدمة؛ للثبات قرص Render
أو قاعدة خارجية لاحقا.

## النقاط
- `POST /api/events` حدث تثبيت/دخول مجهول
- `GET /api/announcements` إعلانات الشريط
- `POST /api/support` رسالة دعم
- `GET /api/admin/stats` و`GET /api/admin/support` بكلمة مرور المسؤول
- `POST /api/admin/announcements` و`POST /api/admin/notifications`
