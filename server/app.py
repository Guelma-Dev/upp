#!/usr/bin/env python3
"""خادم مسؤول UPP: إحصائيات مجهولة، إعلانات، إشعارات، دعم.

على نمط خادم وجبات الجامعة: التطبيق لا يعتمد عليه في الأساسيات،
ولا يصله اسم ولا رقم تسجيل أبدا — معرف تثبيت عشوائي ونسخة وولاية فقط.

التشغيل: ADMIN_PASSWORD=... python3 app.py  (المنفذ من PORT، افتراضي 8080)
النشر: Render خدمة ويب بايثون. البيانات في Neon Postgres عبر
DATABASE_URL في متغيرات Render فقط (كيما وجبات الجامعة) حتى لا تتصفر
عند إعادة التشغيل؛ بلا DATABASE_URL يرجع لملف SQLite محلي للتطوير.
FCM اختياري: FCM_PROJECT_ID + FCM_SERVICE_ACCOUNT_JSON (محتوى مفتاح
الخدمة في متغيرات Render فقط) أو GOOGLE_APPLICATION_CREDENTIALS (ملف) وPyJWT/cryptography في requirements.txt؛ بلا ذلك تسجل الإعلانات
والإشعارات ويصل الإعلان بشريط التطبيق عند الجلب.
"""
import hashlib
import hmac
import secrets
import json
import os
import sqlite3
import time
import urllib.request
from datetime import date, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DB_PATH = os.environ.get("DATABASE_PATH", os.path.join(
    os.path.dirname(os.path.abspath(__file__)), "upp-admin.db"))
DATABASE_URL = os.environ.get("DATABASE_URL", "")
ADMIN_PASSWORD = os.environ.get("ADMIN_PASSWORD", "")
# رمز مطالبة مرة واحدة: يولد عند النشر ويوضع في متغيرات Render وفي
# local-secrets.properties عند البناء فقط، ولا ينشر في المستودع أبدا.
ADMIN_CLAIM_CODE = os.environ.get("ADMIN_CLAIM_CODE", "")
FCM_PROJECT_ID = os.environ.get("FCM_PROJECT_ID", "")
FCM_TOPIC = "upp-announcements"

SCHEMA = """
    CREATE TABLE IF NOT EXISTS events(
        install_id TEXT, event TEXT, version TEXT, version_code INTEGER,
        wilaya TEXT, day TEXT, ts BIGINT);
    CREATE TABLE IF NOT EXISTS announcements(
        id {serial}, title TEXT, body TEXT, ts BIGINT);
    CREATE TABLE IF NOT EXISTS notifications(
        id {serial}, title TEXT, body TEXT, pushed INTEGER, ts BIGINT);
    CREATE TABLE IF NOT EXISTS support(
        id {serial}, install_id TEXT, text TEXT, ts BIGINT);
    CREATE TABLE IF NOT EXISTS admin_auth(
        id INTEGER PRIMARY KEY, salt TEXT, hash TEXT, ts BIGINT);
"""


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
            self.raw.commit()
        else:
            self.raw = sqlite3.connect(DB_PATH)
            self.raw.row_factory = sqlite3.Row
            self.raw.executescript(
                SCHEMA.format(serial="INTEGER PRIMARY KEY AUTOINCREMENT"))

    def execute(self, sql, params=()):
        if self.pg:
            self.cur.execute(sql.replace("?", "%s"), params)
            return self.cur
        return self.raw.execute(sql, params)

    def commit(self):
        self.raw.commit()

    def close(self):
        self.raw.close()


def db():
    return Conn()


def fcm_send(title, body):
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
        payload = {"message": {"topic": FCM_TOPIC,
                               "notification": {"title": title, "body": body},
                               "data": {"type": "announcement",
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


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, code, obj):
        data = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def body_json(self):
        try:
            n = int(self.headers.get("Content-Length", 0))
            if n <= 0 or n > 65536:
                return {}
            return json.loads(self.rfile.read(n).decode("utf-8"))
        except Exception:
            return {}

    def claimed(self, conn):
        return conn.execute(
            "SELECT salt,hash FROM admin_auth WHERE id=1").fetchone()

    def is_admin(self, conn=None):
        given = self.headers.get("X-Admin-Password", "")
        if not given:
            return False
        row = self.claimed(conn) if conn is not None else None
        if row:
            digest = hashlib.pbkdf2_hmac(
                "sha256", given.encode(), bytes.fromhex(row["salt"]),
                120000).hex()
            return hmac.compare_digest(digest, row["hash"])
        return bool(ADMIN_PASSWORD) and hmac.compare_digest(
            given, ADMIN_PASSWORD)

    def do_GET(self):
        conn = db()
        try:
            if self.path == "/health":
                return self.reply(200, {"ok": True})
            if self.path == "/api/notifications":
                rows = conn.execute(
                    "SELECT id,title,body,ts FROM notifications "
                    "ORDER BY id DESC LIMIT 20").fetchall()
                return self.reply(200, {"ok": True, "notifications": [
                    dict(r) for r in rows]})
            if self.path == "/api/announcements":
                rows = conn.execute(
                    "SELECT id,title,body FROM announcements "
                    "ORDER BY id DESC LIMIT 5").fetchall()
                return self.reply(200, {"ok": True, "announcements": [
                    {"id": "srv-" + str(r["id"]), "title": r["title"],
                     "body": r["body"]} for r in rows]})
            if self.path in ("/api/admin/stats", "/api/admin/support"):
                if not self.is_admin(conn):
                    return self.reply(401, {"ok": False, "error": "auth"})
                if self.path == "/api/admin/support":
                    rows = conn.execute(
                        "SELECT id,text,ts FROM support ORDER BY id DESC "
                        "LIMIT 100").fetchall()
                    return self.reply(200, {"ok": True, "support": [
                        dict(r) for r in rows]})
                return self.reply(200, {"ok": True, "stats": self.stats(conn)})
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

    def do_POST(self):
        conn = db()
        try:
            data = self.body_json()
            if self.path == "/api/events":
                install_id = str(data.get("installId", ""))[:64]
                event = data.get("event")
                if not install_id or event not in ("install", "login"):
                    return self.reply(400, {"ok": False, "error": "bad_event"})
                conn.execute(
                    "INSERT INTO events VALUES(?,?,?,?,?,?,?)",
                    (install_id, event, str(data.get("version", ""))[:32],
                     int(data.get("versionCode", 0) or 0),
                     str(data.get("wilaya", ""))[:16],
                     date.today().isoformat(), int(time.time())))
                conn.commit()
                return self.reply(200, {"ok": True})
            if self.path == "/api/support":
                text = str(data.get("text", "")).strip()[:2000]
                if not text:
                    return self.reply(400, {"ok": False, "error": "empty"})
                conn.execute("INSERT INTO support(install_id,text,ts) "
                             "VALUES(?,?,?)",
                             (str(data.get("installId", ""))[:64], text,
                              int(time.time())))
                conn.commit()
                return self.reply(200, {"ok": True})
            if self.path == "/api/admin/claim":
                # مطالبة مرة واحدة من تطبيق المسؤول: رمز المطالبة يثبت
                # أن الطلب من نسخته، وكلمته تخزن بهاش مملح في Neon.
                password = str(data.get("password", ""))
                code = str(data.get("claimCode", ""))
                if len(password) < 6:
                    return self.reply(400, {"ok": False, "error": "short"})
                row = self.claimed(conn)
                if row:
                    digest = hashlib.pbkdf2_hmac(
                        "sha256", password.encode(),
                        bytes.fromhex(row["salt"]), 120000).hex()
                    ok = hmac.compare_digest(digest, row["hash"])
                    return self.reply(200 if ok else 401,
                                      {"ok": ok, "claimed": True})
                if not ADMIN_CLAIM_CODE or not hmac.compare_digest(
                        code, ADMIN_CLAIM_CODE):
                    return self.reply(401, {"ok": False, "error": "claim"})
                salt = secrets.token_hex(16)
                digest = hashlib.pbkdf2_hmac(
                    "sha256", password.encode(), bytes.fromhex(salt),
                    120000).hex()
                conn.execute(
                    "INSERT INTO admin_auth(id,salt,hash,ts) VALUES(1,?,?,?)",
                    (salt, digest, int(time.time())))
                conn.commit()
                return self.reply(200, {"ok": True, "claimed": True})
            if self.path == "/api/admin/password":
                if not self.is_admin(conn):
                    return self.reply(401, {"ok": False, "error": "auth"})
                password = str(data.get("password", ""))
                if len(password) < 6:
                    return self.reply(400, {"ok": False, "error": "short"})
                salt = secrets.token_hex(16)
                digest = hashlib.pbkdf2_hmac(
                    "sha256", password.encode(), bytes.fromhex(salt),
                    120000).hex()
                if self.claimed(conn):
                    conn.execute(
                        "UPDATE admin_auth SET salt=?,hash=?,ts=? WHERE id=1",
                        (salt, digest, int(time.time())))
                else:
                    conn.execute(
                        "INSERT INTO admin_auth(id,salt,hash,ts) "
                        "VALUES(1,?,?,?)", (salt, digest, int(time.time())))
                conn.commit()
                return self.reply(200, {"ok": True})
            if self.path in ("/api/admin/announcements",
                             "/api/admin/notifications"):
                if not self.is_admin(conn):
                    return self.reply(401, {"ok": False, "error": "auth"})
                title = str(data.get("title", "")).strip()[:120]
                body = str(data.get("body", "")).strip()[:500]
                if not title and not body:
                    return self.reply(400, {"ok": False, "error": "empty"})
                pushed = fcm_send(title, body)
                if self.path.endswith("announcements"):
                    conn.execute("INSERT INTO announcements(title,body,ts) "
                                 "VALUES(?,?,?)", (title, body, int(time.time())))
                else:
                    conn.execute("INSERT INTO notifications(title,body,pushed,ts) "
                                 "VALUES(?,?,?,?)",
                                 (title, body, 1 if pushed else 0, int(time.time())))
                conn.commit()
                return self.reply(200, {"ok": True, "pushed": pushed,
                                        "fcm": bool(FCM_PROJECT_ID)})
            return self.reply(404, {"ok": False, "error": "not_found"})
        finally:
            conn.close()


if __name__ == "__main__":
    port = int(os.environ.get("PORT", "8080"))
    db().close()
    print(f"upp-admin server on :{port} (db "
          f"{'neon' if DATABASE_URL else 'sqlite-local'}, admin password "
          f"{'set' if ADMIN_PASSWORD else 'MISSING'}, fcm "
          f"{'configured' if FCM_PROJECT_ID else 'not configured'})")
    ThreadingHTTPServer(("0.0.0.0", port), Handler).serve_forever()
