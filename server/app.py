#!/usr/bin/env python3
"""خادم مسؤول UPP: إحصائيات مجهولة، إعلانات، إشعارات، دعم، توقيع GS.

على نمط خادم وجبات الجامعة: التطبيق لا يعتمد عليه في الأساسيات.
الإحصائيات مجهولة (معرف تثبيت عشوائي ونسخة وولاية، ولا تحسب إلا
بعد دخول ناجح بولاية معروفة). هوية مرسل الدعم (اسم/رقم تسجيل/
ولاية/إقامة) ترفق دائما مع رسالته بتنبيه واضح للمرسل، لكنها محجوبة:
لا تظهر في قائمة المسؤول ولا في أي نقطة عامة، ولا تكشف إلا
للمسؤول وحده بعد إعادة إدخال كلمة مروره عند الحاجة أو الإساءة،
وكل كشف يسجل في support_reveals. بلا كلمة سر للطالب أبدا.

التشغيل: ADMIN_PASSWORD=... python3 app.py  (المنفذ من PORT، افتراضي 8080)
النشر: Render خدمة ويب بايثون. البيانات في Neon Postgres عبر
DATABASE_URL في متغيرات Render فقط (كيما وجبات الجامعة) حتى لا تتصفر
عند إعادة التشغيل؛ بلا DATABASE_URL يرجع لملف SQLite محلي للتطوير.
FCM اختياري: FCM_PROJECT_ID + FCM_SERVICE_ACCOUNT_JSON (محتوى مفتاح
الخدمة في متغيرات Render فقط) أو GOOGLE_APPLICATION_CREDENTIALS (ملف) وPyJWT/cryptography في requirements.txt؛ بلا ذلك تسجل الإعلانات
والإشعارات ويصل الإعلان بشريط التطبيق عند الجلب.

التأمين:
- حد تخمين مصادقة المسؤول والمطالبة لكل IP: 5 فشل/10 دقائق ثم قفل
  متصاعد 1/5/15/60 دقيقة (429 + Retry-After)، والنجاح يصفر العداد.
  الـIP من أول X-Forwarded-For بعد التحقق أنه IP صالح، وإلا عنوان الاتصال.
- حد إغراق لكل IP: events 60/دقيقة، support 10/10دقائق (و3/10دقائق
  لكل installId)، gs/sign 60/دقيقة، GET عام 300/دقيقة (health معفى)،
  وPOST عام 600/دقيقة.
- ترويسات أمان في كل رد، طرق غير مدعومة 405 JSON، Content-Type JSON
  إجباري للـPOST، وجسم أقصاه 65536 بايت.
- POST /api/gs/sign يوقع HMAC-SHA256 بصيغة ts|nonce|body بسر GS_SECRET
  من متغيرات البيئة فقط؛ بلا السر يرجع 503 ولا يكشف السر أبدا.
- المطالبة معطلة (403 claim_disabled) إن غاب ADMIN_CLAIM_CODE ولم تنجز
  المطالبة بعد؛ بعد إنجازها تتحقق من كلمة المرور فقط.
"""
import hashlib
import hmac
import ipaddress
import json
import math
import os
import re
import secrets
import sqlite3
import threading
import time
import urllib.request
from collections import deque
from datetime import date, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

DB_PATH = os.environ.get("DATABASE_PATH", os.path.join(
    os.path.dirname(os.path.abspath(__file__)), "upp-admin.db"))
DATABASE_URL = os.environ.get("DATABASE_URL", "")
ADMIN_PASSWORD = os.environ.get("ADMIN_PASSWORD", "")
# رمز مطالبة مرة واحدة: يولد عند النشر ويوضع في متغيرات Render وفي
# local-secrets.properties عند البناء فقط، ولا ينشر في المستودع أبدا.
# بعد إنجاز المطالبة يحذف من البيئة؛ الكود يتجاهله بعدها أصلا.
ADMIN_CLAIM_CODE = os.environ.get("ADMIN_CLAIM_CODE", "")
# سر توقيع GS: في متغيرات Render فقط، لا في المستودع ولا في التطبيق.
GS_SECRET = os.environ.get("GS_SECRET", "")
FCM_PROJECT_ID = os.environ.get("FCM_PROJECT_ID", "")
FCM_TOPIC = "upp-announcements"

MAX_BODY = 65536
AUTH_MAX_FAILS = 5
AUTH_WINDOW = 600                 # 10 دقائق
AUTH_LOCKS = (60, 300, 900, 3600)  # 1/5/15/60 دقيقة
AUTH_FORGET_AFTER = 86400         # تصفير مستوى القفل بعد يوم بلا فشل
GS_TS_SKEW = 300                  # 5 دقائق
GS_BODY_MAX = 8192

INSTALL_ID_RE = re.compile(
    r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-"
    r"[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
VERSION_RE = re.compile(r"[0-9A-Za-z][0-9A-Za-z._+\-]{0,31}")
NONCE_RE = re.compile(r"[0-9a-fA-F]{8,128}")
WILAYA_RE = re.compile(r"[0-9]{1,2}")
GS_TOKEN_RE = re.compile(r"(?<![0-9A-Za-z_])\"?token\"?\s*[:=]\s*\"?[^\s\",&}]+")
CONTROL_RE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")

GET_PATHS = {"/health", "/api/notifications", "/api/announcements",
             "/api/admin/stats", "/api/admin/support", "/api/admin/history"}
POST_PATHS = {"/api/events", "/api/support", "/api/support/replies",
              "/api/support/followup", "/api/gs/sign",
              "/api/admin/claim", "/api/admin/password",
              "/api/admin/announcements", "/api/admin/notifications",
              "/api/admin/support/reply", "/api/admin/support/read",
              "/api/admin/support/delete", "/api/admin/support/bulk",
              "/api/admin/support/block",
              "/api/admin/support/reveal",
              "/api/admin/history/delete", "/api/admin/identity",
              "/api/admin/identity/check"}

SCHEMA = """
    CREATE TABLE IF NOT EXISTS events(
        install_id TEXT, event TEXT, version TEXT, version_code INTEGER,
        wilaya TEXT, day TEXT, ts BIGINT);
    CREATE TABLE IF NOT EXISTS announcements(
        id {serial}, title TEXT, body TEXT, ts BIGINT, client_id TEXT,
        wilaya TEXT, enabled INTEGER DEFAULT 1, scheduled_at BIGINT);
    CREATE TABLE IF NOT EXISTS notifications(
        id {serial}, title TEXT, body TEXT, pushed INTEGER, ts BIGINT,
        client_id TEXT, scheduled_at BIGINT);
    CREATE TABLE IF NOT EXISTS support(
        id {serial}, install_id TEXT, text TEXT, ts BIGINT,
        is_read INTEGER DEFAULT 0, thread_hash TEXT, client_id TEXT,
        version TEXT, sender_name TEXT, sender_reg TEXT,
        sender_wilaya TEXT, sender_residence TEXT,
        sender_install_hash TEXT);
    CREATE TABLE IF NOT EXISTS support_blocks(
        block_key TEXT PRIMARY KEY, ts BIGINT);
    CREATE TABLE IF NOT EXISTS support_reveals(
        id {serial}, support_id INTEGER, ts BIGINT);
    CREATE TABLE IF NOT EXISTS support_replies(
        id {serial}, support_id INTEGER, sender TEXT, text TEXT,
        ts BIGINT, client_id TEXT);
    CREATE TABLE IF NOT EXISTS admin_auth(
        id INTEGER PRIMARY KEY, salt TEXT, hash TEXT, ts BIGINT);
    CREATE TABLE IF NOT EXISTS admin_identity(
        id INTEGER PRIMARY KEY, salt TEXT, hash TEXT, ts BIGINT);
    CREATE INDEX IF NOT EXISTS idx_events_install
        ON events(install_id, day);
    CREATE INDEX IF NOT EXISTS idx_events_day ON events(day);
"""


def _env(name, fallback):
    """متغير بيئة حي إن وجد (حتى لو فارغ)، وإلا قيمة بدء التشغيل."""
    return os.environ[name] if name in os.environ else fallback


# ---------------------------------------------------------------- حدود المعدل
_STATE_LOCK = threading.Lock()
_BUCKETS = {}   # مفتاح -> deque طوابع زمنية (نافذة منزلقة)
_AUTH = {}      # ip -> {"fails": [...], "level": int, "lock_until": float,
                #        "last": float}


def _prune_locked(now):
    """منع نمو الذاكرة بلا حد عند تدوير مفاتيح كثيرة."""
    if len(_BUCKETS) > 10000:
        for key in [k for k, dq in _BUCKETS.items()
                    if not dq or now - dq[-1] > 3600]:
            del _BUCKETS[key]
    if len(_AUTH) > 10000:
        for ip in [k for k, st in _AUTH.items()
                   if st["lock_until"] <= now
                   and now - st["last"] > AUTH_FORGET_AFTER]:
            del _AUTH[ip]


def rate_hit(specs):
    """فحص وتسجيل ذري لعدة حدود [(key, limit, window)].

    يرجع 0 عند القبول (ويسجل الطلب في كل الحدود)، أو ثواني الانتظار
    عند التجاوز (ولا يسجل الطلب المرفوض حتى لا يطيل العقوبة).
    """
    now = time.time()
    with _STATE_LOCK:
        _prune_locked(now)
        retry = 0
        for key, limit, window in specs:
            dq = _BUCKETS.get(key)
            if dq is None:
                dq = _BUCKETS[key] = deque()
            while dq and now - dq[0] >= window:
                dq.popleft()
            if len(dq) >= limit:
                retry = max(retry, math.ceil(dq[0] + window - now))
        if retry:
            return max(1, retry)
        for key, _limit, _window in specs:
            _BUCKETS[key].append(now)
        return 0


def auth_lock_retry(ip):
    """ثواني القفل المتبقية لهذا الـIP، أو 0 إن لم يكن مقفلا."""
    now = time.time()
    with _STATE_LOCK:
        st = _AUTH.get(ip)
        if st is None:
            return 0
        if st["lock_until"] > now:
            return max(1, math.ceil(st["lock_until"] - now))
        if now - st["last"] > AUTH_FORGET_AFTER:
            del _AUTH[ip]
        return 0


def auth_fail(ip):
    """تسجيل فشل مصادقة؛ يرجع ثواني القفل إن أطلق هذا الفشل قفلا."""
    now = time.time()
    with _STATE_LOCK:
        _prune_locked(now)
        st = _AUTH.get(ip)
        if st is None:
            st = _AUTH[ip] = {"fails": [], "level": 0,
                              "lock_until": 0.0, "last": now}
        if now - st["last"] > AUTH_FORGET_AFTER and st["lock_until"] <= now:
            st["level"] = 0
            st["fails"] = []
        st["last"] = now
        st["fails"] = [t for t in st["fails"] if now - t < AUTH_WINDOW]
        st["fails"].append(now)
        if len(st["fails"]) >= AUTH_MAX_FAILS:
            lock = AUTH_LOCKS[min(st["level"], len(AUTH_LOCKS) - 1)]
            st["level"] += 1
            st["lock_until"] = now + lock
            # تبقى الفشلات في النافذة: فشل جديد بعد انتهاء القفل
            # (وما زالت داخل 10 دقائق) يطلق القفل الأطول مباشرة.
            return lock
        return 0


def auth_success(ip):
    with _STATE_LOCK:
        _AUTH.pop(ip, None)


# ---------------------------------------------------------------- قاعدة البيانات
class Conn:
    """واجهة موحدة: Neon Postgres إن ضبط DATABASE_URL، وإلا SQLite محلي."""

    def __init__(self):
        self.pg = bool(DATABASE_URL)
        if self.pg:
            import psycopg2
            import psycopg2.extras
            self.raw = psycopg2.connect(DATABASE_URL)
            self.cur = self.raw.cursor(
                cursor_factory=psycopg2.extras.RealDictCursor)
            self.cur.execute(SCHEMA.format(serial="SERIAL PRIMARY KEY"))
            for table in ("announcements", "notifications"):
                self.cur.execute(
                    f"ALTER TABLE {table} ADD COLUMN IF NOT EXISTS "
                    "client_id TEXT")
                self.cur.execute(
                    f"CREATE UNIQUE INDEX IF NOT EXISTS {table}_client_id_idx "
                    f"ON {table}(client_id) WHERE client_id IS NOT NULL")
            # دعم قابل للرد (على نمط وجبات الجامعة): سر المحادثة
            # يخزن بهاشه فقط، والردود في جدولها، والمقروء علم.
            for col, typ in (("is_read", "INTEGER DEFAULT 0"),
                             ("thread_hash", "TEXT"),
                             ("client_id", "TEXT"), ("version", "TEXT"),
                             ("sender_name", "TEXT"),
                             ("sender_reg", "TEXT"),
                             ("sender_wilaya", "TEXT"),
                             ("sender_residence", "TEXT"),
                             ("sender_install_hash", "TEXT")):
                self.cur.execute(
                    f"ALTER TABLE support ADD COLUMN IF NOT EXISTS "
                    f"{col} {typ}")
            for table, cols in (
                    ("announcements", (("wilaya", "TEXT"),
                                       ("enabled", "INTEGER DEFAULT 1"),
                                       ("scheduled_at", "BIGINT"))),
                    ("notifications", (("scheduled_at", "BIGINT"),))):
                for col, typ in cols:
                    self.cur.execute(
                        f"ALTER TABLE {table} ADD COLUMN IF NOT EXISTS "
                        f"{col} {typ}")
            for table in ("support", "support_replies"):
                self.cur.execute(
                    f"CREATE UNIQUE INDEX IF NOT EXISTS {table}_client_id_idx "
                    f"ON {table}(client_id) WHERE client_id IS NOT NULL")
            self.raw.commit()
        else:
            self.raw = sqlite3.connect(DB_PATH)
            self.raw.row_factory = sqlite3.Row
            self.raw.executescript(
                SCHEMA.format(serial="INTEGER PRIMARY KEY AUTOINCREMENT"))
            for table in ("announcements", "notifications"):
                cols = [r[1] for r in self.raw.execute(
                    f"PRAGMA table_info({table})")]
                if "client_id" not in cols:
                    self.raw.execute(
                        f"ALTER TABLE {table} ADD COLUMN client_id TEXT")
                self.raw.execute(
                    f"CREATE UNIQUE INDEX IF NOT EXISTS {table}_client_id_idx "
                    f"ON {table}(client_id) WHERE client_id IS NOT NULL")
            for table, extra in (
                    ("announcements", (("wilaya", "TEXT"),
                                       ("enabled", "INTEGER DEFAULT 1"),
                                       ("scheduled_at", "BIGINT"))),
                    ("notifications", (("scheduled_at", "BIGINT"),))):
                have = [r[1] for r in self.raw.execute(
                    f"PRAGMA table_info({table})")]
                for col, typ in extra:
                    if col not in have:
                        self.raw.execute(
                            f"ALTER TABLE {table} ADD COLUMN {col} {typ}")
            cols = [r[1] for r in self.raw.execute(
                "PRAGMA table_info(support)")]
            for col, typ in (("is_read", "INTEGER DEFAULT 0"),
                             ("thread_hash", "TEXT"),
                             ("client_id", "TEXT"), ("version", "TEXT"),
                             ("sender_name", "TEXT"),
                             ("sender_reg", "TEXT"),
                             ("sender_wilaya", "TEXT"),
                             ("sender_residence", "TEXT"),
                             ("sender_install_hash", "TEXT")):
                if col not in cols:
                    self.raw.execute(
                        f"ALTER TABLE support ADD COLUMN {col} {typ}")
            for table in ("support", "support_replies"):
                self.raw.execute(
                    f"CREATE UNIQUE INDEX IF NOT EXISTS {table}_client_id_idx "
                    f"ON {table}(client_id) WHERE client_id IS NOT NULL")
            self.raw.commit()

    def execute(self, sql, params=()):
        if self.pg:
            self.cur.execute(sql.replace("?", "%s"), params)
            return self.cur
        return self.raw.execute(sql, params)

    def commit(self):
        self.raw.commit()

    def rollback(self):
        try:
            self.raw.rollback()
        except Exception:
            pass

    def close(self):
        self.raw.close()


def db():
    return Conn()


def fcm_send(title, body, notif_key="", topic=None, kind="announcement"):
    """دفع FCM لموضوع الإعلانات إن ربط، ويرجع True عند الإرسال فعلا."""
    creds_path = os.environ.get("GOOGLE_APPLICATION_CREDENTIALS", "")
    creds_json = os.environ.get("FCM_SERVICE_ACCOUNT_JSON", "")
    if not FCM_PROJECT_ID or not (creds_json or
            (creds_path and os.path.exists(creds_path))):
        return False
    try:
        import jwt  # PyJWT + cryptography
        creds = (json.loads(creds_json) if creds_json else
                 json.load(open(creds_path, encoding="utf-8")))
        now = int(time.time())
        assertion = jwt.encode(
            {"iss": creds["client_email"], "sub": creds["client_email"],
             "aud": "https://oauth2.googleapis.com/token",
             "iat": now, "exp": now + 3600,
             "scope": "https://www.googleapis.com/auth/firebase.messaging"},
            creds["private_key"], algorithm="RS256")
        req = urllib.request.Request(
            "https://oauth2.googleapis.com/token",
            data=("grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer"
                  "&assertion=" + assertion).encode(),
            headers={"Content-Type": "application/x-www-form-urlencoded"})
        token = json.load(urllib.request.urlopen(req, timeout=20))["access_token"]
        # Data-only عمدا: بلا notification payload لا يعرض النظام نسخة
        # وحده في الخلفية ثم يعرض التطبيق ثانية عند الجلب؛ PushService
        # يعرض مرة واحدة بمعرف ثابت ويمنع التكرار مع جلب الخادم.
        payload = {"message": {"topic": topic or FCM_TOPIC,
                               "android": {"priority": "high",
                                           "collapse_key": notif_key or "upp"},
                               "data": {"type": kind,
                                        "id": notif_key,
                                        "title": title, "body": body}}}
        req = urllib.request.Request(
            f"https://fcm.googleapis.com/v1/projects/{FCM_PROJECT_ID}/messages:send",
            data=json.dumps(payload).encode(),
            headers={"Authorization": "Bearer " + token,
                     "Content-Type": "application/json"})
        urllib.request.urlopen(req, timeout=20).read()
        return True
    except Exception:
        return False


def schedule_push(table, row_id, title, body, at):
    """دفع FCM عند وقت الجدولة؛ الصف يظهر داخل التطبيق من وقته
    حتى لو أعيد تشغيل الخادم (يعاد جدولته عند الإقلاع)."""
    delay = max(0, at - int(time.time()))
    prefix = "ann-" if table == "announcements" else "srv-"

    def fire():
        pushed = fcm_send(title, body, prefix + str(row_id))
        if pushed and table == "notifications":
            try:
                conn = db()
                conn.execute(
                    "UPDATE notifications SET pushed=1 WHERE id=?",
                    (row_id,))
                conn.commit()
                conn.close()
            except Exception:
                pass

    timer = threading.Timer(delay, fire)
    timer.daemon = True
    timer.start()


def reschedule_pending():
    try:
        conn = db()
        now = int(time.time())
        for table in ("announcements", "notifications"):
            for r in conn.execute(
                    f"SELECT id,title,body,scheduled_at FROM {table} "
                    "WHERE scheduled_at IS NOT NULL AND scheduled_at>?",
                    (now,)):
                schedule_push(table, r["id"], r["title"], r["body"],
                              r["scheduled_at"])
        # متأخر غير مدفوع (نوم/إعادة تشغيل وقت الجدولة): ادفعه الآن
        # بدل ضياعه، ما دام حديثا (يوم واحد) حتى لا يفاجئ القديم.
        for r in conn.execute(
                "SELECT id,title,body FROM notifications "
                "WHERE scheduled_at IS NOT NULL AND scheduled_at<=? "
                "AND scheduled_at>? AND (pushed IS NULL OR pushed=0)",
                (now, now - 86400)):
            schedule_push("notifications", r["id"], r["title"],
                          r["body"], now)
        conn.close()
    except Exception:
        pass


class HttpError(Exception):
    def __init__(self, code, error):
        super().__init__(error)
        self.code = code
        self.error = error


def _no_dup_object(pairs):
    obj = {}
    for key, value in pairs:
        if key in obj:
            raise ValueError("duplicate key")
        obj[key] = value
    return obj


def _bad_constant(_value):
    raise ValueError("bad constant")


class Handler(BaseHTTPRequestHandler):
    server_version = "UPP"
    sys_version = ""
    timeout = 30

    def log_message(self, *args):
        pass

    def address_string(self):
        return self.client_address[0]

    # ------------------------------------------------------------ الردود
    def reply(self, code, obj, extra_headers=None):
        data = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Content-Security-Policy", "default-src 'none'")
        self.send_header("Strict-Transport-Security",
                         "max-age=31536000; includeSubDomains")
        self.send_header("Connection", "close")
        for name, value in (extra_headers or {}).items():
            self.send_header(name, str(value))
        self.end_headers()
        if getattr(self, "command", "") != "HEAD":
            self.wfile.write(data)

    def send_error(self, code, message=None, explain=None):
        # حتى أخطاء تحليل الطلب نفسه تخرج JSON بترويسات الأمان،
        # وبلا أي تفصيل من رسالة الخطأ الداخلية.
        try:
            if code == 501:  # طريقة غير منفذة في BaseHTTPRequestHandler
                self.reply(405, {"ok": False, "error": "method_not_allowed"},
                           {"Allow": "GET, POST"})
            else:
                self.reply(code, {"ok": False, "error": "bad_request"})
        except Exception:
            pass

    def reply_rate_limited(self, retry):
        return self.reply(429, {"ok": False, "error": "rate_limited",
                                "retryAfter": retry},
                          {"Retry-After": retry})

    def reply_method_not_allowed(self, allow):
        return self.reply(405, {"ok": False, "error": "method_not_allowed"},
                          {"Allow": allow})

    # ------------------------------------------------------------ مساعدات
    def client_ip(self):
        # آخر X-Forwarded-For: القيم الأولى يكتبها العميل نفسه
        # فيزورها لتجاوز حدود المعدل وقفل المصادقة، والأخيرة
        # يضيفها بروكسي Render الموثوق.
        forwarded = self.headers.get_all("X-Forwarded-For") or []
        if forwarded:
            last = ",".join(forwarded).rsplit(",", 1)[-1].strip()
            try:
                return str(ipaddress.ip_address(last))
            except ValueError:
                pass
        return self.client_address[0]

    def path_only(self):
        if len(self.path) > 2048:
            raise HttpError(414, "uri_too_long")
        try:
            return urlsplit(self.path).path
        except ValueError:
            raise HttpError(400, "bad_request")

    @staticmethod
    def is_admin_path(path):
        return path == "/api/admin" or path.startswith("/api/admin/")

    def read_json_body(self):
        """Content-Type JSON إجباري، حد جسم، وJSON كائن بلا مفاتيح مكررة."""
        types = self.headers.get_all("Content-Type") or []
        if len(types) != 1:
            raise HttpError(415, "unsupported_media_type")
        parts = [p.strip() for p in types[0].split(";")]
        media = parts[0].lower()
        if media != "application/json" and not (
                media.startswith("application/") and media.endswith("+json")):
            raise HttpError(415, "unsupported_media_type")
        for param in parts[1:]:
            if param.lower().startswith("charset="):
                charset = param.split("=", 1)[1].strip().strip('"').lower()
                if charset not in ("utf-8", "utf8"):
                    raise HttpError(415, "unsupported_media_type")
        if self.headers.get("Transfer-Encoding") is not None:
            raise HttpError(400, "bad_request")
        lengths = self.headers.get_all("Content-Length") or []
        if len(lengths) != 1 or not lengths[0].strip().isdigit():
            raise HttpError(411, "length_required")
        n = int(lengths[0].strip())
        if n > MAX_BODY:
            raise HttpError(413, "too_large")
        if n <= 0:
            raise HttpError(400, "bad_json")
        raw = self.rfile.read(n)
        if len(raw) != n:
            raise HttpError(400, "bad_json")
        try:
            data = json.loads(raw.decode("utf-8"),
                              object_pairs_hook=_no_dup_object,
                              parse_constant=_bad_constant)
        except Exception:
            raise HttpError(400, "bad_json")
        if not isinstance(data, dict):
            raise HttpError(400, "bad_json")
        return data

    def claimed(self, conn):
        return conn.execute(
            "SELECT salt,hash FROM admin_auth WHERE id=1").fetchone()

    @staticmethod
    def password_matches(row, password_bytes):
        digest = hashlib.pbkdf2_hmac(
            "sha256", password_bytes, bytes.fromhex(row["salt"]),
            120000).hex()
        return hmac.compare_digest(digest, row["hash"])

    def password_ok(self, conn, given):
        if not given or len(given) > 256:
            return False
        row = self.claimed(conn)
        if row:
            return self.password_matches(row, given)
        expected = _env("ADMIN_PASSWORD", ADMIN_PASSWORD)
        return bool(expected) and hmac.compare_digest(
            given, expected.encode("utf-8"))

    def admin_authorized(self, conn):
        headers = self.headers.get_all("X-Admin-Password") or []
        if len(headers) != 1:
            return False
        # الترويسات تقرأ latin-1؛ إعادة ترميزها تستعيد بايتات السلك
        # كما أرسلت (UTF-8) فتطابق هاش كلمة المرور من المطالبة.
        return self.password_ok(
            conn, headers[0].encode("latin-1", "ignore"))

    def admin_gate(self, conn, ip):
        """True إن مصرح (ويصفر عداد الفشل)، وإلا يرد 401/429 ويرجع False."""
        if self.admin_authorized(conn):
            auth_success(ip)
            return True
        lock = auth_fail(ip)
        if lock:
            self.reply_rate_limited(lock)
        else:
            self.reply(401, {"ok": False, "error": "auth"})
        return False

    # ------------------------------------------------------------ GET
    def do_GET(self):
        try:
            self._get()
        except HttpError as err:
            self.reply(err.code, {"ok": False, "error": err.error})
        except (BrokenPipeError, ConnectionResetError):
            pass
        except Exception:
            try:
                self.reply(500, {"ok": False, "error": "server_error"})
            except Exception:
                pass

    def _get(self):
        path = self.path_only()
        ip = self.client_ip()
        if path == "/health":
            return self.reply(200, {"ok": True, "supportReplies": True,
                                        "installsFix": True, "auditFix": True,
                                        "risksFix": True, "statsFix": True,
                                        "installAfterLogin": True,
                                        "supportIdentity": True,
                                        "supportIdentityReveal": True,
                                        "supportIdentityResidence": True})
        if path in POST_PATHS:
            return self.reply_method_not_allowed("POST")
        if self.is_admin_path(path):
            retry = auth_lock_retry(ip)
            if retry:
                return self.reply_rate_limited(retry)
        retry = rate_hit([(f"get:{ip}", 300, 60)])
        if retry:
            return self.reply_rate_limited(retry)
        conn = db()
        try:
            if path == "/api/notifications":
                rows = conn.execute(
                    "SELECT id,title,body,ts FROM notifications "
                    "WHERE scheduled_at IS NULL OR scheduled_at<=? "
                    "ORDER BY id DESC LIMIT 20",
                    (int(time.time()),)).fetchall()
                return self.reply(200, {"ok": True, "notifications": [
                    dict(r) for r in rows]})
            if path == "/api/announcements":
                rows = conn.execute(
                    "SELECT id,title,body,wilaya FROM announcements "
                    "WHERE COALESCE(enabled,1)=1 AND "
                    "(scheduled_at IS NULL OR scheduled_at<=?) "
                    "ORDER BY id DESC LIMIT 5",
                    (int(time.time()),)).fetchall()
                return self.reply(200, {"ok": True, "announcements": [
                    {"id": "ann-" + str(r["id"]), "title": r["title"],
                     "body": r["body"], "wilaya": r["wilaya"] or ""}
                    for r in rows]})
            if self.is_admin_path(path):
                if not self.admin_gate(conn, ip):
                    return
                if path == "/api/admin/support":
                    return self.admin_support_list(conn)
                if path == "/api/admin/history":
                    notifs = conn.execute(
                        "SELECT id,title,body,ts,scheduled_at,pushed "
                        "FROM notifications ORDER BY id DESC LIMIT 50"
                    ).fetchall()
                    anns = conn.execute(
                        "SELECT id,title,body,ts,scheduled_at,wilaya,enabled "
                        "FROM announcements ORDER BY id DESC LIMIT 50"
                    ).fetchall()
                    return self.reply(200, {
                        "ok": True,
                        "notifications": [dict(r) for r in notifs],
                        "announcements": [dict(r) for r in anns]})
                if path == "/api/admin/stats":
                    return self.reply(200, {"ok": True,
                                            "stats": self.stats(conn)})
                return self.reply(404, {"ok": False, "error": "not_found"})
            return self.reply(404, {"ok": False, "error": "not_found"})
        finally:
            conn.close()

    # سجلات التجربة القديمة (حدث Neon التجريبي 2026-12-27 بولاية
    # test ونسخة *-neon-test) لا تحسب تثبيتا ولا نشاطا ولا ولاية:
    # كانت تظهر في اللوحة كأنها طالب ثالث وهي ليست هاتفا أصلا.
    # النمط يمر معاملا لا حرفيا في SQL: % الحرفية يكسرها psycopg2
    # على Neon (يفسرها موضع معامل) فيرجع /api/admin/stats بـ500
    # وتظهر اللوحة «—» و«تعذر جلب الإحصائيات» (عطل 0.9.40).
    TEST_FILTER = ("COALESCE(wilaya,'')<>'test' "
                   "AND COALESCE(version,'') NOT LIKE ?")
    TEST_PATTERN = "%-neon-test"

    def stats(self, conn):
        today = date.today().isoformat()
        week = (date.today() - timedelta(days=7)).isoformat()
        f = self.TEST_FILTER
        # التثبيت لا يحسب إلا بحدث install وولاية معروفة معا:
        # أحداث السبلاش قبل الدخول (ولاية مجهولة) من النسخ القديمة
        # لا تعد تثبيتا ولا نشاطا حتى يصل نفس المعرف بولايته بعد
        # دخول ناجح، فتختفي «غير معروفة» من اللوحة نهائيا.
        versions, wilayas, detail = {}, {}, []
        rows = conn.execute(
            f"SELECT install_id, event, version, wilaya, day, ts "
            f"FROM events WHERE {f} ORDER BY ts",
            (self.TEST_PATTERN,)).fetchall()
        by_id = {}
        for r in rows:
            d = by_id.setdefault(r["install_id"], {
                "firstDay": r["day"], "lastDay": r["day"],
                "firstVersion": r["version"] or "",
                "version": "", "wilaya": "",
                "installs": 0, "loginDays": set(), "days": set()})
            d["lastDay"] = r["day"]
            d["days"].add(r["day"])
            if r["version"]:
                d["version"] = r["version"]
            w = (r["wilaya"] or "").strip()
            if w and w.isdigit():
                d["wilaya"] = str(int(w))
            if r["event"] == "install":
                d["installs"] += 1
            elif r["event"] == "login":
                d["loginDays"].add(r["day"])
        qualified = {i: d for i, d in by_id.items()
                     if d["installs"] > 0 and d["wilaya"]}
        installs = len(qualified)
        logins_today = sum(1 for d in qualified.values()
                           if today in d["loginDays"])
        active_week = sum(1 for d in qualified.values()
                          if any(day >= week for day in d["days"]))
        for install_id, d in sorted(
                qualified.items(), key=lambda kv: kv[1]["firstDay"]):
            v = d["version"] or "غير معروفة"
            versions[v] = versions.get(v, 0) + 1
            wilayas[d["wilaya"]] = wilayas.get(d["wilaya"], 0) + 1
            detail.append({
                # بصمة قصيرة للتمييز في اللوحة، لا المعرف نفسه
                "id": hashlib.sha256(
                    install_id.encode()).hexdigest()[:8],
                "firstDay": d["firstDay"], "lastDay": d["lastDay"],
                "firstVersion": d["firstVersion"],
                "version": d["version"], "wilaya": d["wilaya"],
                "installEvents": d["installs"],
                "loginDays": len(d["loginDays"])})
        support_unread = conn.execute(
            "SELECT COUNT(*) n FROM support WHERE COALESCE(is_read,0)=0"
        ).fetchone()["n"]
        support_total = conn.execute(
            "SELECT COUNT(*) n FROM support").fetchone()["n"]
        return {"installs": installs, "loginsToday": logins_today,
                "activeWeek": active_week, "versions": versions,
                "wilayas": wilayas, "installDetail": detail,
                "supportUnread": support_unread,
                "supportTotal": support_total}

    # ------------------------------------------------------------ POST
    def do_POST(self):
        try:
            self._post()
        except HttpError as err:
            self.reply(err.code, {"ok": False, "error": err.error})
        except (BrokenPipeError, ConnectionResetError):
            pass
        except Exception:
            try:
                self.reply(500, {"ok": False, "error": "server_error"})
            except Exception:
                pass

    def _post(self):
        path = self.path_only()
        ip = self.client_ip()
        if path in GET_PATHS:
            return self.reply_method_not_allowed("GET")
        if self.is_admin_path(path):
            retry = auth_lock_retry(ip)
            if retry:
                return self.reply_rate_limited(retry)
        retry = rate_hit([(f"post:{ip}", 600, 60)])
        if retry:
            return self.reply_rate_limited(retry)
        if path not in POST_PATHS and not self.is_admin_path(path):
            return self.reply(404, {"ok": False, "error": "not_found"})
        data = self.read_json_body()
        if path == "/api/events":
            retry = rate_hit([(f"events:{ip}", 60, 60)])
            if retry:
                return self.reply_rate_limited(retry)
            return self.handle_events(data)
        if path in ("/api/support/replies", "/api/support/followup"):
            retry = rate_hit([(f"support-read:{ip}", 60, 600)])
            if retry:
                return self.reply_rate_limited(retry)
            if path == "/api/support/replies":
                return self.handle_support_replies(data)
            return self.handle_support_followup(data)
        if path == "/api/support":
            raw_id = data.get("installId") or data.get("threadId")
            id_key = hashlib.sha256(
                (raw_id if isinstance(raw_id, str) else "").encode()
            ).hexdigest()[:32]
            retry = rate_hit([(f"support:{ip}", 10, 600),
                              (f"support-id:{id_key}", 3, 600)])
            if retry:
                return self.reply_rate_limited(retry)
            return self.handle_support(data)
        if path == "/api/admin/identity/check":
            retry = rate_hit([(f"identity:{ip}", 60, 3600)])
            if retry:
                return self.reply_rate_limited(retry)
            return self.handle_identity_check(data)
        if path == "/api/gs/sign":
            retry = rate_hit([(f"gs:{ip}", 60, 60)])
            if retry:
                return self.reply_rate_limited(retry)
            return self.handle_gs_sign(data)
        conn = db()
        try:
            if path == "/api/admin/claim":
                return self.handle_claim(conn, data, ip)
            if path == "/api/admin/identity":
                if not self.admin_gate(conn, ip):
                    return
                return self.handle_identity_register(conn, data)
            if not self.admin_gate(conn, ip):
                return
            if path == "/api/admin/password":
                return self.handle_password(conn, data)
            if path in ("/api/admin/announcements",
                        "/api/admin/notifications"):
                return self.handle_publish(conn, path, data)
            if path == "/api/admin/support/reply":
                return self.handle_admin_support_reply(conn, data)
            if path == "/api/admin/support/read":
                return self.handle_admin_support_read(conn, data)
            if path == "/api/admin/support/delete":
                return self.handle_admin_support_delete(conn, data)
            if path == "/api/admin/support/bulk":
                return self.handle_admin_support_bulk(conn, data)
            if path == "/api/admin/support/block":
                return self.handle_admin_support_block(conn, data)
            if path == "/api/admin/support/reveal":
                return self.handle_admin_support_reveal(conn, data, ip)
            if path == "/api/admin/history/delete":
                return self.handle_admin_history_delete(conn, data)
            return self.reply(404, {"ok": False, "error": "not_found"})
        finally:
            conn.close()

    # ------------------------------------------------------------ معالجات عامة
    def handle_events(self, data):
        install_id = data.get("installId")
        event = data.get("event")
        if not isinstance(install_id, str) or not INSTALL_ID_RE.fullmatch(
                install_id):
            return self.reply(400, {"ok": False, "error": "bad_install_id"})
        if event not in ("install", "login"):
            return self.reply(400, {"ok": False, "error": "bad_event"})
        version = data.get("version", "")
        if version is None:
            version = ""
        if not isinstance(version, str) or (
                version and not VERSION_RE.fullmatch(version)):
            return self.reply(400, {"ok": False, "error": "bad_version"})
        version_code = data.get("versionCode", 0)
        if isinstance(version_code, bool) or not isinstance(
                version_code, int) or not 0 <= version_code <= 1000000:
            return self.reply(400, {"ok": False, "error": "bad_version_code"})
        # الولاية إجبارية: حدث بلا ولاية (سبلاش قبل الدخول من نسخة
        # قديمة) يرفض ولا يخزن، فلا يولد تثبيتا مجهول الولاية.
        # العميل لا يعلم «أرسل» عند الرفض، فيعيد بعد الدخول بولايته.
        wilaya = data.get("wilaya", "")
        if isinstance(wilaya, int) and not isinstance(wilaya, bool) \
                and 1 <= wilaya <= 99:
            wilaya = str(wilaya)
        elif isinstance(wilaya, str) and WILAYA_RE.fullmatch(wilaya.strip()) \
                and 1 <= int(wilaya.strip()) <= 99:
            wilaya = str(int(wilaya.strip()))
        else:
            wilaya = ""
        if not wilaya:
            return self.reply(400, {"ok": False,
                                    "error": "wilaya_required"})
        conn = db()
        try:
            conn.execute(
                "INSERT INTO events VALUES(?,?,?,?,?,?,?)",
                (install_id, event, version, version_code, wilaya,
                 date.today().isoformat(), int(time.time())))
            conn.commit()
        finally:
            conn.close()
        return self.reply(200, {"ok": True})

    @staticmethod
    def _support_text(data):
        text = data.get("text")
        if not isinstance(text, str):
            return None
        text = text.strip()
        if not text or len(text) > 2000 or CONTROL_RE.search(text):
            return None
        return text

    @staticmethod
    def _uuid_or_none(value):
        if value is None:
            return None
        if isinstance(value, str) and INSTALL_ID_RE.fullmatch(value):
            return value
        return False

    @staticmethod
    def _sender_identity(data, install_id):
        """هوية مرسل الدعم المرفقة دائما، منظفة ومحدودة ومحجوبة.

        قيمة فاسدة تسقط وحدها ولا تسقط الرسالة. معرف التثبيت يخزن
        بهاشه فقط لحظر المسيء، لا خاما. الهوية لا تخرج إلا بكشف
        مقفل بكلمة مرور المسؤول (handle_admin_support_reveal).
        """
        name = data.get("senderName")
        if not isinstance(name, str) or CONTROL_RE.search(name):
            name = ""
        name = " ".join(name.split())[:80]
        reg = data.get("senderReg")
        reg = reg.strip() if isinstance(reg, str) else ""
        if not re.fullmatch(r"[0-9]{4,20}", reg):
            reg = ""
        wilaya = data.get("senderWilaya")
        if isinstance(wilaya, int) and not isinstance(wilaya, bool) \
                and 1 <= wilaya <= 99:
            wilaya = str(wilaya)
        elif isinstance(wilaya, str) \
                and WILAYA_RE.fullmatch(wilaya.strip()) \
                and 1 <= int(wilaya.strip()) <= 99:
            wilaya = str(int(wilaya.strip()))
        else:
            wilaya = ""
        # الهوية ترفق دائما (بتنبيه واضح للمرسل) لكنها محجوبة عن
        # القائمة. هاش معرف التثبيت يخزن متى وصل حتى يقدر المسؤول
        # حظر المسيء بجهازه ولو غابت حقول الاسم/الرقم/الولاية.
        residence = data.get("senderResidence")
        if not isinstance(residence, str) \
                or CONTROL_RE.search(residence):
            residence = ""
        residence = " ".join(residence.split())[:80]
        install_hash = (hashlib.sha256(install_id.encode()).hexdigest()
                        if install_id else "")
        return name, reg, wilaya, install_hash, residence

    @staticmethod
    def _block_keys(reg, install_hash):
        keys = []
        if reg:
            keys.append("reg:" + hashlib.sha256(
                reg.encode()).hexdigest())
        if install_hash:
            keys.append("install:" + install_hash)
        return keys

    def _sender_blocked(self, conn, reg, install_hash):
        keys = self._block_keys(reg, install_hash)
        if not keys:
            return False
        marks = ",".join("?" for _ in keys)
        row = conn.execute(
            f"SELECT block_key FROM support_blocks "
            f"WHERE block_key IN ({marks})", tuple(keys)).fetchone()
        return row is not None

    def handle_support(self, data):
        # على نمط وجبات الجامعة: سر محادثة عشوائي من هاتف الطالب
        # يخزن بهاشه فقط، وبه وحده يقرأ الرد. الهوية ترفق فقط إن
        # أرسلها التطبيق بموافقة الطالب الظاهرة، وتظهر للمسؤول
        # وحده. installId الخام لا يخزن، هاشه فقط عند الإرفاق.
        install_id = self._uuid_or_none(data.get("installId"))
        thread_id = self._uuid_or_none(data.get("threadId"))
        client_id = self._uuid_or_none(data.get("clientId"))
        if install_id is False or thread_id is False or client_id is False:
            return self.reply(400, {"ok": False, "error": "bad_id"})
        if not install_id and not thread_id:
            return self.reply(400, {"ok": False, "error": "bad_install_id"})
        text = self._support_text(data)
        if text is None:
            return self.reply(400, {"ok": False, "error": "bad_text"})
        version = data.get("version", "")
        if not isinstance(version, str) or (
                version and not VERSION_RE.fullmatch(version)):
            version = ""
        thread_hash = (hashlib.sha256(thread_id.encode()).hexdigest()
                       if thread_id else None)
        sender = self._sender_identity(data, install_id)
        conn = db()
        try:
            if self._sender_blocked(conn, sender[1], sender[3]):
                return self.reply(403, {"ok": False, "error": "blocked"})
            if client_id:
                row = conn.execute(
                    "SELECT id FROM support WHERE client_id=?",
                    (client_id,)).fetchone()
                if row:
                    return self.reply(200, {"ok": True, "id": row["id"],
                                            "duplicate": True})
            returning = " RETURNING id" if conn.pg else ""
            try:
                cur = conn.execute(
                    "INSERT INTO support(install_id,text,ts,is_read,"
                    "thread_hash,client_id,version,sender_name,"
                    "sender_reg,sender_wilaya,sender_install_hash,"
                    "sender_residence) "
                    "VALUES(?,?,?,0,?,?,?,?,?,?,?,?)"
                    + returning,
                    ("", text, int(time.time()), thread_hash, client_id,
                     version, sender[0], sender[1], sender[2], sender[3],
                     sender[4]))
                row_id = cur.fetchone()["id"] if conn.pg else cur.lastrowid
                conn.commit()
            except Exception:
                conn.rollback()
                if client_id:
                    row = conn.execute(
                        "SELECT id FROM support WHERE client_id=?",
                        (client_id,)).fetchone()
                    if row:
                        return self.reply(200, {"ok": True, "id": row["id"],
                                                "duplicate": True})
                raise
            return self.reply(200, {"ok": True, "id": row_id})
        finally:
            conn.close()

    def _support_row_for_secret(self, conn, support_id, thread_id):
        if isinstance(support_id, bool) or not isinstance(support_id, int):
            return None
        if not isinstance(thread_id, str) or not INSTALL_ID_RE.fullmatch(
                thread_id):
            return None
        row = conn.execute(
            "SELECT id,text,ts,thread_hash,sender_name,sender_reg,"
            "sender_wilaya,sender_residence,sender_install_hash "
            "FROM support WHERE id=?",
            (support_id,)).fetchone()
        if not row or not row["thread_hash"]:
            return None
        want = hashlib.sha256(thread_id.encode()).hexdigest()
        if not hmac.compare_digest(want, row["thread_hash"]):
            return None
        return row

    def _replies_for(self, conn, support_ids):
        out = {}
        if not support_ids:
            return out
        marks = ",".join("?" for _ in support_ids)
        for r in conn.execute(
                "SELECT id,support_id,sender,text,ts FROM support_replies "
                f"WHERE support_id IN ({marks}) ORDER BY id ASC",
                tuple(support_ids)):
            out.setdefault(r["support_id"], []).append({
                "id": r["id"], "from": r["sender"], "text": r["text"],
                "ts": r["ts"]})
        return out

    def handle_support_replies(self, data):
        threads = data.get("threads")
        if not isinstance(threads, list) or len(threads) > 20:
            return self.reply(400, {"ok": False, "error": "bad_threads"})
        conn = db()
        try:
            convs = []
            for t in threads:
                if not isinstance(t, dict):
                    continue
                row = self._support_row_for_secret(
                    conn, t.get("id"), t.get("threadId"))
                if row is None:
                    continue
                convs.append({"id": row["id"], "text": row["text"],
                              "ts": row["ts"]})
            replies = self._replies_for(conn, [c["id"] for c in convs])
            for c in convs:
                c["replies"] = replies.get(c["id"], [])
            return self.reply(200, {"ok": True, "conversations": convs})
        finally:
            conn.close()

    def handle_support_followup(self, data):
        text = self._support_text(data)
        if text is None:
            return self.reply(400, {"ok": False, "error": "bad_text"})
        client_id = self._uuid_or_none(data.get("clientId"))
        if client_id is False:
            return self.reply(400, {"ok": False, "error": "bad_id"})
        conn = db()
        try:
            row = self._support_row_for_secret(
                conn, data.get("id"), data.get("threadId"))
            if row is None:
                return self.reply(404, {"ok": False, "error": "not_found"})
            install_id = self._uuid_or_none(data.get("installId"))
            sender = self._sender_identity(
                data, install_id if install_id else None)
            # الحظر يفحص بهوية المحادثة الأصلية وبالمرفقة معا
            if self._sender_blocked(conn, row["sender_reg"] or "",
                                    row["sender_install_hash"] or "") \
                    or self._sender_blocked(conn, sender[1], sender[3]):
                return self.reply(403, {"ok": False, "error": "blocked"})
            if client_id:
                dup = conn.execute(
                    "SELECT id FROM support_replies WHERE client_id=?",
                    (client_id,)).fetchone()
                if dup:
                    return self.reply(200, {"ok": True, "duplicate": True})
            try:
                conn.execute(
                    "INSERT INTO support_replies(support_id,sender,text,ts,"
                    "client_id) VALUES(?,'student',?,?,?)",
                    (row["id"], text, int(time.time()), client_id))
                if sender[0] or sender[1] or sender[2] or sender[3] \
                        or sender[4]:
                    # دمج لا مسح: حقل فارغ في المتابعة لا يمحو هوية
                    # معروفة، ومحادثة قديمة مجهولة تكتسب هويتها هنا.
                    conn.execute(
                        "UPDATE support SET is_read=0,sender_name=?,"
                        "sender_reg=?,sender_wilaya=?,"
                        "sender_install_hash=?,sender_residence=? "
                        "WHERE id=?",
                        (sender[0] or row["sender_name"] or "",
                         sender[1] or row["sender_reg"] or "",
                         sender[2] or row["sender_wilaya"] or "",
                         sender[3] or row["sender_install_hash"] or "",
                         sender[4] or row["sender_residence"] or "",
                         row["id"]))
                else:
                    conn.execute(
                        "UPDATE support SET is_read=0 WHERE id=?",
                        (row["id"],))
                conn.commit()
            except Exception:
                conn.rollback()
                if client_id and conn.execute(
                        "SELECT id FROM support_replies WHERE client_id=?",
                        (client_id,)).fetchone():
                    return self.reply(200, {"ok": True, "duplicate": True})
                raise
            return self.reply(200, {"ok": True})
        finally:
            conn.close()

    # ------------------------------------------------ دعم المسؤول
    def admin_support_list(self, conn):
        try:
            query = parse_qs(urlsplit(self.path).query)
            limit = min(50, max(1, int(query.get("limit", ["50"])[0])))
            offset = max(0, int(query.get("offset", ["0"])[0]))
        except Exception:
            limit, offset = 50, 0
        total = conn.execute(
            "SELECT COUNT(*) n FROM support").fetchone()["n"]
        unread = conn.execute(
            "SELECT COUNT(*) n FROM support WHERE COALESCE(is_read,0)=0"
        ).fetchone()["n"]
        rows = conn.execute(
            "SELECT id,text,ts,is_read,thread_hash,version,sender_name,"
            "sender_reg,sender_wilaya,sender_residence,"
            "sender_install_hash FROM support "
            "ORDER BY id DESC LIMIT ? OFFSET ?",
            (limit, offset)).fetchall()
        replies = self._replies_for(conn, [r["id"] for r in rows])
        blocked_keys = {r["block_key"] for r in conn.execute(
            "SELECT block_key FROM support_blocks").fetchall()}
        reveals = {}
        for r in conn.execute(
                "SELECT support_id, COUNT(*) n, MAX(ts) last_ts "
                "FROM support_reveals GROUP BY support_id").fetchall():
            reveals[r["support_id"]] = (r["n"], r["last_ts"])
        messages = [{
            "id": r["id"], "text": r["text"], "ts": r["ts"],
            "read": bool(r["is_read"]), "canReply": bool(r["thread_hash"]),
            "version": r["version"] or "",
            # الهوية محجوبة خادميا: القائمة لا تحملها أصلا، فقط
            # وجودها وعدد مرات كشفها. الكشف بنقطة مقفلة ومسجل.
            "senderName": "", "senderReg": "", "senderWilaya": "",
            "senderResidence": "",
            "hasIdentity": bool(r["sender_name"] or r["sender_reg"]
                                or r["sender_wilaya"]
                                or r["sender_residence"]),
            "canBlock": bool(r["sender_reg"]
                             or r["sender_install_hash"]),
            "revealCount": reveals.get(r["id"], (0, 0))[0],
            "lastRevealTs": reveals.get(r["id"], (0, 0))[1] or 0,
            "senderBlocked": any(
                k in blocked_keys for k in self._block_keys(
                    r["sender_reg"] or "",
                    r["sender_install_hash"] or "")),
            "replies": replies.get(r["id"], []),
        } for r in rows]
        has_more = offset + len(messages) < total
        return self.reply(200, {
            "ok": True, "support": messages, "messages": messages,
            "unread": unread, "total": total, "hasMore": has_more,
            "nextOffset": offset + len(messages) if has_more else -1})

    def handle_admin_support_reply(self, conn, data):
        text = self._support_text(data)
        if text is None:
            return self.reply(400, {"ok": False, "error": "bad_text"})
        support_id = data.get("id")
        if isinstance(support_id, bool) or not isinstance(support_id, int):
            return self.reply(400, {"ok": False, "error": "bad_id"})
        reply_id = self._uuid_or_none(data.get("replyId"))
        if reply_id is False:
            return self.reply(400, {"ok": False, "error": "bad_id"})
        if reply_id:
            dup = conn.execute(
                "SELECT id FROM support_replies WHERE client_id=?",
                (reply_id,)).fetchone()
            if dup:
                return self.reply(200, {"ok": True, "duplicate": True,
                                        "pushed": False})
        row = conn.execute(
            "SELECT id,thread_hash FROM support WHERE id=?",
            (support_id,)).fetchone()
        if not row:
            return self.reply(404, {"ok": False, "error": "not_found"})
        if not row["thread_hash"]:
            return self.reply(409, {"ok": False, "error": "no_channel"})
        returning = " RETURNING id" if conn.pg else ""
        try:
            cur = conn.execute(
                "INSERT INTO support_replies(support_id,sender,text,ts,"
                "client_id) VALUES(?,'admin',?,?,?)" + returning,
                (support_id, text, int(time.time()), reply_id))
            new_id = cur.fetchone()["id"] if conn.pg else cur.lastrowid
            conn.execute(
                "UPDATE support SET is_read=1 WHERE id=?", (support_id,))
            conn.commit()
        except Exception:
            conn.rollback()
            if reply_id and conn.execute(
                    "SELECT id FROM support_replies WHERE client_id=?",
                    (reply_id,)).fetchone():
                return self.reply(200, {"ok": True, "duplicate": True,
                                        "pushed": False})
            raise
        # تنبيه عام بلا نص الرد، لموضوع محادثة الطالب وحده.
        topic = "upp-support-" + row["thread_hash"][:32]
        pushed = fcm_send("رد على رسالة الدعم",
                          "وصلك رد من المسؤول، افتح قسم الدعم",
                          "sup-" + str(new_id), topic=topic, kind="support")
        return self.reply(200, {"ok": True, "id": new_id, "pushed": pushed})

    def handle_admin_support_reveal(self, conn, data, ip):
        """كشف هوية مرسل: إعادة إدخال كلمة مرور المسؤول إجبارية
        فوق ترويسة الجلسة، وكل كشف ناجح يسجل قبل إرجاع الهوية."""
        support_id = data.get("id")
        if isinstance(support_id, bool) or not isinstance(support_id, int):
            return self.reply(400, {"ok": False, "error": "bad_id"})
        password = data.get("password")
        given = password.encode("utf-8") if isinstance(password, str) else b""
        if not self.password_ok(conn, given):
            lock = auth_fail(ip)
            if lock:
                return self.reply_rate_limited(lock)
            return self.reply(401, {"ok": False, "error": "reveal_auth"})
        auth_success(ip)
        row = conn.execute(
            "SELECT sender_name,sender_reg,sender_wilaya,"
            "sender_residence FROM support "
            "WHERE id=?", (support_id,)).fetchone()
        if row is None:
            return self.reply(404, {"ok": False, "error": "not_found"})
        conn.execute(
            "INSERT INTO support_reveals(support_id,ts) VALUES(?,?)",
            (support_id, int(time.time())))
        count = conn.execute(
            "SELECT COUNT(*) n FROM support_reveals WHERE support_id=?",
            (support_id,)).fetchone()["n"]
        conn.commit()
        return self.reply(200, {
            "ok": True,
            "hasIdentity": bool(row["sender_name"] or row["sender_reg"]
                                or row["sender_wilaya"]
                                or row["sender_residence"]),
            "senderName": row["sender_name"] or "",
            "senderReg": row["sender_reg"] or "",
            "senderWilaya": row["sender_wilaya"] or "",
            "senderResidence": row["sender_residence"] or "",
            "revealCount": count})

    def handle_admin_support_block(self, conn, data):
        """حظر مرسل رسالة مسيئة برقم تسجيله/جهازه، أو رفع الحظر."""
        support_id = data.get("id")
        if isinstance(support_id, bool) or not isinstance(support_id, int):
            return self.reply(400, {"ok": False, "error": "bad_id"})
        row = conn.execute(
            "SELECT sender_reg,sender_install_hash FROM support "
            "WHERE id=?", (support_id,)).fetchone()
        if row is None:
            return self.reply(404, {"ok": False, "error": "not_found"})
        keys = self._block_keys(row["sender_reg"] or "",
                                row["sender_install_hash"] or "")
        if not keys:
            return self.reply(400, {"ok": False, "error": "no_sender"})
        if data.get("blocked"):
            for key in keys:
                if conn.pg:
                    conn.execute(
                        "INSERT INTO support_blocks(block_key,ts) "
                        "VALUES(?,?) ON CONFLICT(block_key) DO NOTHING",
                        (key, int(time.time())))
                else:
                    conn.execute(
                        "INSERT OR IGNORE INTO support_blocks"
                        "(block_key,ts) VALUES(?,?)",
                        (key, int(time.time())))
        else:
            marks = ",".join("?" for _ in keys)
            conn.execute(
                f"DELETE FROM support_blocks WHERE block_key IN ({marks})",
                tuple(keys))
        conn.commit()
        return self.reply(200, {"ok": True,
                                "blocked": bool(data.get("blocked"))})

    def handle_admin_support_read(self, conn, data):
        support_id = data.get("id")
        if isinstance(support_id, bool) or not isinstance(support_id, int):
            return self.reply(400, {"ok": False, "error": "bad_id"})
        conn.execute("UPDATE support SET is_read=? WHERE id=?",
                     (1 if data.get("read") else 0, support_id))
        conn.commit()
        return self.reply(200, {"ok": True})

    def _delete_support(self, conn, where, params):
        ids = [r["id"] for r in conn.execute(
            f"SELECT id FROM support WHERE {where}", params)]
        if ids:
            marks = ",".join("?" for _ in ids)
            conn.execute(
                f"DELETE FROM support_replies WHERE support_id IN ({marks})",
                tuple(ids))
            conn.execute(
                f"DELETE FROM support WHERE id IN ({marks})", tuple(ids))
        conn.commit()
        return len(ids)

    def handle_admin_support_delete(self, conn, data):
        support_id = data.get("id")
        if isinstance(support_id, bool) or not isinstance(support_id, int):
            return self.reply(400, {"ok": False, "error": "bad_id"})
        self._delete_support(conn, "id=?", (support_id,))
        return self.reply(200, {"ok": True})

    def handle_admin_support_bulk(self, conn, data):
        action = data.get("action")
        scope = data.get("scope")
        if action == "read" and scope == "unread":
            conn.execute(
                "UPDATE support SET is_read=1 WHERE COALESCE(is_read,0)=0")
            conn.commit()
            return self.reply(200, {"ok": True})
        if action == "delete" and scope == "read":
            self._delete_support(conn, "COALESCE(is_read,0)=1", ())
            return self.reply(200, {"ok": True})
        if action == "delete" and scope == "all":
            self._delete_support(conn, "1=1", ())
            return self.reply(200, {"ok": True})
        return self.reply(400, {"ok": False, "error": "bad_action"})

    def handle_admin_history_delete(self, conn, data):
        kind = data.get("kind")
        row_id = data.get("id")
        if kind not in ("notifications", "announcements") or isinstance(
                row_id, bool) or not isinstance(row_id, int):
            return self.reply(400, {"ok": False, "error": "bad_id"})
        conn.execute(f"DELETE FROM {kind} WHERE id=?", (row_id,))
        conn.commit()
        return self.reply(200, {"ok": True})

    _GS_NONCES = {}

    @staticmethod
    def _gs_body_ok(body):
        """قائمة سماح صارمة لأشكال جسم GS الحقيقية في التطبيق فقط.

        فارغ = GET (مطاعم/حجوزاتي) ويحتاج توكن GS في الاستعلام أصلا.
        غير الفارغ JSON بمفاتيح {uuid,wilaya,residence,token} فقط
        (دخول GS وحجز وإلغاء)، أو زائد details للحجز: مصفوفة نصوص
        JSON كل منها {date_reserve,menu_type,idDepot} بتاريخ قادم
        ونوع وجبة 1-3 ومطعم رقمي. أي شكل آخر يرفض، فالنقطة لم تعد
        أوراكل توقيع عاما لأي جسم يحمل كلمة token.
        """
        if body == "":
            return True
        try:
            obj = json.loads(body)
        except Exception:
            return False
        if not isinstance(obj, dict):
            return False
        keys = set(obj)
        if keys not in ({"uuid", "wilaya", "residence", "token"},
                        {"uuid", "wilaya", "residence", "token",
                         "details"}):
            return False
        if not isinstance(obj["uuid"], str) or not INSTALL_ID_RE.fullmatch(
                obj["uuid"]):
            return False
        for k in ("wilaya", "residence"):
            v = obj[k]
            if isinstance(v, bool) or not (
                    (isinstance(v, int) and 0 < v < 10000000)
                    or (isinstance(v, str) and v.isdigit()
                        and len(v) <= 7)):
                return False
        token = obj["token"]
        if not isinstance(token, str) or not 20 <= len(token) <= 4096 \
                or any(ch.isspace() for ch in token):
            return False
        if "details" in obj:
            details = obj["details"]
            if not isinstance(details, list) or not 1 <= len(details) <= 31:
                return False
            tomorrow = (date.today() + timedelta(days=1)).isoformat()
            for item in details:
                if not isinstance(item, str) or len(item) > 512:
                    return False
                try:
                    one = json.loads(item)
                except Exception:
                    return False
                if not isinstance(one, dict) or set(one) != {
                        "date_reserve", "menu_type", "idDepot"}:
                    return False
                d = one["date_reserve"]
                if not isinstance(d, str) or not re.fullmatch(
                        r"\d{4}-\d{2}-\d{2}", d) or d < tomorrow:
                    return False
                if one["menu_type"] not in (1, 2, 3):
                    return False
                depot = one["idDepot"]
                if isinstance(depot, bool) or not (
                        (isinstance(depot, int) and depot > 0)
                        or (isinstance(depot, str) and depot.isdigit())):
                    return False
        return True

    def handle_gs_sign(self, data):
        secret = _env("GS_SECRET", GS_SECRET)
        if not secret:
            return self.reply(503, {"ok": False, "error": "gs_disabled"})
        ts = data.get("ts")
        if isinstance(ts, bool):
            return self.reply(400, {"ok": False, "error": "bad_ts"})
        if isinstance(ts, int):
            ts_text = str(ts)
        elif isinstance(ts, str) and ts.isdigit() and len(ts) <= 12:
            ts_text = ts
            ts = int(ts)
        else:
            return self.reply(400, {"ok": False, "error": "bad_ts"})
        if abs(int(time.time()) - ts) > GS_TS_SKEW:
            return self.reply(400, {"ok": False, "error": "bad_ts"})
        nonce = data.get("nonce")
        if not isinstance(nonce, str) or not NONCE_RE.fullmatch(nonce):
            return self.reply(400, {"ok": False, "error": "bad_nonce"})
        body = data.get("body")
        if not isinstance(body, str) or len(body) > GS_BODY_MAX \
                or not self._gs_body_ok(body):
            return self.reply(400, {"ok": False, "error": "bad_body"})
        # منع إعادة استعمال nonce داخل نافذة القبول
        now = time.time()
        with _STATE_LOCK:
            seen = self._GS_NONCES
            for k in [k for k, t in seen.items()
                      if now - t > GS_TS_SKEW * 2]:
                del seen[k]
            if nonce in seen:
                return self.reply(400, {"ok": False,
                                        "error": "nonce_reused"})
            seen[nonce] = now
        signature = hmac.new(
            secret.encode("utf-8"),
            f"{ts_text}|{nonce}|{body}".encode("utf-8"),
            hashlib.sha256).hexdigest()
        return self.reply(200, {"ok": True, "signature": signature,
                                "sig": signature})

    # ------------------------------------------------ هوية المسؤول
    # هاش رقم تسجيل المسؤول خرج من APK نهائيا (كان قابلا للعكس
    # بالتعداد من فضاء صغير). الهوية تسجل هنا بهاش مملح PBKDF2
    # بعد إثبات كلمة مرور المسؤول، والفحص عبر الخادم محدود المعدل
    # فالتعداد صار عبر الشبكة وبطيئا، لا من ملف التطبيق.

    @staticmethod
    def _identity_hash(data):
        h = data.get("identityHash")
        if isinstance(h, str) and re.fullmatch(r"[0-9a-f]{64}", h):
            return h
        return None

    def handle_identity_check(self, data):
        h = self._identity_hash(data)
        if h is None:
            return self.reply(400, {"ok": False, "error": "bad_hash"})
        conn = db()
        try:
            row = conn.execute(
                "SELECT salt,hash FROM admin_identity WHERE id=1"
            ).fetchone()
        finally:
            conn.close()
        if not row:
            return self.reply(200, {"ok": True, "admin": False,
                                    "registered": False})
        digest = hashlib.pbkdf2_hmac(
            "sha256", h.encode(), bytes.fromhex(row["salt"]),
            50000).hex()
        return self.reply(200, {
            "ok": True, "registered": True,
            "admin": hmac.compare_digest(digest, row["hash"])})

    def handle_identity_register(self, conn, data):
        h = self._identity_hash(data)
        if h is None:
            return self.reply(400, {"ok": False, "error": "bad_hash"})
        salt = secrets.token_hex(16)
        digest = hashlib.pbkdf2_hmac(
            "sha256", h.encode(), bytes.fromhex(salt), 50000).hex()
        conn.execute("DELETE FROM admin_identity WHERE id=1")
        conn.execute(
            "INSERT INTO admin_identity(id,salt,hash,ts) "
            "VALUES(1,?,?,?)", (salt, digest, int(time.time())))
        conn.commit()
        return self.reply(200, {"ok": True, "registered": True})

    # ------------------------------------------------------------ معالجات المسؤول
    def handle_claim(self, conn, data, ip):
        # مطالبة مرة واحدة من تطبيق المسؤول: رمز المطالبة يثبت أن
        # الطلب من نسخته، وكلمته تخزن بهاش مملح في Neon.
        password = data.get("password")
        row = self.claimed(conn)
        if row:
            # منجزة: كلمة المرور فقط، ورمز المطالبة يتجاهل تماما.
            if isinstance(password, str) and 6 <= len(password) <= 128 \
                    and self.password_matches(row, password.encode("utf-8")):
                auth_success(ip)
                return self.reply(200, {"ok": True, "claimed": True})
            lock = auth_fail(ip)
            if lock:
                return self.reply_rate_limited(lock)
            return self.reply(401, {"ok": False, "error": "auth",
                                    "claimed": True})
        claim_code = _env("ADMIN_CLAIM_CODE", ADMIN_CLAIM_CODE)
        if not claim_code:
            return self.reply(403, {"ok": False, "error": "claim_disabled"})
        code = data.get("claimCode")
        if not isinstance(code, str) or len(code) > 256 \
                or not hmac.compare_digest(code.encode("utf-8"),
                                           claim_code.encode("utf-8")):
            lock = auth_fail(ip)
            if lock:
                return self.reply_rate_limited(lock)
            return self.reply(401, {"ok": False, "error": "claim"})
        if not isinstance(password, str) or len(password) > 128:
            return self.reply(400, {"ok": False, "error": "bad_password"})
        if len(password) < 6:
            return self.reply(400, {"ok": False, "error": "short"})
        salt = secrets.token_hex(16)
        digest = hashlib.pbkdf2_hmac(
            "sha256", password.encode("utf-8"), bytes.fromhex(salt),
            120000).hex()
        try:
            conn.execute(
                "INSERT INTO admin_auth(id,salt,hash,ts) VALUES(1,?,?,?)",
                (salt, digest, int(time.time())))
            conn.commit()
        except Exception:
            # سباق مطالبتين متزامنتين: الفائز ثبت، تحقق من كلمته.
            conn.rollback()
            row = self.claimed(conn)
            if row and self.password_matches(row, password.encode("utf-8")):
                auth_success(ip)
                return self.reply(200, {"ok": True, "claimed": True})
            if row:
                lock = auth_fail(ip)
                if lock:
                    return self.reply_rate_limited(lock)
                return self.reply(401, {"ok": False, "error": "auth",
                                        "claimed": True})
            raise
        auth_success(ip)
        return self.reply(200, {"ok": True, "claimed": True})

    def handle_password(self, conn, data):
        password = data.get("password")
        if not isinstance(password, str) or len(password) > 128:
            return self.reply(400, {"ok": False, "error": "bad_password"})
        if len(password) < 6:
            return self.reply(400, {"ok": False, "error": "short"})
        salt = secrets.token_hex(16)
        digest = hashlib.pbkdf2_hmac(
            "sha256", password.encode("utf-8"), bytes.fromhex(salt),
            120000).hex()
        if self.claimed(conn):
            conn.execute(
                "UPDATE admin_auth SET salt=?,hash=?,ts=? WHERE id=1",
                (salt, digest, int(time.time())))
        else:
            conn.execute(
                "INSERT INTO admin_auth(id,salt,hash,ts) VALUES(1,?,?,?)",
                (salt, digest, int(time.time())))
        conn.commit()
        return self.reply(200, {"ok": True})

    def handle_publish(self, conn, path, data):
        title = data.get("title", "")
        body = data.get("body", "")
        if not isinstance(title, str) or not isinstance(body, str):
            return self.reply(400, {"ok": False, "error": "bad_text"})
        title = title.strip()[:120]
        body = body.strip()[:500]
        if not title and not body:
            return self.reply(400, {"ok": False, "error": "empty"})
        client_id = data.get("clientId")
        if client_id is not None and not (
                isinstance(client_id, str)
                and INSTALL_ID_RE.fullmatch(client_id)):
            return self.reply(400, {"ok": False, "error": "bad_client_id"})
        wilaya = data.get("wilaya", "")
        if wilaya is None:
            wilaya = ""
        if not isinstance(wilaya, str) or (
                wilaya and not WILAYA_RE.fullmatch(wilaya.strip())):
            return self.reply(400, {"ok": False, "error": "bad_wilaya"})
        wilaya = wilaya.strip()
        enabled = 0 if data.get("enabled") is False else 1
        schedule_at = data.get("scheduleAt")
        if schedule_at is not None:
            if isinstance(schedule_at, bool) or not isinstance(
                    schedule_at, int) or schedule_at < 0 or \
                    schedule_at > int(time.time()) + 366 * 86400:
                return self.reply(400, {"ok": False, "error": "bad_schedule"})
            if schedule_at <= int(time.time()):
                schedule_at = None
        table = ("announcements" if path.endswith("announcements")
                 else "notifications")
        prefix = "ann-" if table == "announcements" else "srv-"
        if client_id:
            row = conn.execute(
                f"SELECT id FROM {table} WHERE client_id=?",
                (client_id,)).fetchone()
            if row:
                # إعادة نفس الطلب: لا صف جديد ولا دفع FCM ثان.
                return self.reply(200, {"ok": True, "pushed": False,
                                        "duplicate": True,
                                        "id": prefix + str(row["id"]),
                                        "fcm": bool(FCM_PROJECT_ID)})
        # الصف أولا حتى يحمل دفع FCM معرفه الثابت نفسه الذي يراه
        # التطبيق عند جلب /api/notifications، فيعرض مرة واحدة فقط.
        returning = " RETURNING id" if conn.pg else ""
        try:
            if table == "announcements":
                cur = conn.execute(
                    "INSERT INTO announcements(title,body,ts,client_id,"
                    "wilaya,enabled,scheduled_at) VALUES(?,?,?,?,?,?,?)"
                    + returning,
                    (title, body, int(time.time()), client_id, wilaya,
                     enabled, schedule_at))
            else:
                cur = conn.execute(
                    "INSERT INTO notifications(title,body,pushed,ts,"
                    "client_id,scheduled_at) VALUES(?,?,0,?,?,?)"
                    + returning,
                    (title, body, int(time.time()), client_id, schedule_at))
            row_id = cur.fetchone()["id"] if conn.pg else cur.lastrowid
            conn.commit()
        except Exception:
            conn.rollback()
            if client_id:
                row = conn.execute(
                    f"SELECT id FROM {table} WHERE client_id=?",
                    (client_id,)).fetchone()
                if row:
                    return self.reply(200, {"ok": True, "pushed": False,
                                            "duplicate": True,
                                            "id": prefix + str(row["id"]),
                                            "fcm": bool(FCM_PROJECT_ID)})
            raise
        notif_key = prefix + str(row_id)
        if table == "announcements" and (not enabled or wilaya):
            # معطل أو موجه لولاية: لا دفع عام لكل الطلبة،
            # يظهر داخل التطبيق للمعنيين فقط.
            return self.reply(200, {"ok": True, "pushed": False,
                                    "id": notif_key,
                                    "fcm": bool(FCM_PROJECT_ID)})
        if schedule_at:
            schedule_push(table, row_id, title, body, schedule_at)
            return self.reply(200, {"ok": True, "pushed": False,
                                    "scheduled": True, "id": notif_key,
                                    "fcm": bool(FCM_PROJECT_ID)})
        pushed = fcm_send(title, body, notif_key)
        if pushed and table == "notifications":
            conn.execute("UPDATE notifications SET pushed=1 WHERE id=?",
                         (row_id,))
            conn.commit()
        return self.reply(200, {"ok": True, "pushed": pushed,
                                "id": notif_key,
                                "fcm": bool(FCM_PROJECT_ID)})

    # ------------------------------------------------------------ طرق أخرى
    def _unsupported(self):
        return self.reply_method_not_allowed("GET, POST")

    do_PUT = _unsupported
    do_DELETE = _unsupported
    do_PATCH = _unsupported
    do_OPTIONS = _unsupported
    do_HEAD = _unsupported
    do_TRACE = _unsupported
    do_CONNECT = _unsupported


class Server(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True


if __name__ == "__main__":
    port = int(os.environ.get("PORT", "8080"))
    db().close()
    reschedule_pending()
    print(f"upp-admin server on :{port} (db "
          f"{'neon' if DATABASE_URL else 'sqlite-local'}, admin password "
          f"{'set' if ADMIN_PASSWORD else 'MISSING'}, claim "
          f"{'set' if ADMIN_CLAIM_CODE else 'disabled'}, gs sign "
          f"{'set' if GS_SECRET else 'disabled'}, fcm "
          f"{'configured' if FCM_PROJECT_ID else 'not configured'})")
    Server(("0.0.0.0", port), Handler).serve_forever()
