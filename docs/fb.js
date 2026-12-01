/* Облако «Мои деньги»: Firebase (вход по почте и паролю + Firestore с офлайн-кэшем).
   Отдаёт странице window.MD_BACKEND = Promise<{db, uid}> с тем же видом API, что у базы claude.ai:
   db.collection(path).doc(id).set(body) и db.collection(path).onSnapshot(next, error). */
(function () {
  var V = '10.12.2', BASE = 'https://www.gstatic.com/firebasejs/' + V + '/';
  var CFG = window.MD_FIREBASE_CONFIG;

  function load(src) {
    return new Promise(function (ok, bad) {
      var s = document.createElement('script');
      s.src = src; s.onload = ok; s.onerror = function () { bad(new Error('load ' + src)) };
      document.head.appendChild(s);
    });
  }

  /* Firestore не принимает пустые имена полей и undefined — чистим перед записью */
  function clean(v) {
    if (Array.isArray(v)) return v.map(clean);
    if (v && typeof v === 'object') {
      var o = {};
      for (var k in v) if (k !== '' && v[k] !== undefined) o[k] = clean(v[k]);
      return o;
    }
    return v;
  }

  function wrap(fs) {
    return {
      collection: function (path) {
        var c = fs.collection(path);
        return {
          doc: function (id) { return { set: function (b) { return c.doc(id).set(clean(b)) } } },
          onSnapshot: function (next, err) { return c.onSnapshot(next, err) }
        };
      }
    };
  }

  /* ---------- экран входа ---------- */
  var box;
  var ERR = {
    'auth/invalid-email': 'Неверный адрес почты',
    'auth/missing-password': 'Введите пароль',
    'auth/weak-password': 'Пароль слишком короткий — нужно хотя бы 6 символов',
    'auth/email-already-in-use': 'Такой аккаунт уже есть — нажмите «Войти»',
    'auth/invalid-credential': 'Неверная почта или пароль',
    'auth/wrong-password': 'Неверная почта или пароль',
    'auth/user-not-found': 'Аккаунта с такой почтой нет — нажмите «Создать аккаунт»',
    'auth/too-many-requests': 'Слишком много попыток, подождите немного',
    'auth/network-request-failed': 'Нет связи с интернетом'
  };
  function msg(e) { return ERR[e && e.code] || ('Не получилось: ' + ((e && e.message) || e)) }

  function showLogin(note) {
    if (!box) {
      box = document.createElement('div');
      box.id = 'mdLogin';
      box.style.cssText = 'position:fixed;inset:0;z-index:50;background:var(--bg);display:flex;align-items:center;justify-content:center;padding:24px 16px';
      box.innerHTML =
        '<div class="card" style="width:100%;max-width:380px">' +
        '<div class="lbl">Мои деньги</div><h2 style="margin:2px 0 6px">Вход</h2>' +
        '<p class="lbl" style="margin:0 0 14px">Одни и те же почта и пароль на телефоне и на компьютере — данные общие.</p>' +
        '<label class="f"><span>Почта</span><input id="mdEm" type="email" autocomplete="username" inputmode="email"></label>' +
        '<label class="f"><span>Пароль</span><input id="mdPw" type="password" autocomplete="current-password"></label>' +
        '<div id="mdErr" class="lbl" style="color:var(--bad);min-height:18px;margin-bottom:8px"></div>' +
        '<div class="btns"><button class="btn p" id="mdIn" style="flex:1">Войти</button><button class="btn" id="mdNew">Создать аккаунт</button></div>' +
        '<button class="link" id="mdForgot" style="margin-top:10px">Забыли пароль?</button></div>';
      document.body.appendChild(box);
      var em = box.querySelector('#mdEm'), pw = box.querySelector('#mdPw'), er = box.querySelector('#mdErr');
      var go = function (fn) {
        er.textContent = '';
        var e = em.value.trim(), p = pw.value;
        if (!e) { er.textContent = 'Введите почту'; return }
        fn(e, p).catch(function (x) { er.textContent = msg(x) });
      };
      box.querySelector('#mdIn').onclick = function () { go(function (e, p) { return firebase.auth().signInWithEmailAndPassword(e, p) }) };
      box.querySelector('#mdNew').onclick = function () { go(function (e, p) { return firebase.auth().createUserWithEmailAndPassword(e, p) }) };
      box.querySelector('#mdForgot').onclick = function () {
        var e = em.value.trim(); er.textContent = '';
        if (!e) { er.textContent = 'Введите почту, на неё придёт ссылка для смены пароля'; return }
        firebase.auth().sendPasswordResetEmail(e).then(function () { er.style.color = 'var(--good)'; er.textContent = 'Письмо отправлено на ' + e })
          .catch(function (x) { er.style.color = 'var(--bad)'; er.textContent = msg(x) });
      };
      pw.addEventListener('keydown', function (ev) { if (ev.key === 'Enter') box.querySelector('#mdIn').click() });
    }
    if (note) box.querySelector('#mdErr').textContent = note;
    box.style.display = 'flex';
  }
  function hideLogin() { if (box) box.style.display = 'none' }

  window.MD_BACKEND = new Promise(function (resolve) {
    function start() {
      if (!CFG || !CFG.apiKey) { resolve(null); return }  /* облако не настроено → страница работает локально */
      Promise.all([load(BASE + 'firebase-app-compat.js')])
        .then(function () { return Promise.all([load(BASE + 'firebase-auth-compat.js'), load(BASE + 'firebase-firestore-compat.js')]) })
        .then(function () {
          firebase.initializeApp(CFG);
          var fs = firebase.firestore();
          fs.enablePersistence({ synchronizeTabs: true }).catch(function () {});
          var done = false;
          firebase.auth().onAuthStateChanged(function (u) {
            if (u) {
              hideLogin();
              window.MD_ACCOUNT = { email: u.email, signOut: function () { firebase.auth().signOut().then(function () { location.reload() }) } };
              if (!done) { done = true; resolve({ db: wrap(fs), uid: u.uid }) }
            } else if (!done) showLogin();
          });
        })
        .catch(function () {
          showLogin('Не удалось загрузить вход — проверьте интернет и откройте приложение снова');
        });
    }
    if (document.body) start(); else document.addEventListener('DOMContentLoaded', start);
  });
})();
