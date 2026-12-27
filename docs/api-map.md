# UPP — خريطة API المستخرجة من بوابة الطالب القديمة

> المصادر: الأصلي المفكك `~/workspace/upp/reference/portal-latest/assets/public/js/`
> (`native.js` + `sec-*.js` + `app.js`) والمشروع `~/workspace/university-portal-cloud-copy`
> (commit `6e5ec91`). استُخرجت بالقراءة فقط بتاريخ 2026-12-27.
> لا توجد هنا أي كلمة سر أو توكن أو سر توقيع — الأسرار المضمّنة في الأصلي تُذكر بوجودها فقط.
> أرقام الأسطر على نسخة الـAPK المفككة (وهي مطابقة للـcloud-copy إلا `app.js`، انظر §-1).

## -1. فروق النسخة الأخيرة: APK المفكك مقابل cloud-copy

قياس بايت-ببايت بتاريخ 2026-12-27 بين
`reference/portal-latest/assets/public/js/` و`university-portal-cloud-copy/js/`:

- **13 ملفا متطابقة تماما:** `auth-ui.js` (1876) · `native-shell.js` (4430) ·
  `native.js` (83289) · `portal-feel.js` (22319) · `portal-notify.js` (27465) ·
  `portal-update.js` (47538) · `sec-campus.js` (68676) · `sec-inscription.js` (13965) ·
  `sec-loader.js` (2576) · `sec-meals.js` (41738) · `sec-profile.js` (50030) ·
  `sec-study.js` (12293) · `sec-transport.js` (27891).
- **`app.js` وحده مختلف، والـAPK أقدم:** APK = 219791 بايت، cloud-copy = 220939 بايت.
  الفرق كله patch الصورة المحلي غير المنشور في الـcloud-copy (غير موجود في الـAPK):
  طلب صورة واحد مشترك (single-flight)، تذكّر الفشل 6 ساعات
  (`progres_photo_fail_{uuid}` + `PHOTO_FAIL_TTL`)، إيقاف المحاولات عند 404،
  ومسح مفتاح الفشل عند الخروج. في الـAPK: `fetchProgresPhotoWithRetry` مباشرة
  بـ3 محاولات وفاصل 1.2/2.4 ثا بلا ذاكرة فشل.
- **`assets/native-bridge.js`** في جذر أصول الـAPK (خارج `assets/public/`):
  جسر Capacitor المولّد (`/*! Capacitor … Generated File. Do not edit. */`)،
  ماشي كود التطبيق. بجانبه `assets/capacitor.config.json`
  (`appId: dz.guelma.portal`، `appName: بوابة الطالب`، `webDir: www`) و
  `assets/capacitor.plugins.json` و`assets/dexopt/`.
- `assets/public/` هي نسخة `www/` المعبأة: `index.html` + `css/` (10 ملفات) +
  `js/` (14 ملفا أعلاه) + `assets/` (بطاقتا الطالب/الإقامة، أيقونات، `logo.svg`) +
  `cordova.js`/`cordova_plugins.js` (stubs تاع Capacitor).

### هيكل المشروع الأصلي (cloud-copy)

```
index.html, manifest.json, service-worker.js   واجهة الويب/PWA
js/          app.js + native.js (router مباشر) + sec-*.js (أقسام) + portal-*.js
css/         10 ملفات (styles, luxury, campus, native, nova, radical…)
assets/      carteetu/carteback, icon-192/512, logo.svg, fonts/, shots/
android/     Capacitor: app/src/main/java/dz/guelma/portal/
             (MainActivity, MinistryHttpPlugin, NotifyPlugin, UpdatePlugin,
              NativeSplashPlugin, مستقبلات تذكير/حجز/تحديث، رسم الشعار)
android-assets/  نسخ MainActivity/MinistryHttpPlugin + lay_splash + network_security_config
backend/flask_backend/  app.py + services/ (academic, onou, bus, pms,
             inscription, campus blueprints) + update.json + releases/
backend/node_backend/   server.js (بديل Node)
scripts/prepare_www.js  ينسخ index+css+js+assets إلى www/ قبل cap sync
capacitor.config.json   appId dz.guelma.portal, webDir www
preview/ tools/         معاينات HTML وأدوات (harness, progres_relay)
```

## 0. الصورة العامة: ثلاث طبقات

المشروع القديم يشتغل بثلاث طرق للوصول لنفس الـendpoints، وUPP لازم يختار وحدة نظيفة:

| الطبقة | وين | كيفاش |
|---|---|---|
| **Native direct** (الأهم) | `js/native.js` | داخل APK (Capacitor) يعترض `fetch` ويحوّل طلبات `/api/...` لنداءات مباشرة من هاتف الطالب لخوادم الوزارة، بلا backend. هذا هو المسار الحي في التطبيق. |
| **Backend proxy** | `backend/flask_backend/` (Render: `university-portal-gv78.onrender.com`) | نفس المسارات `/api/...` على Flask، يوكّل للوزارة. يخدم نسخة الويب، وأي طلب ما يعرفوش الـnative router يروح ليه (`_proxyApi`، native.js:515). |
| **مباشر من المتصفح** | `js/app.js` | خدمات عامة بلا توكن: DSpace، Scribd embed، quittance، QR. |

**الخلاصة لـUPP:** المسار الـnative المباشر هو المرجع، لأنه يخدم بلا سيرفر وبلا relay. الـbackend يبقى غير للحاجات اللي تحتاج تخزين مشترك (تواريخ امتحانات الأدمن، التحديثات).

### الـhosts

| الثابت | القيمة | الاستعمال |
|---|---|---|
| `AUTH_HOST` | `https://progres.mesrs.dz` | الدخول + الصورة + شعار المؤسسة (native.js:7) |
| `API_HOST` / `BASE` | `https://api-webetu.mesrs.dz` + `/api/infos` | كل بيانات Progres الأكاديمية (native.js:8-9) |
| `GS_HOST` | `https://gs-api.onou.dz` | وجبات ONOU (native.js:942) |
| `BUS_HOST` | `https://mybus.mesrs.dz` | النقل الحي (native.js:10) |
| `PMS_BASE` | `https://vp.univ-guelma.dz/pms/endpoints` | منصة جامعة قالمة PMS (native.js:608) |
| `MOODLE_BASE` | `https://elearning.univ-guelma.dz/webservice/rest/server.php` | مكتبة Moodle (native.js:1602) — شبه متقاعدة |
| `LIVE_ORIGIN` | `https://university-portal-gv78.onrender.com` | backend القديم + قناة التحديث |
| — | `https://quittance.mesrs.dz` | وصل التسجيل (app.js:2542) |
| — | `https://dspace.ummto.dz` / `https://dspace.ufc.dz` | مستودعات المكتبة (app.js:3983-3984) |
| — | `https://fsecg.univ-guelma.dz` | RSS إعلانات الكلية (native.js:672-674) |

### الهيدرز المشتركة لطلبات api-webetu (`_extraHeaders`، native.js:426-439)

```
authorization: <token>          ← التوكن الخام، بلا "Bearer"
x-ind-id: <claims.idIndividu>   ← من JWT
x-dia-id: <dia>                 ← أول dia من claims.dias إذا ما تبعثش صراحة
User-Agent: Mozilla/5.0 (Linux; Android 13) ... Chrome/120 Mobile
Accept: application/json
```

---

## 1. Auth — تدفق تسجيل الدخول Progres

### 1.1 الدخول

| | |
|---|---|
| **Upstream** | `POST https://progres.mesrs.dz/api/authentication/v1/` |
| **منين يتنادى** | `js/native.js:705` (`_routeLogin`)؛ الواجهة تنادي `POST /api/progres/login` من `js/app.js:2654` (و`app.js:622` لدخول ثانوي) |
| **Body** | JSON `{username, password}` — username هو رقم التسجيل (matricule) |
| **يرجع 200** | `{token, uuid, etablissementId, userName, ...}` |
| **أخطاء** | 400/401 = بيانات غالطة (يمرّر كما هو)؛ غيرها/انقطاع = 502 برسالة عربية |
| **Retries في الواجهة** | حتى 3 محاولات بفاصل 8 ثواني عند timeout (app.js:~2680، تعليق: سيرفرات free-tier تنام) |

### 1.2 وين يتخزن التوكن (app.js:2474-2610)

- `localStorage['progres_session']` = `{token, uuid, etab, name}` — يبقى بعد إعادة التشغيل. كلمة السر **ما تتخزنش** في الويب.
- `localStorage['progres_accounts']` = حتى 5 حسابات `{token,uuid,etab,name,addedAt}` للتبديل بين الحسابات.
- `localStorage['progres_logged_out']='1'` = علم خروج صريح يمنع أي إعادة دخول صامتة.
- **«ابقَ مسجلاً» (native فقط):** إذا فعّلها الطالب، بيانات الدخول تروح لخزنة الجهاز (Android Keystore عبر NotifyPlugin `saveProgresCredentials`، app.js:~2670). الخروج الصريح يمسح الخزنة (`clearProgresCredentials`).

### 1.3 انتهاء الجلسة والتجديد الصامت

- التوكن JWT فيه `exp`؛ `getValidProgresSession()` (app.js:2560) يفحص الانتهاء محلياً. **لا يوجد refresh token عند الوزارة** — التجديد = إعادة دخول كاملة.
- `tryProgresSessionRefresh(uuid)` (app.js:2776): يعاود الدخول صامتاً من خزنة الجهاز، حتى 3 محاولات بفاصل 6 ثواني؛ يوقف فوراً عند `no-credentials` / `bad-credentials` / `account-mismatch`. طيران واحد مشترك (single-flight).
- `ensureProgresSession()` (app.js:2809): يجدد **ساعتين قبل الانتهاء**، يتنادى عند الإقلاع وعند رجوع التطبيق للواجهة (`visibilitychange`).
- أي طلب يرجع 401 → تجديد صامت مرة وحدة + إعادة الطلب (app.js:2729 `progresFetch`، وnative.js:750).
- فحص حيوية اختياري: `GET https://progres.mesrs.dz/api/infos/image/null` بهيدر authorization (native.js:1529-1536، `ping()`).

### 1.4 PMS Guelma (منصة الجامعة — منفصلة كليا عن بروغرس)

| | |
|---|---|
| **Upstream** | `POST https://vp.univ-guelma.dz/pms/endpoints/auth_router.php` |
> **TLS ‏(0.7.2):** سيرفر vp.univ-guelma.dz يقدم سلسلة شهادات ناقصة (intermediate غائب) — خلفية الأصلي `pms_service.py` تستعمل `verify=False` لهذا الهوست حصرا. أندرويد القياسي يرفض الاتصال، فـUPP تطبق نفس الاستثناء لهذا الهوست فقط (`Net.relaxPmsTls`: تحقق قياسي أولا، قبول عند فشل السلسلة، تحقق اسم الهوست باقٍ). بلا ذا تفشل جامعتي دخولا وبيانات رغم صحة المسار والحقول.

| **منين** | `js/native.js:630` (`_routePmsLogin`)؛ الواجهة: `POST /api/pms/login` |
| **Body** | form-urlencoded `{username, password}` — حساب بروغرس نفسه وكلمة السر نفسها (محمد 2026-12-27)، ورقم التسجيل يتحول: 2025... ← 2525... (سنة التسجيل مكررة؛ مثال الموقع الرسمي vp.univ-guelma.dz/pms/: matricule يبدأ 2424...). التحويل في `Campus.pmsUsername` ثابت بتكراره، والربط اليدوي احتياط |
| **يرجع** | `{status:"success", data:{Id|student_id, NomAr, …}}` (sec-campus) — `Id` بحرف كبير أولا؛ يتعاود استعماله في كل نداءات PMS (انظر §7) |

---

## 2. Grades — النقاط والبطاقات (api-webetu)

كلها `GET` على `BASE = https://api-webetu.mesrs.dz/api/infos` بهيدرز §0. الواجهة تنادي مسارات `/api/progres/...` والـrouter يترجمها (native.js:569-576، التنفيذ `_routeProgresGet` native.js:735-770). الكاش: بطاقات 30د، نقاط 15د (`pn_cache:` في localStorage).

| Upstream | واجهة قديمة | يرجع | يحتاج |
|---|---|---|---|
| `GET /bac/{uuid}/dias` | `/api/progres/cards` | قائمة بطاقات التسجيل (كل سنة): `id` (=dia)، `niveauLibelleLongAr/Lt`، `anneeAcademiqueCode`، `ofLlDomaineArabe`، `ofLlFiliereArabe`… | token+uuid |
| `GET /bac/{uuid}/dias/{dia}/periode/bilans` | `/api/progres/transcripts/{dia}` | كشوف الفترات (bilans) بالمعدلات | token+uuid+dia |
| `GET /planningSession/dia/{dia}/noteExamens` | `/api/progres/exams/{dia}` | علامات الامتحانات لكل مقياس | token+dia |
| `GET /controleContinue/dia/{dia}/notesCC` | `/api/progres/cc/{dia}` | علامات التقييم المستمر CC | token+dia |
| `GET /bac/{uuid}/dia/{dia}/annuel/bilan` | `/api/progres/annual/{dia}` | الحصيلة السنوية | token+uuid+dia |
| `GET /bac/{uuid}/individu` | `/api/progres/me` (native.js:772) | بيانات الفرد (الاسم عربي/لاتيني، تاريخ ومكان الميلاد…) — مصدر حقول بطاقة الطالب | token+uuid |
| `POST {API_HOST}/api/infos/noteExamens/dia/{dia}/{mcId}/recours/{motif}` أو `.../noteCC/dia/{dia}/{mcId}/recours/{motif}` حرفيا | `/api/academic/recours` (native.js:886-909) | طعن في علامة بلا body؛ `kind` ∈ {exam,cc} يختار المقطع، `motif` ∈ {1=عدم ظهور النقطة, 2=خطأ في الرصد}، `mcId` عدد صحيح؛ يرجع نص | token+dia+mcId |

ملاحظة: `{dia}` هو `id` تاع بطاقة التسجيل (dossier d'inscription annuelle)، يجي من `/dias` ولا من `claims.dias` في JWT.

---

## 3. Schedule — الرزنامة والمواد

| Upstream | واجهة قديمة | يرجع | يحتاج |
|---|---|---|---|
| `GET /seanceEmploi/inscription/{dia}` | `/api/academic/emploi?dia=` (native.js:839) | حصص جدول التوقيت للسنة الحالية | token+dia |
| `GET /offreFormation/{oid}/niveau/{nid}/Coefficients` | `/api/academic/coefficients?oid=&nid=` (native.js:846) | المواد والمعاملات | token+oid+nid |
| `GET /niveau/{nid}/periodes` | `/api/academic/periodes?nid=` | فترات المستوى (سداسيات) | token+nid |
| `GET /AnneeAcademiqueEncours` | `/api/academic/annee` | السنة الجامعية الجارية | token |
| `GET /dia/{dia}/groups` | `/api/academic/groupe?dia=` | المجموعة والفوج | token+dia |
| `GET /Examens/{oid}/niveau/{nid}/examens` | `/api/academic/examplan?oid=&nid=` (app.js:170) | رزنامة الامتحانات الرسمية | token+oid+nid |
| `GET /bannerInformations` | `/api/academic/banner` | شريط إعلانات الوزارة (كاش 3 سا) | token |

`oid`/`nid` يجيو من حقول بطاقة التسجيل (offre de formation / niveau). المستهلك: `js/sec-study.js:184,204`.

---

## 4. Card / Photo — بطاقة الطالب والصورة

| Upstream | واجهة قديمة | يرجع | يحتاج |
|---|---|---|---|
| `GET https://progres.mesrs.dz/api/infos/image/{uuid}` | `/api/progres/photo?uuid=` (native.js:779) | صورة الطالب (binary؛ الكود يفكّ ترميزها بـ`_decodeImage` لأن الرد قد يكون base64) | token+uuid |
| `GET https://progres.mesrs.dz/api/infos/logoEtablissement/{etabId}` | `/api/progres/logo/{etabId}` (native.js:796) | شعار المؤسسة | token+etabId |
| `GET /bac/{uuid}/individu` | انظر §2 | حقول البطاقة: `individuNomArabe/Latin`، `individuPrenomArabe/Latin`، `individuDateNaissance`، `individuLieuNaissanceArabe` (app.js:3027-3041) | token+uuid |
| QR البطاقة | `https://api.qrserver.com/v1/create-qr-code/?size=220x220&data=/checkInscription/{uuid}` (app.js:3103)؛ ظهر البطاقة: `checkHebergement/{uuid}` | صورة QR مولّدة خارجياً | uuid في الرابط |
| وصل التسجيل | `https://quittance.mesrs.dz/api/qitus?uuid={uuid}` يفتح في المتصفح (app.js:2542) | صفحة الوصل | uuid |

**عطل الصورة المعروف (مهم لـUPP):** صورة بعض الحسابات ترجع `500 Error processing image` من خادم الوزارة نفسه حتى بالطلب الصحيح — العطل في معالجة الصورة المخزنة عند الوزارة، ما يتصلحش من العميل، والحل الرسمي إعادة رفع الصورة من مصلحة الدراسات. الكود القديم يتعامل: طلب واحد مشترك بين الشاشات، فشل يتذكر 6 ساعات (`progres_photo_fail_{uuid}`، app.js:3175+)، بلا إعادة محاولات عمياء، ويرجع لحرف الاسم كبديل. في نسخة الـcloud-copy كاين patch محلي غير ملتزم في `js/app.js` بهذا السلوك.

---

## 5. Academic other — ملف الطالب الإداري

كلها `GET` على `BASE` (native.js:812-884، كاش 30د). على 404 يعاود المحاولة بإضافة `/{uuid}` في آخر المسار (`_upstreamGet` retry، native.js:483-491) — سلوك تجريبي لأن بعض الخوادم تطلبها وبعضها لا.

| Upstream | واجهة قديمة | يرجع |
|---|---|---|
| `GET /bac/{uuid}/quitus` | `/api/academic/quitus` | إبراء الذمة (مفاتيح `sit_dep, sit_bf, sit_bc, sit_ru, sit_brs`، يحسب نسبة الإكمال) |
| `GET /dettes/{uuid}` | `/api/academic/dettes` | الديون (قائمة؛ رد فارغ/غير صالح → `[]`) |
| `GET /bac/{uuid}/absences` | `/api/academic/absences` | الغيابات |
| `GET /bac/{uuid}/exclusions` | `/api/academic/exclusions` | الإقصاءات |
| `GET /bac/{uuid}/conges` | `/api/academic/conges` | العطل الأكاديمية (+ملخص validee) |
| `GET /bac/{uuid}/demandesHebregement` | `/api/academic/hebergement` | طلبات الإقامة (تستعمل أيضاً لتحديد الإقامة في الوجبات §6) |
| `POST {API_HOST}/api/infos/demanderRenouvellementHebregement/{uuid}/{residenceId}` حرفيا، بلا body، `residenceId` رقمي ≤20 حرفا | `/api/academic/hebergement-renew` (native.js:911-930) | طلب تجديد الإقامة؛ يرجع نص |
| `GET /demandeTransport/{uuid}/{dia}` | `/api/academic/transport?dia=` | طلب النقل الجامعي؛ `TRANSPORT_STATUS_MAP` حرفيا `{traitement: قيد الدراسة, approuvee: مقبولة, noNapprouvee: غير مقبولة}` — ملاحظة: مفتاح `noNapprouvee` بحرف N كبير والبحث يصغّر الحالة، فلا يطابق أبدا في الأصلي (خلل أصلي) |
| `GET /getCardeTransportSetram/{uuid}/{dia}` | `/api/academic/setram?dia=` | بطاقة نقل SETRAM (ترامواي) |
| `GET /wilayaInscription/{dia}` | داخلي (native.js:1040) | ولاية التسجيل — خطوة في سلسلة الوجبات |

المستهلك الرئيسي: `js/sec-profile.js:51-58` (غلاف عام `/api/academic/{path}` بهيدر Authorization).

---

## 6. Meals / ONOU — الوجبات (gs-api)

سلسلة من 4 خطوات (native.js:935-1310). النداءات موقعة HMAC بسرّ تكامل مضمّن في التطبيق — **السر موجود في الكود القديم ولا يُنسخ هنا أبدا.**
هيدرز كل نداء GS حرفيا (`_gsHeaders`): `X-Timestamp` (ثواني Unix)، `X-Nonce`
(16 بايت hex عشوائي)، `X-Signature = HMAC-SHA256(secret, ts + "|" + nonce + "|" + bodyStr)`
(hex؛ `bodyStr` فارغ في GET)، `User-Agent` المتصفح، `Accept: application/json`،
و`authorization: Bearer {gsToken}` عند وجوده، و`Content-Type: application/json` عند وجود body.

1. **الولاية:** `GET {BASE}/wilayaInscription/{dia}` (كاش 12 سا)
2. **الإقامة:** `GET {BASE}/bac/{uuid}/demandesHebregement` (كاش 12 سا)
3. **جلسة GS:** `POST https://gs-api.onou.dz/api/loginpwebetu` body `{uuid, wilaya, residence, token}` حيث `token` هو توكن Progres → يرجع `{token}` هو gs token (كاش 20 سا؛ يمسح عند كل دخول Progres جديد). رفض 401/403 = جلسة Progres منتهية.
   `wilaya` من أول عنصر في رد wilayaInscription بحقول `idWilaya|wilaya|idWillaya|codeWilaya|code|id`؛
   `residence` = `idResidance` لطلب إقامة `idAnneeAcademique` فيه السنة الحالية وإلا أول طلب.
4. **الخدمات** (params/body فيها دائماً `uuid, wilaya, residence, token=gsToken`):

| Upstream | واجهة قديمة | يرجع/يحتاج |
|---|---|---|
| `GET /api/getdepotres?uuid=&wilaya=&residence=&token={gs}` | `/api/onou/context` (native.js:1148) | المطاعم (depots) تاع الإقامة، كاش ساعة؛ تطبيع `{id,nameAR,nameFR,nameEN,isRu,breakfast,lunch,dinner}` |
| `GET /api/meal-reservations/student?uuid=&wilaya=&residence=&token={gs}&page=1` | `/api/onou/reservations` (native.js:1187) | حجوزات الطالب؛ تطبيع `{id,date_reserve,mealtype_fr,idDepot,depot_fr,candelete}` |
| `POST /api/reservemeal` body `{uuid, wilaya, residence, token, details}` و**`details` مصفوفة نصوص** حرفيا: `clean.map(d => JSON.stringify({date_reserve: d, menu_type: menuType, idDepot: depot}))` — كل عنصر نص JSON مستقل، ماشي نص واحد ولا مصفوفة كائنات | `/api/onou/reserve` (native.js:1215-1250) | حجز وجبات لأيام متعددة؛ `menu_type` ∈ {1,2,3}، التواريخ `YYYY-MM-DD` |
| `DELETE /api/reservemeal/{id}` body `{uuid,wilaya,residence,token}` | `/api/onou/reservations/{id}` (native.js:1252) | إلغاء حجز |

- تفضيلات الحجز التلقائي محلية فقط: `localStorage['onou_prefs:{uuid}']` = `{enabled,breakfast,lunch,dinner,depot,hour}` (`/api/onou/prefs` وهمي محلي، native.js:1272-1310).
- عند رفض gs token: مسح الكاش + إعادة login مرة وحدة (`_gsWithRefresh`، native.js:1111).
- قواعد عمل معروفة من منتج وجبات الجامعة: الحجز لليوم نفسه مرفوض من الوزارة (أقرب يوم = غداً)، الإلغاء نهائي.
- المستهلك: `js/sec-meals.js` (198، 367، 379، 585، 683، 769).

---

## 7. PMS Guelma — منصة الجامعة (قالمة فقط)

`POST https://vp.univ-guelma.dz/pms/endpoints/{endpoint}.php`، form-urlencoded، body `{student_id}` (+`module_id` للـsyllabus، +`day` للـoccupancy). قائمة بيضاء للقراءة فقط (native.js:610-615، التنفيذ 642-668). الواجهة: `POST /api/pms/fetch` من `js/sec-campus.js`.

`get_dashboard_data` · `api_student_profile` · `get_student_modules` · `get_group_schedule` · `get_student_absences` · `get_student_exams` · `get_tutoring` · `get_student_stage` · `get_student_defense` · `get_occupancy_data` · `get_syllabus` · `get_news` · `get_announcements` · `get_all_notifications`

**خريطة فصل صارمة (تصحيح محمد 2026-12-27 — «كل الاقسام لي داخل جامعتي منفصلة كليا عن تطبيق بروغرس»):**

| الشاشة/القسم | المصدر الوحيد | Endpoint/حقول |
|---|---|---|
| جامعتي: التخصص | PMS | `get_dashboard_data.specialtyNameAr/Fr` |
| جامعتي: الدفعة/الفوج | PMS | `get_dashboard_data.section/group` أو `api_student_profile.data.section/Groupe` |
| جامعتي: إجمالي الغيابات + غياباتي | PMS | `get_dashboard_data.totalAbsences`، `get_student_absences` |
| جامعتي: المستوى، أستاذي الوصي/المشرف | PMS | `get_dashboard_data.lvlYearStr/tutorNameAr`، `get_tutoring` |
| الرزنامة كلها (رئيسية/جامعتي/جدولي الرسمي) | PMS | `get_group_schedule` `{schedule:[{semestre,jours,heure,mNameAr,type,nom_salle,eNameAr}],semA,semB}` — شبكة لكل سداسي من صفوفه وحدها |
| موديولاتي + منهاج، امتحاناتي، الأخبار، القاعات، التربص، المناقشة، تنبيهاتي، ملفي PMS | PMS | `get_student_modules`+`get_syllabus`، `get_student_exams`، `get_news`+`get_announcements`، `get_occupancy_data`، `get_student_stage`، `get_student_defense`، `get_all_notifications`، `api_student_profile` |
| الهوية، بطاقتا الطالب/الإقامة، النقاط، المواد/المعاملات، الإقامة/الغرفة، الوجبات، الديون، التبرئة، العطل، الإقصاءات، تسجيلاتي، ملفي الشامل | بروغرس/الوزارة | §1–§6 |
| النقل الحي، المكتبة | mybus / DSpace | §8/§9 |

أقسام موقع PMS الرسمي (vp.univ-guelma.dz/pms/، فُحص 2026-12-27): Mon Profil، Tableau de Bord، Actualités، Mes Absences، Emploi du Temps، Mes Modules، Tutorat، Mes Examens، Mes Annonces، Occupation de Salles، Mes Messages، Calendrier Pédagogique، Syllabus (+أقسام أستاذ/إدارة: Rapports d'Absence، Gestion CP، PV Examens، Espace Tuteur، Ma Spécialité، Planning Examens، Réunions CP). الموقع يعرض «Application Mobile PMS Étudiant» وزر APK رابطه https://vp.univ-guelma.dz/pms/pms_student.apk (محمد 2026-12-27، تأكد من HTML الخام عبر Wayback)؛ التنزيل من VM يفشل Empty reply من IP أجنبي فما تفكك، ومحمد ينزله من هاتفه إن احتجنا؛ الأقسام والendpoints موثقة من الموقع + sec-campus/native.js في الأصلي المفكك، وهي مطابقة لقائمتنا. خلط كان موجودا وتصلح: تخصص جامعتي من `ofLlFiliereArabe` (بروغرس)، فوجها من groupLine (بروغرس)، غياباتها fallback لوزارة، مستواها من بطاقة بروغرس، جدولها من رزنامة بروغرس، وإعلانات كلية RSS داخلها — كلها راحت، والرزنامة في الرئيسية وجدولي الرسمي ولات PMS.

**تفكيك APK PMS الرسمي (2026-12-27، رفعه محمد على Drive، 52M):** تطبيق Flutter
(libflutter/libapp.so) مع Firebase Messaging وflutter_map (OSM/OSRM خرائط ومسارات)
ورابطي ANPDP للخصوصية وصور أخبار من `ent.univ-guelma.dz/board/uploads/`.
Endpoints الرسمي 18 في `vp.univ-guelma.dz/pms/endpoints/`: قائمتنا (13 جماعية +
`get_syllabus` + `auth_router`) مطابقة حرفيا، وزاد 3 ما كانوش عندنا:
`action_notifications.php` (POST student_id+action: read_single/read_all/delete،
مع حفظ محلي read_notifs_/deleted_notifs_)، `api_forgot_password.php`
(username+new_password)، `api_save_token.php` (حفظ توكن FCM للإشعارات —
UPP بلا Firebase فلا يطبق). أضيفا في Campus.java: `pmsNotificationAction`،
`pmsForgotPassword` (بطلب صريح فقط). الدخول username/password form كيما عندنا،
والجلسة student_id في كل نداء. لا أسرار مضمنة ظاهرة غير إعدادات Firebase العامة.

إعلانات الكلية RSS عامة بلا دخول، ثلاثة فروع حرفيا (تستعمل في أخبار ملفي الشامل برك، ماشي داخل جامعتي): `all=https://fsecg.univ-guelma.dz/ar/rss.xml`،
`fac=https://fsecg.univ-guelma.dz/ar/taxonomy/term/15/feed`،
`com=https://fsecg.univ-guelma.dz/ar/taxonomy/term/14/feed`؛
الواجهة `/api/pms/faculty?feed=all|fac|com` ترجع `{items:[{title,link,date,excerpt}]}` حتى 15 (native.js:670-696).
`get_syllabus` يحتاج `module_id` (من `id|module_id` في get_student_modules) فلا يجلب جماعيا،
و`get_occupancy_data` يبعث `day` فرنسيا `dimanche..jeudi` (الجمعة/السبت → dimanche).

---

## 8. Transport — النقل الحي (mybus)

بلا توكن. `js/native.js:1384-1475`، المستهلك `js/sec-transport.js:264-265,381`.

| Upstream | واجهة قديمة | يرجع |
|---|---|---|
| `GET https://mybus.mesrs.dz/api/nearby-lines?lat=&lng=` | `/api/bus/nearby?lat=&lng=` | خطوط قريبة (حد 15؛ إحداثيات افتراضية قالمة 36.4627, 7.4350) |
| `GET https://mybus.mesrs.dz/api/searchlines/{q}` | `/api/bus/search?q=` | بحث خطوط |
| `GET https://mybus.mesrs.dz/api/starts/{lineId}?page=` | `/api/bus/starts/{lineId}?page=` | انطلاقات الخط (paginated: `meta.current_page/last_page/per_page`)، حالات عربية مترجمة (`AVAILABLE→متاح` إلخ) |

تطبيع native.js: الخط الخام `{id,name_fr:"fr|ar",name_ar,start,end,agency_name,distance,lat,lng}`
يُفصل على `|` إلى `name_fr/name_ar/start_fr/start_ar/end_fr/end_ar` ويرتب بالمسافة،
والقريب يحد بـ15. الانطلاقة `{time,bus,status,stops:[{name_fr,name_ar,is_station}]}`
تزيد `status_ar` من `STATUS_AR` (AVAILABLE/SEATED/NOT_AVAILABLE/IN_SERVICE/ON_WAY/CONFIRMED/CANCELED/CANCELED_NA).
بحث الخطوط يقبل 2..60 حرفا. الإحداثيات الافتراضية قالمة 36.4627, 7.4350.

---

## 9. Library — المكتبة

### 9.1 DSpace (المسار الحي، بلا دخول) — app.js:3983-4200

مستودعان: `https://dspace.ummto.dz` (تيزي وزو) و`https://dspace.ufc.dz` (UFC). API قياسي DSpace 7:

| Endpoint | يرجع |
|---|---|
| `GET {base}/server/api/discover/search/objects?query={q}&size=20&page=0` | نتائج البحث (`_embedded.searchResult._embedded.objects[]. _embedded.indexableObject` بـ`uuid,name,metadata` و`dc.contributor.author/dc.date.issued/dc.type`) |
| `GET {base}/server/api/core/items/{itemUuid}/bundles` | حزم الملفات |
| `GET {base}/server/api/core/bundles/{bundleUuid}/bitstreams?size=50` | الملفات |
| `GET {base}/server/api/core/bitstreams/{pdfUuid}/content` | محتوى PDF (يفتح في متصفح النظام) |

داخل APK النداءات تمر عبر `PortalNative.dspaceJson/dspaceBytes` (native.js:1778-1813) لتفادي CORS.

### 9.2 Scribd (اكتشاف عبر backend + مشغل رسمي)

- `POST {backend}/api/scribd/search` (app.js:4221) — **ملاحظة: ما لقيتش route بهذا الاسم في backend الحالي؛ يحتاج تحقق حي.**
- العرض: `https://www.scribd.com/embeds/{id}/content` (app.js:4264).

### 9.3 Moodle (شبه متقاعدة — تعليق في الكود: «moodle retired: needs per-student login»، app.js:3931)

`GET https://elearning.univ-guelma.dz/webservice/rest/server.php?wstoken=…&wsfunction=…&moodlewsrestformat=json` (native.js:1602-1710) بتوكن ماستر مضمّن في التطبيق (لا يُنسخ هنا). الدوال: `core_webservice_get_site_info`، `core_enrol_get_users_courses`، `core_course_get_categories`، `core_course_get_courses_by_field`، `core_course_get_contents`، `core_enrol_get_course_enrolment_methods`. **قرار لـUPP: غالباً تُحذف.**

---

## 10. Exams / Other — خدمات الـbackend القديم

هذي على Render backend، ماشي وزارة. UPP يقرر يعاود يبنيها ولا يحذفها:

| Endpoint | منين | وش يدير |
|---|---|---|
| `GET /api/exams` و`GET /api/guest/exams` | app.js:128، portal-notify.js:309 | تواريخ امتحانات يدخلها الأدمن (تذكيرات)؛ guest بلا دخول |
| `GET /api/subjects`، `POST/DELETE /api/admin/subjects`، `POST/DELETE /api/admin/exams` | app.py:562,1399-1455 | إدارة المواد/الامتحانات |
| `GET /api/schedule` / `POST /api/schedule` | app.py:1093-1120 | جدول مخزن عند السيرفر |
| `POST /api/auth/register|login|forgot-password|verify-otp|reset-password`، `GET /api/auth/me`، `POST /api/auth/logout` | app.py:1122-1397 | حسابات خاصة بالبوابة (منفصلة عن Progres) + OTP بالإيميل |
| `GET /app/update.json` + `GET /app/releases/{file}` | app.py:506,542؛ js/portal-update.js:58 | **قناة التحديث:** `{versionCode, versionName, apkUrl, sha256, size, mandatory}`؛ `mandatory=true` ما يتسكتش |
| `GET /api/health`، `GET /api/services-health`، `GET /api/stats`، `POST /api/visit` | app.py:1777-1813,579-600 | صحة/إحصائيات |
| `POST /api/progres/relay-register`، `GET /api/progres/debug` | app.py:809,920 | relay قديم للدخول عبر Cloudflare tunnel (`PROGRES_RELAY_URL`) — **لا يُنقل لـUPP** |

Blueprints الـbackend تعاود نفس مسارات §2-§8 (`services/academic_service.py`، `onou_service.py`، `bus_service.py`، `pms_service.py`، `inscription_service.py` على `/api/inscription`، `campus_service.py` على `/api/campus` — الأخيران ما لقيتش مستهلك ليهم في `js/` الحالي).

---

## 11. أعطال وسلوكيات معروفة (من الكود)

1. **صورة 500:** عطل وزارة في معالجة الصورة المخزنة لبعض الحسابات؛ طلب مشترك واحد + تذكّر الفشل 6 ساعات + بديل حرف الاسم (§4).
2. **توكن ينتهي بلا refresh:** التجديد إعادة دخول صامتة من خزنة الجهاز فقط؛ بلا خزنة = شاشة دخول (§1.3).
3. **401 في منتصف الجلسة:** تجديد صامت مرة + إعادة الطلب، في طبقتين (app.js وnative.js).
4. **404 على academic:** إعادة محاولة بإضافة `/{uuid}` لآخر المسار (§5).
5. **ردود فارغة/غير JSON** على dettes/absences/exclusions/conges تتحول `[]` بدل خطأ (native.js:866).
6. **كاش عدواني:** نقاط 15د، بطاقات/أكاديمي 30د، banner 3سا، wilaya/residence 12سا، gs 20سا، depots ساعة — كلها `pn_cache:` في localStorage، تتمسح جزئياً عند دخول جديد. سبب محتمل لشكاوى «البيانات ما تتبدلش».
7. **GS token يترفض:** مسح + login جديد مرة وحدة (§6).
8. **Backend free-tier ينام:** دخول الويب يعاود حتى 3 مرات بفاصل 8 ثواني.
9. **أسرار مضمّنة في APK:** سر توقيع GS وتوكن Moodle الماستر مقروءين من التطبيق — قرار أمني لازم يتاخذ في UPP قبل النقل.
10. **QR عبر خدمة خارجية** (qrserver) وفيه uuid في الرابط — UPP يقدر يولّد QR محلياً.
11. **UA متصفح مزيف** في كل طلبات الوزارة — الخوادم قد ترفض UA التطبيق الأصلي؛ يحتاج تحقق حي قبل تغييره.

## 12. غامض / يحتاج تجربة حية

- شكل ردود api-webetu الدقيق لكل endpoint (الحقول مستنتجة من الاستهلاك، ماشي من توثيق) — خاصة `bilans` و`noteExamens` و`seanceEmploi`.
- هل `x-ind-id`/`x-dia-id` إجبارية ولا اختيارية.
- `/api/scribd/search` ما عندوش route في الـbackend الحالي — ميت ولا في نسخة أخرى؟
- `inscription`/`campus` blueprints بلا مستهلك واجهة — ميتة غالباً.
- مدة صلاحية JWT الفعلية وحدود rate-limit عند الوزارة.
- ~~هل PMS يخدم بنفس كلمة سر Progres~~ حسمها محمد 2026-12-27: نفس الحساب وكلمة السر، الرقم يتحول 2025←2525.

---

## 13. حالة UPP الأصلي مقابل هذه الخريطة (2026-12-27)

- مربوط مباشرة من الهاتف: دخول Progres، بطاقات/هوية/صورة (بذاكرة فشل 6 سا كـcloud-copy)/شعار مؤسسة،
  نقاط (bilans/exams/cc/annual)، رزنامة، مواد/معاملات، مجموعة وفوج، إقامة وغرفة، تجديد إقامة،
  طعن recours (امتحان/CC × سبب 1/2)، وصل quittance في المتصفح، ديون/عطلة/غيابات/إقصاءات/إبراء
  (بنسبة validee/5)، امتحانات رسمية، فترات/سنة جارية، إعلانات وزارة، طلب نقل/SETRAM،
  PMS قالمة (13 نقطة جماعية + get_syllabus بـmodule_id + occupancy بـday)، RSS الكلية بفروعها الثلاثة،
  نقل mybus (قريب/بحث/انطلاقات بتطبيع native.js)، مكتبة DSpace (بحث + سلسلة PDF وفتحه).
- إعادة `/{uuid}` على 404 في UPP محصورة في مسارات academic ما عدا banner كما native.js،
  و`x-dia-id` يتبع dia الطلب.
- غير منقول عمدا: Moodle بتوكن ماستر مضمّن، Scribd (بلا route backend مؤكد)،
  خدمات backend القديم (حسابات/OTP/مواد أدمن/relay)، وسر توقيع GS لا يوجد في هذه الوثيقة.
