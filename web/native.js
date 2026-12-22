/* Подключение экрана к настоящему лаунчеру. Работает только внутри приложения, где есть TurboNative. */
const calls = {};
let seq = 0;
const N = (method, args = {}) => new Promise((ok, no) => {
  const id = String(++seq);
  calls[id] = [ok, no];
  NAT.call(id, method, JSON.stringify(args));
});
window.turboReply = (id, good, text) => {
  const c = calls[id];
  if (!c) return;
  delete calls[id];
  if (good) c[0](text ? JSON.parse(text) : null);
  else c[1](new Error(text));
};

let working = '';
function progress(text, part) {
  working = text;
  $('job').classList.toggle('wait', part < 0);
  $('job').style.scale = (part < 0 ? 1 : Math.max(.02, part)) + ' 1';
  $('go').querySelector('b').textContent = text ? text + (part >= 0 ? ' ' + Math.round(part * 100) + '%' : '…') : 'Играть';
  $('go').classList.toggle('small', !!text);
  if (!text) $('job').style.scale = '0 1';
}
window.turboProgress = progress;

const fail = e => dlg(`<h2>Не получилось</h2><p>${esc(e.message)}</p><button class="main" data-a="close">Понятно</button>`);
async function work(text, job) {
  if (working) { toast('Дождитесь конца: ' + working.toLowerCase()); return; }
  progress(text, -1);
  try { return await job(); } catch (e) { fail(e); } finally { progress('', -1); draw(); }
}

const tint = ['#9fe8a8', '#d9b6ff', '#ffc79a', '#a9d4ff', '#ffe28a', '#ffb0bd', '#e8dcc0'];
const color = s => tint[[...s].reduce((a, c) => a + c.charCodeAt(0), 0) % tint.length];
const LN = { fabric: 'Fabric', quilt: 'Quilt', minecraft: 'Vanilla', forge: 'Forge', neoforge: 'NeoForge' };
const looks = Object.fromEntries((S.builds || []).filter(b => b.id).map(b => [b.id, b]));
const defaults = ['plains', 'mesa', 'snow', 'sakura', 'island', 'lava'];
let curId = (S.builds[S.cur] || {}).id;
S.builds = [];
S.found = []; S.next = null; S.searchKey = '';

function adopt(d, i) {
  const old = S.builds.find(b => b.id === d.id) || looks[d.id] || {};
  const b = Object.assign({ t: blocks[i % 8][0], s: blocks[i % 8][1], pic: `p/${defaults[i % 6]}_s.jpg`, mods: [], snaps: [] }, old);
  if (!old.id) b.th = { ...T0, img: `p/${defaults[i % 6]}.jpg` };
  return Object.assign(b, { id: d.id, n: d.name, gv: d.gameVersion, l: LN[d.loader], ui: d.ui == null ? null : +d.ui, preset: d.preset, renderer: d.renderer, count: d.mods, pocket: d.pocket });
}

async function refresh() {
  const st = await N('state');
  S.heap = st.heapMb; S.tight = st.memoryIsTight; S.account = st.account; S.version = st.version;
  S.builds = st.builds.map(adopt);
  S.cur = Math.max(0, S.builds.findIndex(b => b.id === curId));
  await fill();
}

/* моды и копии выбранной сборки */
async function fill() {
  const b = S.builds[S.cur];
  if (b) {
    curId = b.id; S.preset = b.preset;
    const [mods, snaps] = await Promise.all([N('mods', { build: b.id }), N('snapshots', { build: b.id })]);
    b.mods = mods.map(m => Object.assign([m.name, m.description || m.file, color(m.name), m.enabled ? 1 : 0], { file: m.file, icon: m.icon, id: m.id }));
    b.snaps = snaps.map(s => Object.assign([new Date(s.id).toLocaleString('ru', { day: 'numeric', month: 'long', hour: '2-digit', minute: '2-digit' }), s.reason + (s.worlds ? ', вместе с мирами' : '')], { id: s.id }));
    b.count = mods.filter(m => m.enabled).length;
  }
  draw(); scene();
}

/* магазин */
const kindsId = ['mod', 'modpack', 'shader', 'resourcepack'];
let typing;
async function find(more) {
  const b = S.builds[S.cur], q = $('q').value.trim(), key = [S.kind, b && b.id, q].join('|');
  if (!more && key === S.searchKey) return;
  S.searchKey = key; S.searching = true;
  if (!more) { S.found = []; S.next = null; }
  S.searchError = ''; nhits();
  try {
    const r = await N('search', { build: b && b.id, type: kindsId[S.kind], query: q, offset: more ? S.next : 0 });
    if (S.searchKey !== key) return;
    S.found.push(...r.items); S.next = r.next;
  } catch (e) { if (S.searchKey === key) { S.searchError = e.message; S.searchKey = ''; } }
  S.searching = false; nhits();
}
function nhits() {
  const b = S.builds[S.cur];
  $('fit').textContent = S.kind === 1 ? 'Готовые сборки для Fabric. Каждая ставится отдельно.' : b ? `Показано то, что подходит к «${b.n}» (${b.gv}, ${b.l})` : '';
  const list = S.found.map((m, i) => row(Object.assign([m.title, m.description, color(m.title)], { icon: m.icon }), `<button class="main" data-a="get" data-i="${i}">Скачать</button>`)).join('');
  const tail = S.searching ? '<p>Ищу…</p>' : S.searchError ? `<p>${esc(S.searchError)}</p><button class="pill" data-a="again">Повторить</button>`
    : !S.found.length ? '<p>Ничего не нашлось. Попробуйте другое слово или вкладку.</p>' : S.next != null ? '<button class="pill" data-a="more">Показать ещё</button>' : '';
  show($('hits'), list + tail, 'n' + S.kind);
}
$('q').oninput = () => { clearTimeout(typing); typing = setTimeout(() => find(), 450); };

const auto = () => !(S.off || [])[1];
const VERS = ['1.21.1', '1.21.4', '1.20.1', '1.19.2', '1.18.2', '1.16.5'];
let bad = null;

Object.assign(act, {
  view: i => { S.view = i; $('main').scrollTop = 0; if (i === 'store') setTimeout(() => find()); },
  kind: i => { S.kind = +i; setTimeout(() => find()); },
  more: () => find(true), again: () => find(),
  build: i => { S.cur = +i; S.view = 'home'; fill().catch(fail); },
  preset: i => { const b = B(); S.preset = b.preset = +i; N('update', { build: b.id, preset: +i }).catch(fail); },
  auto: () => { act.preset(1); toast('Готово: режим Turbo, память и графика подобраны под телефон'); },
  mod: i => {
    const b = B(), m = b.mods[i], on = !m[3];
    m[3] = on ? 1 : 0;
    N('setMod', { build: b.id, file: m.file, enabled: on, backup: auto() }).then(r => { if (r && r.note) toast(r.note); return refresh(); }).catch(e => { fail(e); return refresh(); });
  },
  modinfo: i => { const m = B().mods[i]; bad = m.file; dlg(`<h2>${esc(m[0])}</h2><p>${esc(m[1])}</p><p class="dim">${esc(m.file)}</p><div class="two"><button class="pill" data-a="moddel">Удалить</button><button class="main" data-a="close">Закрыть</button></div>`); },
  moddel: () => { $('dlg').close(); const b = B(); N('deleteMod', { build: b.id, file: bad, backup: auto() }).then(() => { toast('Мод удалён'); return refresh(); }).catch(fail); },
  snap: () => work('Делаю копию', async () => { await N('snapshot', { build: B().id }); await fill(); toast('Копия готова'); }),
  undo: i => { const s = B().snaps[i]; bad = s.id; dlg(`<h2>Вернуть сборку?</h2><p>Моды и настройки станут такими, как ${esc(s[0])}.${s[1].includes('мирами') ? ' Миры тоже вернутся, новое в них пропадёт.' : ' Миры останутся как есть.'}</p><div class="two"><button class="pill" data-a="close">Отмена</button><button class="main" data-a="undo2">Вернуть</button></div>`); },
  undo2: () => { $('dlg').close(); const id = bad; work('Возвращаю', async () => { await N('restore', { build: B().id, id }); await refresh(); toast('Сборка возвращена'); }); },
  get: i => { const m = S.found[i], type = kindsId[S.kind], b = S.builds[S.cur]; if (type !== 'modpack' && !b) return act.new(); work('Скачиваю', async () => {
    const r = await N('install', { build: b && b.id, type, project: m.id, backup: auto() });
    if (type === 'modpack') { curId = r.id; S.view = 'home'; S.tab = 'mods'; }
    await refresh(); toast((r && r.note) || m.title + ' установлен'); }); },
  new: () => dlg(`<h2>Новая сборка</h2><label for="nn">Название</label><input id="nn" maxlength="24" value="${S.builds.length ? 'Моя сборка' : 'Выживание Turbo'}"><label for="nv">Версия игры</label><select id="nv">${VERS.map(v => `<option>${v}</option>`).join('')}</select><label for="nl">Загрузчик модов</label><select id="nl"><option value="fabric">Fabric (моды на скорость сразу)</option><option value="quilt">Quilt</option><option value="minecraft">Без модов</option></select><p class="dim">Forge и NeoForge появятся позже.</p><div class="two"><button class="pill" data-a="close">Отмена</button><button class="main" data-a="make">Создать</button></div>`),
  make: () => { const a = { name: $('nn').value, gameVersion: $('nv').value, loader: $('nl').value }; $('dlg').close(); work('Создаю сборку', async () => { const r = await N('create', a); curId = r.id; S.view = 'home'; S.tab = 'mods'; await refresh(); toast('Сборка создана'); }); },
  drop: () => dlg(`<h2>Удалить «${esc(B().n)}»?</h2><p>Пропадут моды, миры и копии этой сборки. Вернуть их не получится.</p><div class="two"><button class="main" data-a="close">Оставить</button><button class="pill" data-a="drop2">Удалить</button></div>`),
  drop2: () => { $('dlg').close(); const id = B().id; work('Удаляю', async () => { await N('remove', { build: id }); curId = ''; S.tab = 'mods'; await refresh(); }); },
  uisw: i => { const b = B(); if (+i === 0 && !b.pocket) return toast('Pocket UI работает только с Fabric 1.21 и 1.21.1'); b.ui = +i ? 0 : 1; N('update', { build: b.id, ui: !+i }).then(refresh).catch(fail); },
  uiset: i => { const b = B(); b.ui = +i; $('dlg').close(); N('update', { build: b.id, ui: !!+i }).then(refresh).then(nplay).catch(fail); },
  acc: () => { if ($('dlg').open) $('dlg').close(); N('login').catch(fail); },
  engine: () => N('engine').catch(fail),
  crash: () => crash(true),
  fix: () => { $('dlg').close(); const p = bad.install; work('Скачиваю мод', async () => { await N('install', { build: B().id, type: 'mod', project: p, backup: auto() }); await refresh(); toast('Мод скачан, можно играть'); }); },
  fixoff: () => { $('dlg').close(); const f = bad.disableFile; N('setMod', { build: B().id, file: f, enabled: false, backup: auto() }).then(refresh).then(() => toast('Мод отключён, можно играть')).catch(fail); },
  lighter: () => { $('dlg').close(); act.preset(0); toast('Включён режим «Максимум FPS»'); },
});

async function crash(force) {
  const r = await N('crash', { build: curId, force });
  if (!r) { if (force) toast('Последний запуск был без ошибок'); return; }
  bad = r;
  dlg(`<h2>${esc(r.title)}</h2><p>${esc(r.text)}</p>${r.install ? '<button class="main" data-a="fix">Скачать недостающий мод</button>' : ''}${r.disableFile ? `<button class="pill" data-a="fixoff">Отключить ${esc(r.disableName)}</button>` : ''}${r.lessMemory ? '<button class="main" data-a="lighter">Включить «Максимум FPS»</button>' : ''}<button class="pill" data-a="close">Закрыть</button>`);
}

async function nplay() {
  const b = S.builds[S.cur];
  if (!b) return act.new();
  if (!S.account) return dlg('<h2>Войдите в аккаунт</h2><p>Для Minecraft Java нужен аккаунт Microsoft, на котором куплена игра.</p><div class="two"><button class="pill" data-a="close">Позже</button><button class="main" data-a="acc">Войти</button></div>');
  if (b.ui == null && b.pocket) return askUi();
  await work('Запускаю', () => N('play', { build: b.id, controls: controls() }));
}

/* раскладка кнопок для игры: рисунки значков едут вместе с ней */
const controls = () => ({ pad: K.pad, sens: K.sens, inv: K.inv, tap: K.tap, style: K.st, accent: TH().acc, keys: K.L[K.pad], icons: pix, labels: Object.assign({}, names, short) });

window.turboResume = () => refresh().then(() => crash(false)).catch(() => {});
window.turboBack = () => {
  if ($('dlg').open) { $('dlg').close(); return true; }
  if (!$('bag').hidden) { $('bag').hidden = true; return true; }
  if (!$('eadd').hidden) { $('eadd').hidden = true; return true; }
  if (!$('game').hidden) { bye(); return true; }
  if (S.view !== 'home') { S.view = 'home'; draw(); return true; }
  return false;
};
window.turboPlay = nplay;
refresh().then(() => { if (!S.builds.length) act.new(); else return crash(false); }).catch(fail);
