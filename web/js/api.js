/* UPP — طبقة API بروقرس.
   كل دالة موثقة بمصدرها في docs/api-map.md.
   لا أسرار مضمنة أبدا: لا سر توقيع GS ولا توكن Moodle (api-map.md §6 و§9.3، قرار مؤجل).
   كلمة السر لا تخزن في الويب؛ «ابقَ مسجلاً» يمر عبر خزنة الجهاز في الغلاف الأصلي إن توفرت. */
'use strict';

var UPP_API = (function () {
  var AUTH_HOST = 'https://progres.mesrs.dz';            // api-map.md §0
  var BASE = 'https://api-webetu.mesrs.dz/api/infos';   // api-map.md §0
  var SESSION_KEY = 'upp_session';
  var LOGGED_OUT_KEY = 'upp_logged_out';

  /* ---------- الجلسة (api-map.md §1.2) ---------- */
  function getSession() {
    try { return JSON.parse(localStorage.getItem(SESSION_KEY) || 'null'); }
    catch (e) { return null; }
  }
  function saveSession(s) {
    localStorage.setItem(SESSION_KEY, JSON.stringify(s));
    localStorage.removeItem(LOGGED_OUT_KEY);
  }
  function clearSession() { localStorage.removeItem(SESSION_KEY); }

  /* فك claims من JWT بلا تحقق توقيع، للقراءة فقط (api-map.md §0: x-ind-id وdias) */
  function claims(token) {
    try {
      var part = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
      return JSON.parse(decodeURIComponent(escape(atob(part))));
    } catch (e) { return {}; }
  }
  function sessionValid(s) {
    if (!s || !s.token) return false;
    var exp = claims(s.token).exp;
    return !exp || exp * 1000 > Date.now();
  }

  /* ---------- خزنة الجهاز (api-map.md §1.2 و§1.3) ----------
     الغلاف الأصلي يوفر window.UppVault = {save(u,p), load(), clear()}
     مربوطة بـ Android Keystore. في المتصفح غير موجودة، فلا إعادة دخول صامتة. */
  function vault() { return window.UppVault || null; }

  /* الدخول: POST progres.mesrs.dz/api/authentication/v1/ (api-map.md §1.1) */
  function login(username, password, remember) {
    return fetch(AUTH_HOST + '/api/authentication/v1/', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Accept': 'application/json' },
      body: JSON.stringify({ username: username, password: password })
    }).then(function (r) {
      if (r.status === 400 || r.status === 401) throw new Error('bad-credentials');
      if (!r.ok) throw new Error('server-' + r.status);
      return r.json();
    }).then(function (data) {
      var s = {
        token: data.token, uuid: data.uuid,
        etab: data.etablissementId, name: data.userName || ''
      };
      saveSession(s);
      if (remember && vault()) vault().save(username, password);
      return s;
    });
  }

  /* الخروج الصريح: يمسح الجلسة والخزنة ويمنع إعادة الدخول الصامتة (api-map.md §1.2) */
  function logout() {
    clearSession();
    localStorage.setItem(LOGGED_OUT_KEY, '1');
    if (vault()) vault().clear();
  }

  /* إعادة دخول صامتة من الخزنة، طيران واحد مشترك (api-map.md §1.3) */
  var refreshFlight = null;
  function silentRelogin() {
    if (localStorage.getItem(LOGGED_OUT_KEY)) return Promise.reject(new Error('logged-out'));
    if (!vault()) return Promise.reject(new Error('no-vault'));
    if (refreshFlight) return refreshFlight;
    refreshFlight = Promise.resolve(vault().load()).then(function (cred) {
      if (!cred || !cred.username) throw new Error('no-credentials');
      return login(cred.username, cred.password, true);
    }).then(function (s) { refreshFlight = null; return s; },
            function (e) { refreshFlight = null; throw e; });
    return refreshFlight;
  }

  /* هيدرز api-webetu: توكن خام بلا Bearer + x-ind-id + x-dia-id (api-map.md §0) */
  function headers(s, dia) {
    var c = claims(s.token);
    var h = { 'authorization': s.token, 'Accept': 'application/json' };
    if (c.idIndividu) h['x-ind-id'] = String(c.idIndividu);
    var d = dia || (c.dias && c.dias[0]);
    if (d) h['x-dia-id'] = String(d);
    return h;
  }

  /* GET عام على api-webetu مع تجديد صامت مرة عند 401 (api-map.md §1.3 و§11.3) */
  function get(path, dia, retried) {
    var s = getSession();
    if (!sessionValid(s)) {
      if (retried) return Promise.reject(new Error('no-session'));
      return silentRelogin().then(function () { return get(path, dia, true); });
    }
    return fetch(BASE + path, { headers: headers(s, dia) }).then(function (r) {
      if (r.status === 401 && !retried) {
        return silentRelogin().then(function () { return get(path, dia, true); });
      }
      if (!r.ok) throw new Error('server-' + r.status);
      return r.json();
    });
  }

  return {
    getSession: getSession, sessionValid: sessionValid,
    login: login, logout: logout, silentRelogin: silentRelogin,

    /* بطاقات التسجيل لكل سنة (api-map.md §2: GET /bac/{uuid}/dias) */
    cards: function () { return get('/bac/' + getSession().uuid + '/dias'); },
    /* بيانات الفرد، مصدر حقول بطاقة الطالب (api-map.md §2 و§4) */
    me: function () { return get('/bac/' + getSession().uuid + '/individu'); },
    /* كشوف الفترات بالمعدلات (api-map.md §2) */
    transcripts: function (dia) {
      return get('/bac/' + getSession().uuid + '/dias/' + dia + '/periode/bilans', dia);
    },
    /* علامات الامتحانات (api-map.md §2) */
    examMarks: function (dia) { return get('/planningSession/dia/' + dia + '/noteExamens', dia); },
    /* علامات التقييم المستمر CC (api-map.md §2) */
    ccMarks: function (dia) { return get('/controleContinue/dia/' + dia + '/notesCC', dia); },
    /* حصص جدول التوقيت (api-map.md §3) */
    schedule: function (dia) { return get('/seanceEmploi/inscription/' + dia, dia); },
    /* المواد والمعاملات (api-map.md §3) */
    coefficients: function (oid, nid) {
      return get('/offreFormation/' + oid + '/niveau/' + nid + '/Coefficients');
    },
    /* المجموعة والفوج (api-map.md §3) */
    groups: function (dia) { return get('/dia/' + dia + '/groups', dia); },
    /* الديون، رد فارغ يتحول قائمة فارغة عند المستهلك (api-map.md §5 و§11.5) */
    debts: function () { return get('/dettes/' + getSession().uuid); },
    /* صورة الطالب، عطل 500 معروف عند الوزارة لبعض الحسابات (api-map.md §4) */
    photoUrl: function () { return AUTH_HOST + '/api/infos/image/' + getSession().uuid; }
  };
})();
