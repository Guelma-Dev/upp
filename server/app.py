#!/usr/bin/env python3
"""خادم مسؤول UPP: إحصائيات مجهولة، إعلانات، إشعارات، دعم، توقيع GS.

على نمط خادم وجبات الجامعة: التطبيق لا يعتمد عليه في الأساسيات،
ولا يصله اسم ولا رقم تسجيل أبدا — معرف تثبيت عشوائي ونسخة وولاية فقط.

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
from urllib.parse import urlsplit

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
             "/api/admin/stats", "/api/admin/support"}
POST_PATHS = {"/api/events", "/api/support", "/api/gs/sign",
              "/api/admin/claim", "/api/admin/password",
              "/api/admin/announcements", "/api/admin/notifications"}

SCHEMA = """
    CREATE TABLE IF NOT EXISTS events(
        install_id TEXT, event TEXT, version TEXT, version_code INTEGER,
        wilaya TEXT, day TEXT, ts BIGINT);
    CREATE TABLE IF NOT EXISTS announcements(
        id {serial}, title TEXT, body TEXT, ts BIGINT, client_id TEXT);
    CREATE TABLE IF NOT EXISTS notifications(
        id {serial}, title TEXT, body TEXT, pushed INTEGER, ts BIGINT,
        client_id TEXT);
    CREATE TABLE IF NOT EXISTS support(
        id {serial}, install_id TEXT, text TEXT, ts BIGINT);
    CREATE TABLE IF NOT EXISTS admin_auth(
        id INTEGER PRIMARY KEY, salt TEXT, hash TEXT, ts BIGINT);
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


def fcm_send(title, body, notif_key=""):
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
        payload = {"message": {"topic": FCM_TOPIC,
                               "android": {"priority": "high",
                                           "collapse_key": notif_key or "upp"},
                               "data": {"type": "announcement",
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
        # أول X-Forwarded-For بحذر: يقبل فقط إن كان IP صالحا شكلا،
        # وإلا يرجع لعنوان الاتصال الفعلي.
        forwarded = self.headers.get_all("X-Forwarded-For") or []
        if forwarded:
            first = ",".join(forwarded).split(",", 1)[0].strip()
            try:
                return str(ipaddress.ip_address(first))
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

    def admin_authorized(self, conn):
        headers = self.headers.get_all("X-Admin-Password") or []
        if len(headers) != 1:
            return False
        # الترويسات تقرأ latin-1؛ إعادة ترميزها تستعيد بايتات السلك
        # كما أرسلت (UTF-8) فتطابق هاش كلمة المرور من المطالبة.
        given = headers[0].encode("latin-1", "ignore")
        if not given or len(given) > 256:
            return False
        row = self.claimed(conn)
        if row:
            return self.password_matches(row, given)
        expected = _env("ADMIN_PASSWORD", ADMIN_PASSWORD)
        return bool(expected) and hmac.compare_digest(
            given, expected.encode("utf-8"))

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
            return self.reply(200, {"ok": True})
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
                    "ORDER BY id DESC LIMIT 20").fetchall()
                return self.reply(200, {"ok": True, "notifications": [
                    dict(r) for r in rows]})
            if path == "/api/announcements":
                rows = conn.execute(
                    "SELECT id,title,body FROM announcements "
                    "ORDER BY id DESC LIMIT 5").fetchall()
                return self.reply(200, {"ok": True, "announcements": [
                    {"id": "srv-" + str(r["id"]), "title": r["title"],
                     "body": r["body"]} for r in rows]})
            if self.is_admin_path(path):
                if not self.admin_gate(conn, ip):
                    return
                if path == "/api/admin/support":
                    rows = conn.execute(
                        "SELECT id,text,ts FROM support ORDER BY id DESC "
                        "LIMIT 100").fetchall()
                    return self.reply(200, {"ok": True, "support": [
                        dict(r) for r in rows]})
                if path == "/api/admin/stats":
                    return self.reply(200, {"ok": True,
                                            "stats": self.stats(conn)})
                return self.reply(404, {"ok": False, "error": "not_found"})
            return self.reply(404, {"ok": False, "error": "not_found"})
        finally:
            conn.close()

    def stats(self, conn):
        today = date.today().isoformat()
        week = (date.today() - timedelta(days=7)).isoformat()
        installs = conn.execute(
            "SELECT COUNT(DISTINCT install_id) n FROM events").fetchone()["n"]
        logins_today = conn.execute(
            "SELECT COUNT(DISTINCT install_id) n FROM events "
            "WHERE event='login' AND day=?", (today,)).fetchone()["n"]
        active_week = conn.execute(
            "SELECT COUNT(DISTINCT install_id) n FROM events WHERE day>=?",
            (week,)).fetchone()["n"]
        # أحدث نسخة لكل تثبيت وولايته الأخيرة
        versions, wilayas = {}, {}
        for r in conn.execute(
                "SELECT version, wilaya FROM ("
                "SELECT version, wilaya, ROW_NUMBER() OVER ("
                "PARTITION BY install_id ORDER BY ts DESC) rn FROM events"
                ") latest WHERE rn=1"):
            v = r["version"] or "غير معروفة"
            versions[v] = versions.get(v, 0) + 1
            w = (r["wilaya"] or "").strip() or "غير معروفة"
            wilayas[w] = wilayas.get(w, 0) + 1
        return {"installs": installs, "loginsToday": logins_today,
                "activeWeek": active_week, "versions": versions,
                "wilayas": wilayas}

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
        if path == "/api/support":
            raw_id = data.get("installId")
            id_key = hashlib.sha256(
                (raw_id if isinstance(raw_id, str) else "").encode()
            ).hexdigest()[:32]
            retry = rate_hit([(f"support:{ip}", 10, 600),
                              (f"support-id:{id_key}", 3, 600)])
            if retry:
                return self.reply_rate_limited(retry)
            return self.handle_support(data)
        if path == "/api/gs/sign":
            retry = rate_hit([(f"gs:{ip}", 60, 60)])
            if retry:
                return self.reply_rate_limited(retry)
            return self.handle_gs_sign(data)
        conn = db()
        try:
            if path == "/api/admin/claim":
                return self.handle_claim(conn, data, ip)
            if not self.admin_gate(conn, ip):
                return
            if path == "/api/admin/password":
                return self.handle_password(conn, data)
            if path in ("/api/admin/announcements",
                        "/api/admin/notifications"):
                return self.handle_publish(conn, path, data)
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
        wilaya = data.get("wilaya", "")
        if wilaya is None or wilaya == "":
            wilaya = ""
        elif isinstance(wilaya, int) and not isinstance(wilaya, bool):
            if not 1 <= wilaya <= 99:
                return self.reply(400, {"ok": False, "error": "bad_wilaya"})
            wilaya = str(wilaya)
        elif isinstance(wilaya, str) and WILAYA_RE.fullmatch(wilaya) \
                and 1 <= int(wilaya) <= 99:
            wilaya = str(int(wilaya))
        else:
            return self.reply(400, {"ok": False, "error": "bad_wilaya"})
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

    def handle_support(self, data):
        install_id = data.get("installId")
        if not isinstance(install_id, str) or not INSTALL_ID_RE.fullmatch(
                install_id):
            return self.reply(400, {"ok": False, "error": "bad_install_id"})
        text = data.get("text")
        if not isinstance(text, str):
            return self.reply(400, {"ok": False, "error": "empty"})
        text = text.strip()
        if not text or len(text) > 2000 or CONTROL_RE.search(text):
            return self.reply(400, {"ok": False, "error": "bad_text"})
        conn = db()
        try:
            conn.execute("INSERT INTO support(install_id,text,ts) "
                         "VALUES(?,?,?)",
                         (install_id, text, int(time.time())))
            conn.commit()
        finally:
            conn.close()
        return self.reply(200, {"ok": True})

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
        if not isinstance(body, str) or not body or len(body) > GS_BODY_MAX \
                or not GS_TOKEN_RE.search(body):
            return self.reply(400, {"ok": False, "error": "bad_body"})
        signature = hmac.new(
            secret.encode("utf-8"),
            f"{ts_text}|{nonce}|{body}".encode("utf-8"),
            hashlib.sha256).hexdigest()
        return self.reply(200, {"ok": True, "signature": signature,
                                "sig": signature})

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
                    "INSERT INTO announcements(title,body,ts,client_id) "
                    "VALUES(?,?,?,?)" + returning,
                    (title, body, int(time.time()), client_id))
            else:
                cur = conn.execute(
                    "INSERT INTO notifications(title,body,pushed,ts,client_id) "
                    "VALUES(?,?,0,?,?)" + returning,
                    (title, body, int(time.time()), client_id))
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
    print(f"upp-admin server on :{port} (db "
          f"{'neon' if DATABASE_URL else 'sqlite-local'}, admin password "
          f"{'set' if ADMIN_PASSWORD else 'MISSING'}, claim "
          f"{'set' if ADMIN_CLAIM_CODE else 'disabled'}, gs sign "
          f"{'set' if GS_SECRET else 'disabled'}, fcm "
          f"{'configured' if FCM_PROJECT_ID else 'not configured'})")
    Server(("0.0.0.0", port), Handler).serve_forever()
