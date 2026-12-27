/* UPP — التنقل وربط الشاشات. البيانات المعروضة حاليا تجريبية من معاينة محمد
   حتى تربط الشاشات بـ UPP_API بعد تجربة حية بحسابه. */
var classes=[
 ['08:00','09:30','مقدمة في الذكاء الاصطناعي','H2.7 · نوار فيصل','grad','القادمة',1],
 ['09:30','11:00','محاسبة التسيير','H2.7 · نسرين معياش','calc','محاضرة',0],
 ['11:00','12:30','أساسيات الإدارة الحديثة','H1.2 · علال عادل','building','موجهة',0],
 ['12:30','14:00','مقدمة في الذكاء الاصطناعي','TP3 · نوار فيصل','pen','تطبيقي',0]
];
document.getElementById('todayList').innerHTML=classes.map(function(c){
 return '<button class="row" onclick="show(\'schedule\')"><span class="ic">'+icon(c[4])+'</span><span class="tx"><b>'+c[2]+'</b><small>'+c[0]+' · '+c[3]+'</small></span><span class="chip'+(c[6]?'':' soft')+'">'+c[5]+'</span></button>';
}).join('');
document.getElementById('classList').innerHTML=classes.map(function(c){
 return '<div class="class"><div class="tm"><b>'+c[0]+'</b><small>'+c[1]+'</small></div><div><b class="t">'+c[2]+'</b><small class="m">'+c[3]+'</small></div></div>';
}).join('');
var subjects=[["أساسيات الإدارة الحديثة",1],["رياضيات مالية",2],["إحصاء 3",2],["محاسبة التسيير",3],["اقتصاد نقدي",2],["مالية عمومية",2],["اقتصاد كلي 1",2],["مقدمة في الذكاء الاصطناعي",1],["منهجية",1],["الإنجليزية الاقتصادية العامة",1]];
var total=subjects.reduce(function(a,s){return a+s[1]},0);
document.getElementById('subjectList').innerHTML=subjects.map(function(s){
 return '<div class="row"><span class="ic">'+icon('book')+'</span><span class="tx"><b>'+s[0]+'</b></span><span class="chip soft">معامل '+s[1]+'</span><span class="chip">--</span></div>';
}).join('');
document.getElementById('percentList').innerHTML=subjects.slice().sort(function(a,b){return b[1]-a[1]}).map(function(s){
 var p=(s[1]/total*100);
 return '<div class="bar-row"><div class="top">'+s[0]+'<span>'+p.toFixed(1)+'%</span></div><div class="track"><div class="fill" style="width:'+p+'%"></div></div></div>';
}).join('');
document.getElementById('calcList').innerHTML=subjects.map(function(s,i){
 return '<div class="calcrow"><div class="tx"><b>'+s[0]+'</b><small>معامل '+s[1]+'</small></div><input type="number" min="0" max="20" step="0.25" inputmode="decimal" placeholder="--" data-w="'+s[1]+'" oninput="calcAvg()"></div>';
}).join('');
function calcAvg(){
 var sum=0,w=0,n=0;
 document.querySelectorAll('#calcList input').forEach(function(inp){
   var v=parseFloat(inp.value);
   if(!isNaN(v)&&v>=0&&v<=20){sum+=v*+inp.dataset.w;w+=+inp.dataset.w;n++}
 });
 document.getElementById('avgNum').textContent=w?(sum/w).toFixed(2):'--';
 document.getElementById('avgNote').textContent=w?(n+' مقاييس'):'';
}
function soon(title,ic){
 document.getElementById('soonTitle').textContent=title;
 document.getElementById('soonIc').innerHTML=icon(ic);
 show('soon');
}
function show(id){
 document.querySelectorAll('.screen').forEach(function(e){e.classList.toggle('on',e.id===id)});
 var map={login:'home',home:'home',services:'home',soon:'home',schedule:'home',subjects:'home',calc:'home',percent:'home',grades:'grades',card:'card',library:'library',account:'account'};
 document.querySelectorAll('#nav button').forEach(function(b){b.classList.toggle('on',b.dataset.s===map[id])});
  document.getElementById('nav').style.display=(id==='login')?'none':'flex';
  document.body.classList.toggle('login-on',id==='login');
  if(id!=='login')kbReset();
 window.scrollTo(0,0);
}
if(location.hash&&document.getElementById(location.hash.slice(1)))show(location.hash.slice(1));
document.querySelectorAll('.days button,.chips button').forEach(function(b){
 b.onclick=function(){b.parentElement.querySelectorAll('button').forEach(function(x){x.classList.remove('on')});b.classList.add('on')};
});

/* ===== UPP boot: splash ثم جلسة أو دخول أو تجريبي ===== */
var UPP_VERSION_CODE = 1; /* يطابق web/update.json التجريبي، ويولد من البناء عند النشر (docs/updates.md) */
var demoMode = false;

function enterApp(demo) {
  demoMode = !!demo;
  document.getElementById('demoBadge').classList.toggle('on', demoMode);
  show(location.hash && document.getElementById(location.hash.slice(1)) && location.hash !== '#login'
    ? location.hash.slice(1) : 'home');
  checkUpdate();
}
function enterDemo() { enterApp(true); }
function logout() {
  UPP_API.logout();
  demoMode = false;
  document.getElementById('demoBadge').classList.remove('on');
  show('login');
}

/* فحص التحديث: update.json العام، صمت عند الفشل (docs/updates.md §1).
   قناة trial خلف كلمة سر المسؤول على السيرفر، لا تفحص من هنا. */
function checkUpdate() {
  fetch('update.json', { cache: 'no-store' }).then(function (r) {
    if (!r.ok) throw new Error('no-update-file');
    return r.json();
  }).then(function (u) {
    if (!u || !(u.versionCode > UPP_VERSION_CODE)) return;
    var card = document.getElementById('updateCard');
    document.getElementById('updateTitle').textContent = 'تحديث جديد ' + (u.versionName || '');
    document.getElementById('updateNotes').textContent = u.notes || '';
    document.getElementById('updateGo').onclick = function () {
      if (/^https:\/\//.test(u.apkUrl || '')) window.open(u.apkUrl, '_blank');
    };
    /* بوابة الإجباري: mandatory يخفي زر الإغلاق (docs/updates.md §1، مخارج الفشل في الغلاف الأصلي) */
    document.getElementById('updateLater').style.display = u.mandatory ? 'none' : '';
    document.getElementById('updateLater').onclick = function () { card.classList.remove('on'); };
    card.classList.add('on');
  }).catch(function () { /* صمت، يعاود عند الفتح الجاي */ });
}

/* شاشة الدخول */
var remember = true;
document.getElementById('rememberBtn').onclick = function () {
  remember = !remember;
  document.getElementById('rememberSwitch').classList.toggle('on', remember);
  this.setAttribute('aria-pressed', String(remember));
};
['loginUser', 'loginPass'].forEach(function (id) {
  document.getElementById(id).addEventListener('input', function () {
    this.closest('.field').classList.remove('err');
  });
});
document.getElementById('loginForm').onsubmit = function (ev) {
  ev.preventDefault();
  var btn = document.getElementById('loginBtn');
  var err = document.getElementById('loginErr');
  err.classList.remove('on');
  var empty = false;
  [['loginUser', 'fieldUser'], ['loginPass', 'fieldPass']].forEach(function (pair) {
    var field = document.getElementById(pair[1]);
    if (!document.getElementById(pair[0]).value.trim()) {
      empty = true;
      field.classList.remove('err');
      void field.offsetWidth;
      field.classList.add('err');
    } else {
      field.classList.remove('err');
    }
  });
  if (empty) return;
  btn.disabled = true;
  UPP_API.login(
    document.getElementById('loginUser').value.trim(),
    document.getElementById('loginPass').value,
    remember
  ).then(function () {
    btn.disabled = false; 
    enterApp(false);
  }).catch(function (e) {
    btn.disabled = false; 
    err.textContent = e.message === 'bad-credentials'
      ? 'بيانات الدخول غير صحيحة'
      : 'تعذر الاتصال بالخادم';
    err.classList.add('on');
  });
};

/* الإقلاع: جلسة صالحة (أو تجريبي) = splash هادئة قصيرة في الوسط ثم الرئيسية،
   بلا موجة الدخول وبلا طيران لموضعها. بلا جلسة = splash الحالية تنتهي في الدخول. */
(function boot() {
  var splash = document.getElementById('splash');
  var s = UPP_API.getSession();
  var calm = /[?&]demo\b/.test(location.search) || UPP_API.sessionValid(s);
  if (calm) splash.classList.add('calm');
  if (/[?&]demo\b/.test(location.search)) enterApp(true);
  else if (UPP_API.sessionValid(s)) enterApp(false);
  else show('login');
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) { splash.remove(); return; }
  setTimeout(function () {
    splash.classList.add('gone');
    setTimeout(function () { splash.remove(); }, 420);
  }, calm ? 1500 : 2050);
})();


/* الكيبورد في شاشة الدخول: الحقل المختار وزر الدخول يطلعو فوق الكيبورد
   بسلاسة متزامنة معاه، بلا قفزة. نقيسو بـvisualViewport ونحرّكو
   .login-inner بـtransform، والموجة تنكمش بـ.kb-open في CSS. */
var kbFullH = window.innerHeight, kbShift = 0, kbRaf = 0;
function kbReset() {
  kbShift = 0;
  var login = document.getElementById('login');
  login.classList.remove('kb-open');
  login.style.setProperty('--login-shift', '0px');
}
function kbUpdate() {
  var login = document.getElementById('login');
  if (!login.classList.contains('on')) return;
  var vv = window.visualViewport;
  var vvH = vv ? vv.height : window.innerHeight;
  var focused = document.activeElement &&
    (document.activeElement.id === 'loginUser' || document.activeElement.id === 'loginPass');
  if (!focused) kbFullH = Math.max(kbFullH, vvH, window.innerHeight);
  var kb = Math.max(0, kbFullH - vvH);
  if (kb < 70) { if (kbShift || login.classList.contains('kb-open')) kbReset(); return; }
  login.classList.add('kb-open');
  cancelAnimationFrame(kbRaf);
  kbRaf = requestAnimationFrame(function () {
    var btn = document.getElementById('loginBtn').getBoundingClientRect();
    var visibleBottom = (vv ? vv.offsetTop : 0) + vvH;
    var target = kbShift + (btn.bottom - (visibleBottom - 14));
    target = Math.max(0, Math.min(kb, target));
    if (Math.abs(target - kbShift) > 1) {
      kbShift = target;
      login.style.setProperty('--login-shift', kbShift + 'px');
    }
  });
}
if (window.visualViewport) {
  window.visualViewport.addEventListener('resize', kbUpdate);
  window.visualViewport.addEventListener('scroll', kbUpdate);
}
window.addEventListener('resize', kbUpdate);
['loginUser', 'loginPass'].forEach(function (id) {
  var inp = document.getElementById(id);
  inp.addEventListener('focus', function () {
    kbUpdate();
    setTimeout(kbUpdate, 140);
    setTimeout(kbUpdate, 380);
  });
  inp.addEventListener('blur', function () { setTimeout(kbUpdate, 120); });
});
/* منع قفزة السكرول التلقائية كي يطلع الكيبورد */
window.addEventListener('scroll', function () {
  if (document.body.classList.contains('login-on') && window.scrollY) window.scrollTo(0, 0);
}, { passive: true });

document.getElementById('eyeBtn').onclick = function () {
  var p = document.getElementById('loginPass');
  p.type = p.type === 'password' ? 'text' : 'password';
};
