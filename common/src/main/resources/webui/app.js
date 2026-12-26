'use strict';

// ── state ──────────────────────────────────────────────
let me = null;                       // { uuid, name, isOp }
let folders = new Map();             // id -> folder
let currentId = null;                // null = トップ（ルート一覧）
let settingsOpen = false;

// ── API ────────────────────────────────────────────────
async function api(method, path, body, signal) {
  const opts = { method, headers: { 'Content-Type': 'application/json' } };
  if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) opts.headers['X-ABS-CSRF'] = '1';
  if (body !== undefined) opts.body = JSON.stringify(body);
  if (signal) opts.signal = signal;
  const res = await fetch('/api' + path, opts);
  if (res.status === 401) {
    invalidateOrgSession();
    invalidateSpeechSession();
    showError('セッションが切れています。ゲーム内で /abs ui を再実行してください。');
    return null;
  }
  return res;
}

// ── init ───────────────────────────────────────────────
async function init() {
  const meRes = await api('GET', '/me');
  if (!meRes || !meRes.ok) { showError('認証に失敗しました。'); return; }
  me = await meRes.json();
  document.getElementById('player-name').textContent = me.name + (me.isOp ? ' (OP)' : '');
  document.getElementById('btn-speech-admin').hidden = false;
  document.getElementById('btn-org-admin').hidden = !me.organizationManagement;
  if (me.isOp) {
    document.getElementById('btn-speakers').hidden = false;
  }

  await reload(true);
}

async function reload(initial = false) {
  const res = await api('GET', '/library');
  if (res?.status === 503) {
    document.getElementById('current-title').textContent = '静的ライブラリは認可機能の更新中です';
    return;
  }
  if (!res || !res.ok) { showError('フォルダの取得に失敗しました。'); return; }
  const list = await res.json();
  folders = new Map(list.map(f => [f.id, f]));
  if (initial) {
    currentId = list.find(f => f.root && f.ownerUuid === me.uuid)?.id ?? null;
    document.getElementById('change-folder').value = currentId ?? '';
    document.getElementById('change-recovery').hidden = !me.isOp;
  }
  document.getElementById('library-changes').hidden = !me.libraryAcl;
  render();
}

// ── derived ────────────────────────────────────────────
function childrenOf(parentId) {
  return [...folders.values()].filter(f => f.parentId === parentId);
}
// トップレベル = parentId が null、または取得集合に親がいないフォルダ（共有された入口）
function topLevel() {
  return [...folders.values()].filter(f => f.parentId === null || !folders.has(f.parentId));
}
function permitted(folder, permission) {
  return folder?.permissions?.includes(permission) === true;
}
function canManage(folder) {
  return permitted(folder, 'CONFIGURE') || permitted(folder, 'WRITE');
}
function pathTo(id) {
  const chain = [];
  let cur = folders.get(id);
  while (cur) {
    chain.unshift(cur);
    cur = cur.parentId && folders.has(cur.parentId) ? folders.get(cur.parentId) : null;
  }
  return chain;
}

// ── render ─────────────────────────────────────────────
function render() {
  const current = currentId ? folders.get(currentId) : null;
  if (currentId && !current) { currentId = null; }   // 削除等で消えた場合

  renderBreadcrumb();

  const titleEl = document.getElementById('current-title');
  const btnNew  = document.getElementById('btn-new-folder');
  const btnSet  = document.getElementById('btn-settings');

  if (!current) {
    titleEl.textContent = 'ライブラリ';
    btnNew.hidden = true;
    btnSet.hidden = true;
    settingsOpen = false;
  } else {
    titleEl.textContent = current.displayName;
    const manage = canManage(current);
    const writable = permitted(current, 'WRITE');
    btnNew.hidden = !writable;
    document.getElementById('audio-upload').closest('label').hidden = !writable;
    document.getElementById('btn-new-tts').hidden = !writable;
    document.getElementById('btn-new-seq').hidden = !writable;
    btnSet.hidden = !manage;
  }
  document.getElementById('btn-settings').textContent = settingsOpen ? '✕ 閉じる' : '⚙ 設定';

  renderFolderGrid(current);
  renderSettings(current);
  renderAudioSection(current);
  renderTtsSection(current);
  renderSequenceSection(current);
}

function renderBreadcrumb() {
  const bc = document.getElementById('breadcrumb');
  bc.innerHTML = '';
  const addCrumb = (label, id) => {
    const a = document.createElement('span');
    a.className = 'crumb';
    a.textContent = label;
    a.addEventListener('click', () => navigate(id));
    bc.appendChild(a);
  };
  addCrumb('ライブラリ', null);
  if (currentId) {
    pathTo(currentId).forEach(f => {
      const sep = document.createElement('span');
      sep.className = 'crumb-sep';
      sep.textContent = '/';
      bc.appendChild(sep);
      addCrumb(f.displayName, f.id);
    });
  }
}

function renderFolderGrid(current) {
  const grid  = document.getElementById('folder-list');
  const empty = document.getElementById('folders-empty');
  grid.innerHTML = '';

  const children = current ? childrenOf(current.id) : topLevel();
  if (children.length === 0) {
    empty.hidden = false;
    return;
  }
  empty.hidden = true;

  children.forEach(folder => {
    const owner = folder.ownerUuid === me.uuid;
    const card = document.createElement('div');
    card.className = 'folder-card';
    card.innerHTML = `
      <div class="name">${esc(folder.displayName)}</div>
      <div class="id">${esc(owner ? '自分' : (folder.ownerName || ''))}</div>
      ${folder.parentId === null
        ? `<span class="badge ${owner ? 'badge-owner' : 'badge-allowed'}">${owner ? 'マイライブラリ' : '共有'}</span>`
        : ''}`;
    card.addEventListener('click', () => navigate(folder.id));
    grid.appendChild(card);
  });
}

function renderSettings(current) {
  const panel = document.getElementById('settings-panel');
  if (!current || !settingsOpen || !canManage(current)) {
    panel.hidden = true;
    return;
  }
  panel.hidden = false;

  document.getElementById('input-display-name').value = current.displayName || '';

  // ルートは削除不可
  document.getElementById('input-display-name').closest('.card').hidden = !permitted(current, 'WRITE');
  document.getElementById('delete-card').hidden = current.root || !permitted(current, 'CONFIGURE');
  renderPermissions(current);

}

// ── audio ──────────────────────────────────────────────
function renderAudioSection(current) {
  const section = document.getElementById('audio-section');
  if (!current) { section.hidden = true; return; }
  section.hidden = false;
  loadAudio(current.id);
}

async function loadAudio(folderId) {
  const res = await api('GET', '/library/' + folderId + '/audio');
  if (!res || !res.ok) return;
  // ナビゲーションが変わっていたら破棄
  if (currentId !== folderId) return;
  renderAudioList(await res.json(), folderId);
}

function renderAudioList(entries, folderId) {
  const list  = document.getElementById('audio-list');
  const empty = document.getElementById('audio-empty');
  list.innerHTML = '';
  if (entries.length === 0) { empty.hidden = false; return; }
  empty.hidden = true;

  entries.forEach(e => {
    const row = document.createElement('div');
    row.className = 'audio-row';
    row.innerHTML = `
      <button class="btn-icon play" title="再生">▶</button>
      <div class="audio-info">
        <div class="audio-name">${esc(e.displayName)}</div>
        <div class="audio-meta">${fmtDuration(e.durationTicks)}</div>
      </div>
      <button class="btn-icon copy" title="ライブラリ参照をコピー">⧉</button>
      ${me.isOp ? '<button class="btn-icon assign" title="スピーカーに割り当て">📌</button>' : ''}
      <button class="btn-icon del" title="削除">✕</button>
      <audio preload="none" src="/api/library/${folderId}/audio/${e.id}/preview"></audio>`;

    const audio = row.querySelector('audio');
    const playBtn = row.querySelector('.play');
    playBtn.addEventListener('click', () => {
      if (audio.paused) {
        document.querySelectorAll('#audio-list audio').forEach(a => { if (a !== audio) { a.pause(); } });
        audio.play(); playBtn.textContent = '⏸';
      } else { audio.pause(); playBtn.textContent = '▶'; }
    });
    audio.addEventListener('ended', () => { playBtn.textContent = '▶'; });
    row.querySelector('.copy').addEventListener('click', () => copyText('lib:' + folderId + '/audio/' + e.id));
    if (me.isOp) row.querySelector('.assign').addEventListener('click', () => openAssignDialog('lib:' + folderId + '/audio/' + e.id, e.displayName));
    row.querySelector('.del').hidden = !permitted(folders.get(folderId), 'CONFIGURE');
    row.querySelector('.del').addEventListener('click', () => deleteAudio(folderId, e));
    list.appendChild(row);
  });
}

async function uploadAudio(file) {
  if (!currentId || !file) return;
  const status = document.getElementById('upload-status');
  status.hidden = false;
  status.textContent = `アップロード中: ${file.name} ...`;
  try {
    const res = await fetch('/api/library/' + currentId + '/audio', {
      method: 'POST',
      headers: { 'X-Filename': encodeURIComponent(file.name), 'X-ABS-CSRF': '1' },
      body: file
    });
    if (res.status === 401) { showError('セッションが切れています。/abs ui を再実行してください。'); return; }
    if (!res.ok) {
      const err = await res.json().catch(() => ({}));
      status.textContent = '失敗: ' + (err.error || res.status);
      return;
    }
    status.textContent = `完了: ${file.name}`;
    setTimeout(() => { status.hidden = true; }, 2500);
    loadAudio(currentId);
  } catch (e) {
    status.textContent = 'アップロードに失敗しました。';
  }
}

async function deleteAudio(folderId, entry) {
  if (!confirm(`「${entry.displayName}」を削除しますか？`)) return;
  const res = await api('DELETE', '/library/' + folderId + '/audio/' + entry.id);
  if (res && res.ok) loadAudio(folderId);
}

function fmtDuration(ticks) {
  const sec = Math.round((ticks || 0) / 20);
  const m = Math.floor(sec / 60), s = sec % 60;
  return `${m}:${String(s).padStart(2, '0')}`;
}
function copyText(text) {
  navigator.clipboard?.writeText(text);
}

// ── TTS ────────────────────────────────────────────────
let ttsMeta = null;            // { installed, available, engines:[...] }
let editingTtsEntry = null;   // 編集中の TtsEntry、null なら新規

function renderTtsSection(current) {
  const section = document.getElementById('tts-section');
  if (!current) { section.hidden = true; return; }
  section.hidden = false;
  loadTtsMeta();
  loadTts(current.id);
}

async function loadTtsMeta() {
  if (ttsMeta) { applyTtsMeta(); return; }
  const res = await api('GET', '/tts');
  if (!res || !res.ok) return;
  ttsMeta = await res.json();
  applyTtsMeta();
}
function applyTtsMeta() {
  const btn = document.getElementById('btn-new-tts');
  const note = document.getElementById('tts-unavailable');
  if (!ttsMeta.installed) {
    btn.disabled = true; note.hidden = false;
    note.textContent = 'TTS アドオンが導入されていません。';
  } else if (!ttsMeta.available) {
    btn.disabled = true; note.hidden = false;
    note.textContent = 'TTS エンジン（VOICEVOX）に接続できません。エンジンを起動してください。';
  } else {
    btn.disabled = false; note.hidden = true;
  }
}

async function loadTts(folderId) {
  const res = await api('GET', '/library/' + folderId + '/tts');
  if (!res || !res.ok) return;
  if (currentId !== folderId) return;
  renderTtsList(await res.json(), folderId);
}

function renderTtsList(entries, folderId) {
  const list  = document.getElementById('tts-list');
  const empty = document.getElementById('tts-empty');
  list.innerHTML = '';
  if (entries.length === 0) { empty.hidden = false; return; }
  empty.hidden = true;

  const writable = permitted(folders.get(folderId), 'WRITE');
  entries.forEach(e => {
    const row = document.createElement('div');
    row.className = 'audio-row';
    row.innerHTML = `
      <button class="btn-icon play" title="再生">▶</button>
      <div class="audio-info">
        <div class="audio-name">${esc(e.displayName)}</div>
        <div class="audio-meta">${esc(e.speakerName || e.speakerId)} ・ ${fmtDuration(e.durationTicks)}</div>
      </div>
      <button class="btn-icon copy" title="ライブラリ参照をコピー">⧉</button>
      ${me.isOp ? '<button class="btn-icon assign" title="スピーカーに割り当て">📌</button>' : ''}
      ${writable ? '<button class="btn-icon edit" title="編集・再合成">✎</button>' : ''}
      <button class="btn-icon del" title="削除">✕</button>
      <audio preload="none" src="/api/library/${folderId}/tts/${e.id}/preview"></audio>`;
    const audio = row.querySelector('audio');
    const playBtn = row.querySelector('.play');
    playBtn.addEventListener('click', () => {
      if (audio.paused) {
        document.querySelectorAll('#tts-list audio, #audio-list audio').forEach(a => { if (a !== audio) a.pause(); });
        audio.play(); playBtn.textContent = '⏸';
      } else { audio.pause(); playBtn.textContent = '▶'; }
    });
    audio.addEventListener('ended', () => { playBtn.textContent = '▶'; });
    row.querySelector('.copy').addEventListener('click', () => copyText('lib:' + folderId + '/tts/' + e.id));
    if (me.isOp) row.querySelector('.assign').addEventListener('click', () => openAssignDialog('lib:' + folderId + '/tts/' + e.id, e.displayName));
    if (writable) row.querySelector('.edit').addEventListener('click', () => openEditTtsDialog(e));
    row.querySelector('.del').hidden = !permitted(folders.get(folderId), 'CONFIGURE');
    row.querySelector('.del').addEventListener('click', () => deleteTts(folderId, e));
    list.appendChild(row);
  });
}

async function deleteTts(folderId, entry) {
  if (!confirm(`「${entry.displayName}」を削除しますか？`)) return;
  const res = await api('DELETE', '/library/' + folderId + '/tts/' + entry.id);
  if (res && res.ok) loadTts(folderId);
}

// ── TTS dialog ─────────────────────────────────────────
function openTtsDialog() {
  if (!currentId || !ttsMeta || !ttsMeta.available) return;
  editingTtsEntry = null;
  document.getElementById('tts-dialog-title').textContent = 'セリフを合成';
  document.getElementById('btn-tts-synth').textContent = '合成して保存';

  const engineSel = document.getElementById('tts-engine');
  engineSel.innerHTML = '';
  ttsMeta.engines.forEach(en => {
    const o = document.createElement('option');
    o.value = en.id; o.textContent = en.name;
    engineSel.appendChild(o);
  });
  document.getElementById('tts-text').value = '';
  document.getElementById('tts-name').value = '';
  document.getElementById('tts-error').hidden = true;
  populateEngine();
  document.getElementById('tts-overlay').hidden = false;
}

function openEditTtsDialog(entry) {
  if (!currentId || !ttsMeta || !ttsMeta.available) return;
  editingTtsEntry = entry;
  document.getElementById('tts-dialog-title').textContent = '再合成・編集';
  document.getElementById('btn-tts-synth').textContent = '再合成して保存';

  const engineSel = document.getElementById('tts-engine');
  engineSel.innerHTML = '';
  ttsMeta.engines.forEach(en => {
    const o = document.createElement('option');
    o.value = en.id; o.textContent = en.name;
    engineSel.appendChild(o);
  });
  engineSel.value = entry.engineId;
  populateEngine();

  // 話者をプリフィル
  const spSel = document.getElementById('tts-speaker');
  spSel.value = entry.speakerId;

  // テキスト・表示名をプリフィル
  document.getElementById('tts-text').value = entry.text || '';
  document.getElementById('tts-name').value = entry.displayName || '';
  document.getElementById('tts-error').hidden = true;

  // パラメータをプリフィル（保存済み値があればそちらを優先）
  prefillTtsParams(entry.params || {});
  document.getElementById('tts-overlay').hidden = false;
}

function prefillTtsParams(savedParams) {
  document.querySelectorAll('#tts-params input[type=range]').forEach(range => {
    const key = range.dataset.key;
    if (savedParams[key] !== undefined) {
      range.value = savedParams[key];
      const valEl = document.getElementById('pv-' + key);
      if (valEl) valEl.textContent = formatParamVal(key, parseFloat(savedParams[key]));
    }
  });
}

function closeTtsDialog() {
  document.getElementById('tts-overlay').hidden = true;
  editingTtsEntry = null;
}
function currentEngine() {
  const id = document.getElementById('tts-engine').value;
  return ttsMeta.engines.find(e => e.id === id);
}
function populateEngine() {
  const engine = currentEngine();
  if (!engine) return;
  // 話者
  const spSel = document.getElementById('tts-speaker');
  spSel.innerHTML = '';
  (engine.speakers || []).forEach(sp => {
    const o = document.createElement('option');
    o.value = sp.id; o.textContent = sp.name;
    spSel.appendChild(o);
  });
  // パラメータ
  const box = document.getElementById('tts-params');
  box.innerHTML = '';
  (engine.params || []).forEach(p => {
    const wrap = document.createElement('div');
    wrap.className = 'param-row';
    wrap.innerHTML = `
      <label>${esc(p.label)} <span class="param-val" id="pv-${p.key}">${formatParamVal(p.key, p.def)}</span></label>
      <input type="range" data-key="${p.key}" min="${p.min}" max="${p.max}" step="${p.step}" value="${p.def}">`;
    const range = wrap.querySelector('input');
    range.addEventListener('input', () => {
      document.getElementById('pv-' + p.key).textContent = formatParamVal(p.key, parseFloat(range.value));
    });
    box.appendChild(wrap);
  });
}
async function synthesizeTts() {
  const engine = currentEngine();
  const speakerSel = document.getElementById('tts-speaker');
  const text = document.getElementById('tts-text').value.trim();
  const errEl = document.getElementById('tts-error');
  if (!text) { ttsError('セリフを入力してください。'); return; }
  if (!speakerSel.value) { ttsError('話者を選択してください。'); return; }

  const params = {};
  document.querySelectorAll('#tts-params input[type=range]').forEach(r => {
    params[r.dataset.key] = parseFloat(r.value);
  });

  const payload = {
    engineId: engine.id,
    speakerId: speakerSel.value,
    speakerName: speakerSel.options[speakerSel.selectedIndex].text,
    text,
    displayName: document.getElementById('tts-name').value.trim(),
    params
  };

  const btn = document.getElementById('btn-tts-synth');
  const origLabel = btn.textContent;
  btn.disabled = true; btn.textContent = '合成中...';
  errEl.hidden = true;
  try {
    let res;
    if (editingTtsEntry) {
      res = await api('PATCH', '/library/' + currentId + '/tts/' + editingTtsEntry.id, payload);
    } else {
      res = await api('POST', '/library/' + currentId + '/tts', payload);
    }
    if (!res) return;
    if (!res.ok) {
      const e = await res.json().catch(() => ({}));
      ttsError(e.error || '合成に失敗しました。');
      return;
    }
    closeTtsDialog();
    loadTts(currentId);
  } finally {
    btn.disabled = false; btn.textContent = origLabel;
  }
}
function ttsError(msg) {
  const el = document.getElementById('tts-error');
  el.textContent = msg; el.hidden = false;
}

// ── navigation ─────────────────────────────────────────
function navigate(id) {
  currentId = id;
  settingsOpen = false;
  stopSeqPreview();
  render();
}

// ── actions ────────────────────────────────────────────
async function saveDisplayName() {
  const name = document.getElementById('input-display-name').value.trim();
  if (!name || !currentId) return;
  const res = await api('PATCH', '/library/' + currentId, { displayName: name, revision: folders.get(currentId).revision });
  if (res && res.ok) { folders.set(currentId, await res.json()); render(); }
}

function selectedPermissions(group) {
  return [...document.querySelectorAll('#permission-fields input[name=' + group + ']:checked')].map(el => el.value);
}

function renderPermissions(folder) {
  const card = document.getElementById('permission-card');
  card.hidden = !me.libraryAcl || !permitted(folder, 'CONFIGURE');
  if (card.hidden) return;
  const fields = document.getElementById('permission-fields');
  fields.replaceChildren();
  for (const group of ['organization', 'others']) {
    const row = document.createElement('fieldset');
    const legend = document.createElement('legend');
    legend.textContent = group === 'organization' ? 'Organization' : 'Others';
    row.append(legend);
    for (const permission of ['READ', 'WRITE', 'CONFIGURE']) {
      const label = document.createElement('label');
      const box = document.createElement('input');
      box.type = 'checkbox';
      box.name = group;
      box.value = permission;
      box.checked = folder[group].includes(permission);
      label.append(box, ' ' + permission + ' ');
      row.append(label);
    }
    fields.append(row);
  }
  fields.onchange = () => {
    const warning = document.getElementById('permission-warning');
    const wider = selectedPermissions('others').filter(p => !selectedPermissions('organization').includes(p));
    warning.hidden = !wider.length;
    warning.textContent = 'Others の方が広い権限を持ちます。脱退時に増える可能性があります。' + wider.join('、');
  };
  fields.onchange();
}

document.getElementById('save-permissions').addEventListener('click', async () => {
  const folder = folders.get(currentId);
  if (!permitted(folder, 'CONFIGURE')) return;
  const update = {revision: folder.revision, organization: selectedPermissions('organization'),
    others: selectedPermissions('others')};
  if (update.others.includes('CONFIGURE') && !folder.others.includes('CONFIGURE')) {
    if (!confirm('Others に CONFIGURE を付与すると、削除や権限変更が可能になります。続行しますか？')) return;
    update.confirmOthersConfigure = true;
  }
  const next = update[folder.accessClass.toLowerCase()];
  const loss = next && folder.permissions.filter(p => !next.includes(p));
  if (loss?.length) {
    if (!confirm('自分が次の権限を失います。' + loss.join('、') + '。続行しますか？')) return;
    update.confirmSelfLoss = true;
  }
  const response = await api('PATCH', '/library/' + folder.id + '/permissions', update);
  if (!response?.ok) alert('保存できません。最新の権限と更新状態を確認してください。');
  await reload();
});

async function deleteFolder() {
  const cur = folders.get(currentId);
  if (!cur) return;
  if (!confirm(`空のフォルダー「${cur.displayName}」を削除しますか？ 子や音源がある場合は削除できません。`)) return;
  const res = await api('DELETE', '/library/' + currentId, { revision: cur.revision });
  if (res && !res.ok) alert('削除できません。内容・権限・更新状態を確認してください。');
  if (res && res.ok) {
    const parent = cur.parentId;
    currentId = folders.has(parent) ? parent : null;
    settingsOpen = false;
    await reload();
  }
}

// ── new folder dialog ──────────────────────────────────
function openDialog() {
  if (!currentId) return;   // トップでは作成しない（ルートは自動）
  document.getElementById('new-folder-name').value = '';
  document.getElementById('dialog-error').hidden = true;
  document.getElementById('dialog-overlay').hidden = false;
  document.getElementById('new-folder-name').focus();
}
function closeDialog() {
  document.getElementById('dialog-overlay').hidden = true;
}
async function createFolder() {
  const name = document.getElementById('new-folder-name').value.trim();
  if (!name) { showDialogError('表示名を入力してください。'); return; }
  const res = await api('POST', '/library', { parentId: currentId, displayName: name });
  if (!res) return;
  if (!res.ok) { showDialogError('作成に失敗しました。'); return; }
  closeDialog();
  await reload();
}
function showDialogError(msg) {
  const el = document.getElementById('dialog-error');
  el.textContent = msg;
  el.hidden = false;
}

// ── utils ──────────────────────────────────────────────
function formatParamVal(key, val) {
  if (key === 'pauseLength' && val < 0) return '自動';
  return String(val);
}
function esc(str) {
  return String(str).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');
}
function showError(msg) {
  document.body.innerHTML = `<p style="color:var(--danger);padding:32px">${esc(msg)}</p>`;
}

// ── Dynamic Speech admin ───────────────────────────────
let speechCatalogSnapshot = null;
let pronunciationSnapshot = null;
let editingPronunciation = null;
let editingPronunciationScope = null;
let speechAdminOpen = false;
let speechAccess = null;
let activeSpeechScope = null;
let speechState = 'closed'; // closed | refreshing | loading | ready | failed
let speechLoadSequence = 0;
let speechAbortController = null;
const speechRequestControllers = new Set();
let speechPreview = null;
let speechPreviewRequest = null;
let pronunciationDialogToken = 0;
let pronunciationDialogSavingToken = null;

function makeElement(tag, className, text) {
  const element = document.createElement(tag);
  if (className) element.className = className;
  if (text !== undefined) element.textContent = text;
  return element;
}

function currentScopeInfo() {
  return speechAccess?.scopes?.find(scope => scope.scope === activeSpeechScope) || null;
}

function scopeSemanticPrefix(scope) {
  return scope === 'public' ? 'public:' : scope + ':';
}

function responseHasRevision(snapshot) {
  return snapshot != null && Object.prototype.hasOwnProperty.call(snapshot, 'revision');
}

function setSpeechAdminError(message) {
  const element = document.getElementById('speech-admin-error');
  if (!element) return;
  element.textContent = message;
  element.hidden = !message;
}

function setPronunciationError(message) {
  const element = document.getElementById('pronunciation-error');
  if (!element) return;
  element.textContent = message;
  element.hidden = !message;
}

function abortAllSpeechRequests() {
  if (speechAbortController) {
    const controller = speechAbortController;
    speechAbortController = null;
    try { controller.abort(); } catch (_) { /* ignore */ }
  }
  if (speechPreviewRequest) {
    const request = speechPreviewRequest;
    speechPreviewRequest = null;
    try { request.controller.abort(); } catch (_) { /* ignore */ }
  }
  const controllers = [...speechRequestControllers];
  speechRequestControllers.clear();
  controllers.forEach(controller => {
    try { controller.abort(); } catch (_) { /* ignore */ }
  });
}

async function speechFetch(method, path, body, controller) {
  if (controller) {
    try {
      return await api(method, path, body, controller.signal);
    } catch (error) {
      if (error.name === 'AbortError') return null;
      throw error;
    }
  }
  const active = new AbortController();
  speechRequestControllers.add(active);
  try {
    return await api(method, path, body, active.signal);
  } catch (error) {
    if (error.name === 'AbortError') return null;
    throw error;
  } finally {
    speechRequestControllers.delete(active);
  }
}

function invalidateSpeechSession() {
  speechLoadSequence++;
  pronunciationDialogToken++;
  pronunciationDialogSavingToken = null;
  speechAdminOpen = false;
  speechState = 'closed';
  speechAccess = null;
  speechCatalogSnapshot = null;
  pronunciationSnapshot = null;
  activeSpeechScope = null;
  editingPronunciation = null;
  editingPronunciationScope = null;
  abortAllSpeechRequests();
  releaseSpeechPreviewAudio();
  speechPreviewRequest = null;
  const select = document.getElementById('speech-scope');
  if (select) { select.replaceChildren(); select.disabled = true; }
  const note = document.getElementById('speech-scope-note');
  if (note) { note.hidden = true; note.textContent = ''; }
  const catalogList = document.getElementById('speech-catalog-list');
  if (catalogList) catalogList.replaceChildren();
  const pronunciationList = document.getElementById('pronunciation-list');
  if (pronunciationList) pronunciationList.replaceChildren();
  const catalogEmpty = document.getElementById('speech-catalog-empty');
  if (catalogEmpty) catalogEmpty.hidden = true;
  const pronunciationEmpty = document.getElementById('pronunciation-empty');
  if (pronunciationEmpty) pronunciationEmpty.hidden = true;
  const catalogRevision = document.getElementById('speech-catalog-revision');
  if (catalogRevision) catalogRevision.textContent = '';
  const pronunciationRevision = document.getElementById('pronunciation-revision');
  if (pronunciationRevision) pronunciationRevision.textContent = '';
  updateSpeechPreviewButtons();
}

function clearSpeechScopeSelector() {
  const select = document.getElementById('speech-scope');
  if (!select) return;
  select.replaceChildren();
  select.disabled = true;
}

function updateSpeechControls() {
  const open = speechAdminOpen;
  const ready = open && speechState === 'ready';
  const scopeSelect = document.getElementById('speech-scope');
  if (scopeSelect) {
    const canChooseScope = open
      && (speechState === 'ready' || speechState === 'loading')
      && Array.isArray(speechAccess?.scopes)
      && speechAccess.scopes.length > 0;
    scopeSelect.disabled = !canChooseScope;
  }
  for (const id of ['speech-catalog-status-filter', 'speech-pronunciation-status-filter',
    'speech-search-query', 'btn-speech-search']) {
    const element = document.getElementById(id);
    if (element) element.disabled = !ready;
  }
  const refresh = document.getElementById('btn-speech-admin-refresh');
  if (refresh) refresh.disabled = !open;
  const newButton = document.getElementById('btn-new-pronunciation');
  if (newButton) {
    const writable = ready && currentScopeInfo()?.canEditPronunciations === true;
    newButton.hidden = !writable;
    newButton.disabled = !writable;
  }
  updateSpeechPreviewButtons();
}

function showSpeechLoading() {
  const catalogRevision = document.getElementById('speech-catalog-revision');
  if (catalogRevision) catalogRevision.textContent = '';
  const pronunciationRevision = document.getElementById('pronunciation-revision');
  if (pronunciationRevision) pronunciationRevision.textContent = '';
  const catalogList = document.getElementById('speech-catalog-list');
  if (catalogList) catalogList.replaceChildren(makeElement('p', 'hint', '読み込み中...'));
  const pronunciationList = document.getElementById('pronunciation-list');
  if (pronunciationList) pronunciationList.replaceChildren(makeElement('p', 'hint', '読み込み中...'));
  const catalogEmpty = document.getElementById('speech-catalog-empty');
  if (catalogEmpty) catalogEmpty.hidden = true;
  const pronunciationEmpty = document.getElementById('pronunciation-empty');
  if (pronunciationEmpty) pronunciationEmpty.hidden = true;
}

function showSpeechUnavailable(message) {
  const catalogRevision = document.getElementById('speech-catalog-revision');
  if (catalogRevision) catalogRevision.textContent = '';
  const pronunciationRevision = document.getElementById('pronunciation-revision');
  if (pronunciationRevision) pronunciationRevision.textContent = '';
  const catalogList = document.getElementById('speech-catalog-list');
  if (catalogList) catalogList.replaceChildren(makeElement('p', 'hint', message));
  const pronunciationList = document.getElementById('pronunciation-list');
  if (pronunciationList) pronunciationList.replaceChildren(makeElement('p', 'hint', message));
  const catalogEmpty = document.getElementById('speech-catalog-empty');
  if (catalogEmpty) catalogEmpty.hidden = true;
  const pronunciationEmpty = document.getElementById('pronunciation-empty');
  if (pronunciationEmpty) pronunciationEmpty.hidden = true;
}

async function openSpeechAdmin() {
  document.getElementById('speech-admin-overlay').hidden = false;
  speechAdminOpen = true;
  await refreshSpeechAdmin();
}

function closeSpeechAdmin() {
  speechAdminOpen = false;
  speechState = 'closed';
  speechLoadSequence++;
  abortAllSpeechRequests();
  stopSpeechPreview();
  closePronunciationDialog();
  const overlay = document.getElementById('speech-admin-overlay');
  if (overlay) overlay.hidden = true;
  speechCatalogSnapshot = null;
  pronunciationSnapshot = null;
  speechAccess = null;
  activeSpeechScope = null;
  const catalogList = document.getElementById('speech-catalog-list');
  if (catalogList) catalogList.replaceChildren();
  const pronunciationList = document.getElementById('pronunciation-list');
  if (pronunciationList) pronunciationList.replaceChildren();
  const catalogEmpty = document.getElementById('speech-catalog-empty');
  if (catalogEmpty) catalogEmpty.hidden = true;
  const pronunciationEmpty = document.getElementById('pronunciation-empty');
  if (pronunciationEmpty) pronunciationEmpty.hidden = true;
  const catalogRevision = document.getElementById('speech-catalog-revision');
  if (catalogRevision) catalogRevision.textContent = '';
  const pronunciationRevision = document.getElementById('pronunciation-revision');
  if (pronunciationRevision) pronunciationRevision.textContent = '';
  clearSpeechScopeSelector();
  renderSpeechScopeNote();
  updateSpeechControls();
  syncPronunciationDialogAvailability();
}

function applySpeechData(access, scope, catalogData, pronunciationData) {
  speechAccess = access;
  activeSpeechScope = scope;
  speechCatalogSnapshot = catalogData;
  pronunciationSnapshot = pronunciationData;
  speechState = 'ready';
  renderSpeechScopeSelector(Array.isArray(access.scopes) ? access.scopes : []);
  renderSpeechScopeNote();
  renderSpeechCatalog();
  renderPronunciations();
  updateSpeechControls();
  syncPronunciationDialogAvailability();
}

function failSpeechState(message) {
  speechState = 'failed';
  speechAccess = null;
  speechCatalogSnapshot = null;
  pronunciationSnapshot = null;
  activeSpeechScope = null;
  clearSpeechScopeSelector();
  renderSpeechScopeNote();
  showSpeechUnavailable('取得できませんでした。');
  updateSpeechControls();
  syncPronunciationDialogAvailability();
  setSpeechAdminError(message);
}

async function refreshSpeechAdmin(options = {}) {
  if (!speechAdminOpen) return false;
  const preferredScope = Object.prototype.hasOwnProperty.call(options, 'preferredScope')
    ? options.preferredScope : activeSpeechScope;
  const seq = ++speechLoadSequence;
  abortAllSpeechRequests();
  stopSpeechPreview();
  speechState = 'refreshing';
  speechAccess = null;
  speechCatalogSnapshot = null;
  pronunciationSnapshot = null;
  activeSpeechScope = null;
  clearSpeechScopeSelector();
  renderSpeechScopeNote();
  showSpeechLoading();
  updateSpeechControls();
  syncPronunciationDialogAvailability();
  if (!options.preserveError) setSpeechAdminError('');
  const controller = new AbortController();
  speechAbortController = controller;
  let accessRes;
  try {
    accessRes = await speechFetch('GET', '/speech/access', undefined, controller);
  } catch (_) {
    if (seq === speechLoadSequence && speechAdminOpen) failSpeechState('権限情報を取得できませんでした。');
    return false;
  }
  if (speechAbortController === controller) speechAbortController = null;
  if (seq !== speechLoadSequence || !speechAdminOpen) return false;
  if (!accessRes) return false;
  if (!accessRes.ok) {
    failSpeechState(await responseError(accessRes, '権限情報を取得できませんでした。'));
    return false;
  }
  let access;
  try {
    access = await accessRes.json();
  } catch (_) {
    failSpeechState('権限情報を取得できませんでした。');
    return false;
  }
  if (seq !== speechLoadSequence || !speechAdminOpen) return false;
  const scopes = Array.isArray(access.scopes) ? access.scopes : [];
  const nextScope = scopes.some(scope => scope.scope === preferredScope)
    ? preferredScope : (scopes.length > 0 ? scopes[0].scope : null);
  if (!nextScope) {
    applySpeechData(access, null, { entries: [] }, { entries: [] });
    return true;
  }
  const query = document.getElementById('speech-search-query')?.value.trim() || '';
  const params = new URLSearchParams();
  params.set('scope', nextScope);
  if (query) params.set('q', query);
  const nextController = new AbortController();
  speechAbortController = nextController;
  let catalogRes;
  let pronunciationRes;
  try {
    [catalogRes, pronunciationRes] = await Promise.all([
      speechFetch('GET', '/speech/catalog?' + params.toString(), undefined, nextController),
      speechFetch('GET', '/speech/pronunciations?' + params.toString(), undefined, nextController)
    ]);
  } catch (_) {
    if (speechAbortController === nextController) speechAbortController = null;
    if (seq === speechLoadSequence && speechAdminOpen) failSpeechState('音声管理データを取得できませんでした。');
    return false;
  }
  if (speechAbortController === nextController) speechAbortController = null;
  if (seq !== speechLoadSequence || !speechAdminOpen) return false;
  if (!catalogRes || !pronunciationRes) return false;
  if (!catalogRes.ok || !pronunciationRes.ok) {
    const failed = !catalogRes.ok ? catalogRes : pronunciationRes;
    failSpeechState(await responseError(failed, '音声管理データを取得できませんでした。'));
    return false;
  }
  let catalogData;
  let pronunciationData;
  try {
    [catalogData, pronunciationData] = await Promise.all([
      catalogRes.json(), pronunciationRes.json()
    ]);
  } catch (_) {
    failSpeechState('音声管理データを取得できませんでした。');
    return false;
  }
  if (seq !== speechLoadSequence || !speechAdminOpen) return false;
  applySpeechData(access, nextScope, catalogData, pronunciationData);
  return true;
}

function renderSpeechScopeSelector(scopes) {
  const select = document.getElementById('speech-scope');
  if (!select) return;
  select.replaceChildren();
  scopes.forEach(scope => {
    const option = document.createElement('option');
    option.value = scope.scope;
    option.textContent = `${scope.label} (${scope.scope})`
      + (scope.status === 'ARCHIVED' ? ' [ARCHIVED]' : '');
    select.appendChild(option);
  });
  select.value = activeSpeechScope ?? '';
  select.disabled = scopes.length === 0;
}

function renderSpeechScopeNote() {
  const note = document.getElementById('speech-scope-note');
  if (!note) return;
  const info = speechState === 'ready' && speechAdminOpen ? currentScopeInfo() : null;
  if (!info) {
    note.hidden = true;
    note.textContent = '';
    return;
  }
  let text = `Scope: ${info.scope}`;
  if (info.status === 'ARCHIVED') {
    text += ' ・ アーカイブ済みのため承認済み項目の閲覧のみ可能です。';
  } else if (!info.canEditPronunciations && !info.canReviewPronunciations && !info.canReviewCatalog) {
    text += ' ・ 承認済み項目の閲覧のみ可能です。';
  }
  note.textContent = text;
  note.hidden = false;
}

async function loadSpeechScope(seq, scope, access) {
  if (!speechAdminOpen || seq !== speechLoadSequence || scope !== activeSpeechScope) return false;
  const query = document.getElementById('speech-search-query')?.value.trim() || '';
  const params = new URLSearchParams();
  params.set('scope', scope);
  if (query) params.set('q', query);
  const controller = new AbortController();
  speechAbortController = controller;
  let catalogRes;
  let pronunciationRes;
  try {
    [catalogRes, pronunciationRes] = await Promise.all([
      speechFetch('GET', '/speech/catalog?' + params.toString(), undefined, controller),
      speechFetch('GET', '/speech/pronunciations?' + params.toString(), undefined, controller)
    ]);
  } catch (_) {
    if (speechAbortController === controller) speechAbortController = null;
    if (seq === speechLoadSequence && speechAdminOpen) failSpeechState('音声管理データを取得できませんでした。');
    return false;
  }
  if (speechAbortController === controller) speechAbortController = null;
  if (seq !== speechLoadSequence || !speechAdminOpen || scope !== activeSpeechScope) return false;
  if (!catalogRes || !pronunciationRes) return false;
  if (!catalogRes.ok || !pronunciationRes.ok) {
    const failed = !catalogRes.ok ? catalogRes : pronunciationRes;
    failSpeechState(await responseError(failed, '音声管理データを取得できませんでした。'));
    return false;
  }
  let catalogData;
  let pronunciationData;
  try {
    [catalogData, pronunciationData] = await Promise.all([
      catalogRes.json(), pronunciationRes.json()
    ]);
  } catch (_) {
    failSpeechState('音声管理データを取得できませんでした。');
    return false;
  }
  if (seq !== speechLoadSequence || !speechAdminOpen || scope !== activeSpeechScope) return false;
  applySpeechData(access, scope, catalogData, pronunciationData);
  return true;
}

async function selectSpeechScope(scope) {
  if (!speechAdminOpen || !scope || scope === activeSpeechScope) return;
  if (!speechAccess || !Array.isArray(speechAccess.scopes)
      || !speechAccess.scopes.some(item => item.scope === scope)) return;
  if (speechState !== 'ready' && speechState !== 'loading') return;
  const access = speechAccess;
  activeSpeechScope = scope;
  const seq = ++speechLoadSequence;
  abortAllSpeechRequests();
  stopSpeechPreview();
  speechState = 'loading';
  speechCatalogSnapshot = null;
  pronunciationSnapshot = null;
  setSpeechAdminError('');
  renderSpeechScopeNote();
  showSpeechLoading();
  updateSpeechControls();
  syncPronunciationDialogAvailability();
  await loadSpeechScope(seq, scope, access);
}

async function reloadCurrentSpeechScope() {
  if (!speechAdminOpen || !activeSpeechScope || !speechAccess) return false;
  const scope = activeSpeechScope;
  const access = speechAccess;
  const seq = ++speechLoadSequence;
  abortAllSpeechRequests();
  stopSpeechPreview();
  speechState = 'loading';
  speechCatalogSnapshot = null;
  pronunciationSnapshot = null;
  setSpeechAdminError('');
  renderSpeechScopeNote();
  showSpeechLoading();
  updateSpeechControls();
  syncPronunciationDialogAvailability();
  return loadSpeechScope(seq, scope, access);
}

async function accessChangeMessage(response, fallback) {
  if (response.status === 403) return fallback || '操作する権限がありません。';
  if (response.status === 404) return '対象を参照できなくなりました。';
  return responseError(response, fallback);
}

async function refreshAfterAccessChange(message, options = {}) {
  const preferredScope = Object.prototype.hasOwnProperty.call(options, 'preferredScope')
    ? options.preferredScope : activeSpeechScope;
  const base = message || '操作できませんでした。';
  const ok = await refreshSpeechAdmin({ preferredScope });
  if (!speechAdminOpen) return;
  const text = ok
    ? `${base} 権限と表示内容を再確認しました。`
    : `${base} 権限と表示内容を再取得できませんでした。`;
  if (typeof options.onError === 'function') options.onError(text);
  else setSpeechAdminError(text);
}

function renderSpeechCatalog() {
  if (!speechAdminOpen || speechState !== 'ready') return;
  const list = document.getElementById('speech-catalog-list');
  if (!list) return;
  const allEntries = speechCatalogSnapshot?.entries || [];
  const statusFilter = document.getElementById('speech-catalog-status-filter')?.value || 'ALL';
  const entries = statusFilter === 'ALL'
    ? allEntries
    : allEntries.filter(entry => entry.status === statusFilter);
  list.replaceChildren();
  const empty = document.getElementById('speech-catalog-empty');
  if (empty) {
    empty.hidden = entries.length !== 0;
    empty.textContent = allEntries.length > 0
      ? '条件に一致するCatalog項目がありません。'
      : 'Catalog項目がありません。';
  }
  const revision = document.getElementById('speech-catalog-revision');
  if (revision) {
    revision.textContent = responseHasRevision(speechCatalogSnapshot)
      ? `Snapshot revision ${speechCatalogSnapshot.revision}` : '';
  }
  entries.forEach(entry => {
    const row = document.createElement('div');
    row.className = 'audio-row admin-row';
    row.dataset.keyId = entry.keyId;
    row.dataset.semanticId = entry.semanticId;
    const info = document.createElement('div');
    info.className = 'audio-info';
    const name = makeElement('div', 'audio-name', entry.semanticId);
    const meta = makeElement('div', 'audio-meta',
      `${entry.locale} / ${entry.voiceProfile} / ${entry.granularity}`);
    const versions = makeElement('div', 'audio-meta speech-meta-strong',
      `発音版 r${entry.pronunciationRevision} / 合成プロファイル版 r${entry.synthesisProfileRevision}`);
    const status = makeElement('div',
      `audio-meta status-${entry.status.toLowerCase().replaceAll('_', '-')}`,
      `${entry.status} · ${entry.origin} · ${entry.keyId}`);
    info.append(name, meta, versions, status);

    const details = document.createElement('details');
    details.className = 'speech-details';
    details.append(makeElement('summary', '', '詳細・来歴'));
    const detailGrid = makeElement('div', 'speech-detail-grid');
    const detailLines = [
      `Semantic ID: ${entry.semanticId}`,
      `Key ID: ${entry.keyId}`,
      `Content Hash: ${entry.contentHash}`,
      `Asset ID: ${entry.absAudioAssetId}`,
      `Created At: ${entry.createdAt}`,
      `Origin: ${entry.origin} / Manual: ${entry.manualProductionStatus || '-'}`
    ];
    if (entry.generation) detailLines.push(`Generation: ${entry.generation}`);
    if (entry.reviewProvenance) {
      const provenance = entry.reviewProvenance;
      detailLines.push(`Review: ${provenance.reviewerType} / ${provenance.scope} / ${provenance.reviewedAt}`
        + (provenance.reason ? ` / ${provenance.reason}` : ''));
    }
    detailLines.push(`Metadata: ${JSON.stringify(entry.metadata || {})}`);
    detailLines.forEach(line => detailGrid.append(makeElement('div', '', line)));
    const historySlot = makeElement('div', 'speech-history');
    historySlot.hidden = true;
    details.append(detailGrid, historySlot);
    info.append(details);

    const actions = makeElement('div', 'speech-actions-stack');
    if (entry.canPreview) {
      const preview = makeElement('button', 'btn btn-ghost btn-sm speech-preview-btn', '▶ 試聴');
      preview.dataset.keyId = entry.keyId;
      preview.addEventListener('click', () => toggleSpeechPreview(entry.keyId, activeSpeechScope));
      actions.append(preview);
    }
    if (entry.canReview) {
      const reason = document.createElement('input');
      reason.className = 'input input-sm speech-review-reason';
      reason.type = 'text';
      reason.placeholder = '審査理由（任意）';
      const reviewButtons = makeElement('div', 'admin-item-actions');
      const approve = makeElement('button', 'btn btn-sm btn-primary', '承認');
      approve.dataset.speechAction = 'catalog-approve';
      approve.addEventListener('click', () => reviewCatalogEntry(entry, activeSpeechScope, 'APPROVED', reason.value));
      const reject = makeElement('button', 'btn btn-sm btn-danger', '却下');
      reject.dataset.speechAction = 'catalog-reject';
      reject.addEventListener('click', () => reviewCatalogEntry(entry, activeSpeechScope, 'REJECTED', reason.value));
      reviewButtons.append(approve, reject);
      actions.append(reason, reviewButtons);
    }
    if (entry.canViewHistory) {
      const history = makeElement('button', 'btn btn-ghost btn-sm speech-history-btn', '履歴');
      history.dataset.keyId = entry.keyId;
      history.addEventListener('click', () => toggleCatalogHistory(entry, activeSpeechScope, historySlot, history));
      actions.append(history);
    }
    row.append(info, actions);
    list.append(row);
  });
  updateSpeechPreviewButtons();
}

async function reviewCatalogEntry(entry, scope, status, reason) {
  if (!entry.generation) {
    setSpeechAdminError('審査に必要な世代情報がありません。更新して最新の情報を確認してください。');
    return;
  }
  if (!speechAdminOpen || speechState !== 'ready' || activeSpeechScope !== scope) return;
  const seq = speechLoadSequence;
  const body = { status, expectedGeneration: entry.generation };
  const trimmed = (reason || '').trim();
  if (trimmed) body.reason = trimmed;
  let res;
  try {
    res = await speechFetch('PATCH',
      `/speech/catalog/${entry.keyId}?scope=${encodeURIComponent(scope)}`, body);
  } catch (_) {
    if (speechAdminOpen && seq === speechLoadSequence) setSpeechAdminError('Catalog状態を更新できませんでした。');
    return;
  }
  if (!res) return;
  if (!speechAdminOpen || activeSpeechScope !== scope || seq !== speechLoadSequence || speechState !== 'ready') return;
  if (res.status === 409) {
    setSpeechAdminError('対象が変更されました。最新の情報を確認してから再試行してください。');
    return;
  }
  if (res.status === 403 || res.status === 404) {
    await refreshAfterAccessChange(await accessChangeMessage(res, 'Catalogを審査する権限がありません。'),
      { preferredScope: scope });
    return;
  }
  if (!res.ok) {
    setSpeechAdminError(await responseError(res, 'Catalog状態を更新できませんでした。'));
    return;
  }
  await reloadCurrentSpeechScope();
}

function renderPronunciations() {
  if (!speechAdminOpen || speechState !== 'ready') return;
  const list = document.getElementById('pronunciation-list');
  if (!list) return;
  const allEntries = pronunciationSnapshot?.entries || [];
  const statusFilter = document.getElementById('speech-pronunciation-status-filter')?.value || 'ALL';
  const entries = statusFilter === 'ALL'
    ? allEntries
    : allEntries.filter(entry => entry.reviewStatus === statusFilter);
  list.replaceChildren();
  const empty = document.getElementById('pronunciation-empty');
  if (empty) {
    empty.hidden = entries.length !== 0;
    empty.textContent = allEntries.length > 0
      ? '条件に一致する発音エントリがありません。'
      : '発音エントリがありません。';
  }
  const revision = document.getElementById('pronunciation-revision');
  if (revision) {
    revision.textContent = responseHasRevision(pronunciationSnapshot)
      ? `Snapshot revision ${pronunciationSnapshot.revision}` : '';
  }
  entries.forEach(entry => {
    const row = document.createElement('div');
    row.className = 'audio-row admin-row';
    row.dataset.semanticId = entry.semanticId;
    row.dataset.locale = entry.locale;
    const info = document.createElement('div');
    info.className = 'audio-info';
    const name = makeElement('div', 'audio-name',
      `${entry.displayText} → ${entry.reading || '（Provider既定）'}`);
    const meta = makeElement('div', 'audio-meta',
      `${entry.semanticId} / ${entry.locale} / ${entry.strategy} / revision ${entry.revision}`);
    const status = makeElement('div',
      `audio-meta status-${entry.reviewStatus.toLowerCase().replaceAll('_', '-')}`,
      entry.reviewStatus);
    info.append(name, meta, status);

    const details = document.createElement('details');
    details.className = 'speech-details';
    details.append(makeElement('summary', '', '詳細・来歴'));
    const detailGrid = makeElement('div', 'speech-detail-grid');
    const detailLines = [
      `Display Text: ${entry.displayText}`,
      `Reading: ${entry.reading || '-'}`,
      `Provider Notation: ${entry.providerNotation || '-'}`,
      `Provider Overrides: ${JSON.stringify(entry.providerOverrides || {})}`,
      `Revision: ${entry.revision}`
    ];
    if (entry.reviewProvenance) {
      const provenance = entry.reviewProvenance;
      detailLines.push(`Review: ${provenance.reviewerType} / ${provenance.scope} / ${provenance.reviewedAt}`
        + (provenance.reason ? ` / ${provenance.reason}` : ''));
    }
    detailLines.forEach(line => detailGrid.append(makeElement('div', '', line)));
    const historySlot = makeElement('div', 'speech-history');
    historySlot.hidden = true;
    details.append(detailGrid, historySlot);
    info.append(details);

    const actions = makeElement('div', 'speech-actions-stack');
    if (entry.canEdit) {
      const edit = makeElement('button', 'btn btn-ghost btn-sm pronunciation-edit-btn', '編集');
      edit.addEventListener('click', () => openPronunciationDialog(entry));
      actions.append(edit);
    }
    if (entry.canSubmit) {
      const submit = makeElement('button', 'btn btn-ghost btn-sm pronunciation-submit-btn', '提出');
      submit.addEventListener('click', () => submitPronunciationEntry(entry, activeSpeechScope));
      actions.append(submit);
    }
    if (entry.canReview) {
      const reason = document.createElement('input');
      reason.className = 'input input-sm speech-review-reason';
      reason.type = 'text';
      reason.placeholder = '審査理由（任意）';
      const reviewButtons = makeElement('div', 'admin-item-actions');
      const approve = makeElement('button', 'btn btn-sm btn-primary', '承認');
      approve.dataset.speechAction = 'pronunciation-approve';
      approve.addEventListener('click', () => reviewPronunciationEntry(entry, activeSpeechScope, 'APPROVE', reason.value));
      const reject = makeElement('button', 'btn btn-sm btn-danger', '却下');
      reject.dataset.speechAction = 'pronunciation-reject';
      reject.addEventListener('click', () => reviewPronunciationEntry(entry, activeSpeechScope, 'REJECT', reason.value));
      reviewButtons.append(approve, reject);
      actions.append(reason, reviewButtons);
    }
    if (entry.canViewHistory) {
      const history = makeElement('button', 'btn btn-ghost btn-sm speech-history-btn', '履歴');
      history.addEventListener('click', () => togglePronunciationHistory(entry, activeSpeechScope, historySlot, history));
      actions.append(history);
    }
    row.append(info, actions);
    list.append(row);
  });
}

async function submitPronunciationEntry(entry, scope) {
  if (!speechAdminOpen || speechState !== 'ready' || activeSpeechScope !== scope) return;
  const seq = speechLoadSequence;
  let res;
  try {
    res = await speechFetch('POST',
      `/speech/pronunciations/submit?scope=${encodeURIComponent(scope)}`,
      { semanticId: entry.semanticId, locale: entry.locale,
        expectedRevision: entry.revision, scope });
  } catch (_) {
    if (speechAdminOpen && seq === speechLoadSequence) setSpeechAdminError('発音エントリを提出できませんでした。');
    return;
  }
  if (!res) return;
  if (!speechAdminOpen || activeSpeechScope !== scope || seq !== speechLoadSequence || speechState !== 'ready') return;
  if (res.status === 409) {
    setSpeechAdminError('対象が変更されました。最新の情報を確認してから再試行してください。');
    return;
  }
  if (res.status === 403 || res.status === 404) {
    await refreshAfterAccessChange(await accessChangeMessage(res, '発音エントリを提出する権限がありません。'),
      { preferredScope: scope });
    return;
  }
  if (!res.ok) {
    setSpeechAdminError(await responseError(res, '発音エントリを提出できませんでした。'));
    return;
  }
  await reloadCurrentSpeechScope();
}

async function reviewPronunciationEntry(entry, scope, action, reason) {
  if (!speechAdminOpen || speechState !== 'ready' || activeSpeechScope !== scope) return;
  const seq = speechLoadSequence;
  const body = {
    semanticId: entry.semanticId, locale: entry.locale,
    action, expectedRevision: entry.revision, scope
  };
  const trimmed = (reason || '').trim();
  if (trimmed) body.reason = trimmed;
  let res;
  try {
    res = await speechFetch('POST',
      `/speech/pronunciations/review?scope=${encodeURIComponent(scope)}`, body);
  } catch (_) {
    if (speechAdminOpen && seq === speechLoadSequence) setSpeechAdminError('発音エントリを審査できませんでした。');
    return;
  }
  if (!res) return;
  if (!speechAdminOpen || activeSpeechScope !== scope || seq !== speechLoadSequence || speechState !== 'ready') return;
  if (res.status === 409) {
    setSpeechAdminError('対象が変更されました。最新の情報を確認してから再試行してください。');
    return;
  }
  if (res.status === 403 || res.status === 404) {
    await refreshAfterAccessChange(await accessChangeMessage(res, '発音エントリを審査する権限がありません。'),
      { preferredScope: scope });
    return;
  }
  if (!res.ok) {
    setSpeechAdminError(await responseError(res, '発音エントリを審査できませんでした。'));
    return;
  }
  await reloadCurrentSpeechScope();
}

function canSavePronunciationDialog() {
  if (!speechAdminOpen || speechState !== 'ready' || !editingPronunciationScope) return false;
  if (editingPronunciation) {
    const current = (pronunciationSnapshot?.entries || []).find(entry =>
      entry.semanticId === editingPronunciation.semanticId
      && entry.locale === editingPronunciation.locale);
    return current?.canEdit === true;
  }
  return editingPronunciationScope === activeSpeechScope
    && currentScopeInfo()?.canEditPronunciations === true;
}

function syncPronunciationDialogAvailability() {
  const overlay = document.getElementById('pronunciation-overlay');
  if (!overlay || overlay.hidden) return;
  const save = document.getElementById('btn-pronunciation-save');
  if (!save) return;
  const busy = pronunciationDialogSavingToken === pronunciationDialogToken;
  save.disabled = busy || !canSavePronunciationDialog();
}

function openPronunciationDialog(entry) {
  if (!speechAdminOpen || speechState !== 'ready' || !activeSpeechScope) return;
  if (!entry && currentScopeInfo()?.canEditPronunciations !== true) return;
  pronunciationDialogToken++;
  editingPronunciation = entry || null;
  editingPronunciationScope = activeSpeechScope;
  document.getElementById('pronunciation-dialog-title').textContent = entry ? '発音を編集' : '発音を追加';
  document.getElementById('pronunciation-scope-info').textContent =
    `Scope: ${editingPronunciationScope}`;
  const semantic = document.getElementById('pronunciation-semantic-id');
  const locale = document.getElementById('pronunciation-locale');
  semantic.value = entry?.semanticId || scopeSemanticPrefix(editingPronunciationScope);
  locale.value = entry?.locale || 'ja-JP';
  semantic.disabled = Boolean(entry);
  locale.disabled = Boolean(entry);
  document.getElementById('pronunciation-display-text').value = entry?.displayText || '';
  document.getElementById('pronunciation-reading').value = entry?.reading || '';
  document.getElementById('pronunciation-strategy').value = entry?.strategy || 'PROVIDER_DEFAULT';
  document.getElementById('pronunciation-provider-notation').value = entry?.providerNotation || '';
  document.getElementById('pronunciation-overrides').value = JSON.stringify(entry?.providerOverrides || {}, null, 2);
  document.getElementById('pronunciation-current-status').textContent = entry?.reviewStatus || 'UNREVIEWED';
  document.getElementById('pronunciation-entry-revision-info').textContent =
    `Revision ${entry?.revision ?? 1}`;
  setPronunciationError('');
  document.getElementById('pronunciation-overlay').hidden = false;
  syncPronunciationDialogAvailability();
}

function closePronunciationDialog() {
  const closingToken = pronunciationDialogToken;
  pronunciationDialogToken++;
  if (pronunciationDialogSavingToken === closingToken) pronunciationDialogSavingToken = null;
  const overlay = document.getElementById('pronunciation-overlay');
  if (overlay) overlay.hidden = true;
  editingPronunciation = null;
  editingPronunciationScope = null;
  setPronunciationError('');
}

async function savePronunciation() {
  if (!speechAdminOpen || speechState !== 'ready' || !editingPronunciationScope) return;
  const dialogToken = pronunciationDialogToken;
  if (pronunciationDialogSavingToken === dialogToken) return;
  if (!canSavePronunciationDialog()) return;
  let overrides;
  try {
    overrides = JSON.parse(document.getElementById('pronunciation-overrides').value || '{}');
    if (!overrides || Array.isArray(overrides) || typeof overrides !== 'object') {
      throw new Error('JSON objectではありません');
    }
  } catch (error) {
    setPronunciationError('Provider OverridesはJSON objectで入力してください: ' + error.message);
    return;
  }
  const editing = Boolean(editingPronunciation);
  const target = editing ? {
    semanticId: editingPronunciation.semanticId,
    locale: editingPronunciation.locale,
    revision: editingPronunciation.revision
  } : null;
  const form = {
    semanticId: document.getElementById('pronunciation-semantic-id').value,
    locale: document.getElementById('pronunciation-locale').value.trim(),
    displayText: document.getElementById('pronunciation-display-text').value.trim(),
    reading: document.getElementById('pronunciation-reading').value.trim(),
    strategy: document.getElementById('pronunciation-strategy').value,
    providerNotation: document.getElementById('pronunciation-provider-notation').value.trim(),
    providerOverrides: overrides
  };
  if (!form.semanticId || !form.locale || !form.displayText) {
    setPronunciationError('Semantic ID、Locale、表示テキストを確認してください。');
    return;
  }
  const scope = editingPronunciationScope;
  const payload = {
    semanticId: editing ? target.semanticId : form.semanticId,
    locale: editing ? target.locale : form.locale,
    displayText: form.displayText,
    reading: form.reading,
    strategy: form.strategy,
    providerNotation: form.providerNotation,
    providerOverrides: form.providerOverrides,
    scope
  };
  if (editing) {
    payload.expectedRevision = target.revision;
  } else {
    payload.revision = 1;
  }
  pronunciationDialogSavingToken = dialogToken;
  syncPronunciationDialogAvailability();
  let res;
  try {
    res = await speechFetch(editing ? 'PATCH' : 'POST',
      `/speech/pronunciations?scope=${encodeURIComponent(scope)}`, payload);
  } catch (_) {
    if (speechAdminOpen && dialogToken === pronunciationDialogToken) {
      setPronunciationError('発音エントリを保存できませんでした。');
    }
    res = null;
  } finally {
    if (pronunciationDialogSavingToken === dialogToken) {
      pronunciationDialogSavingToken = null;
      syncPronunciationDialogAvailability();
    }
  }
  if (!res) return;
  const sameDialog = speechAdminOpen && dialogToken === pronunciationDialogToken;
  if (!sameDialog) {
    if (speechAdminOpen && (res.status === 403 || res.status === 404)) {
      await refreshAfterAccessChange(
        await accessChangeMessage(res, '発音エントリを編集する権限がありません。'),
        { preferredScope: scope });
    }
    return;
  }
  if (res.status === 409) {
    setPronunciationError('対象が変更されました。最新の情報を確認してから再試行してください。');
    return;
  }
  if (res.status === 403 || res.status === 404) {
    await refreshAfterAccessChange(
      await accessChangeMessage(res, '発音エントリを編集する権限がありません。'),
      {
        preferredScope: scope,
        onError: text => {
          if (speechAdminOpen && dialogToken === pronunciationDialogToken) setPronunciationError(text);
          else if (speechAdminOpen) setSpeechAdminError(text);
        }
      });
    return;
  }
  if (!res.ok) {
    setPronunciationError(await responseError(res, '発音エントリを保存できませんでした。'));
    return;
  }
  closePronunciationDialog();
  setSpeechAdminError('');
  await reloadCurrentSpeechScope();
}

async function toggleCatalogHistory(entry, scope, slot, button) {
  if (!speechAdminOpen || speechState !== 'ready' || activeSpeechScope !== scope) return;
  if (!slot.hidden) {
    slot.hidden = true;
    slot.replaceChildren();
    button.textContent = '履歴';
    return;
  }
  const seq = speechLoadSequence;
  button.disabled = true;
  try {
    let res;
    try {
      res = await speechFetch('GET',
        `/speech/catalog/${entry.keyId}/history?scope=${encodeURIComponent(scope)}`);
    } catch (_) {
      if (speechAdminOpen && seq === speechLoadSequence) setSpeechAdminError('審査履歴を取得できませんでした。');
      return;
    }
    if (!res) return;
    if (!speechAdminOpen || activeSpeechScope !== scope || seq !== speechLoadSequence
        || speechState !== 'ready') return;
    if (res.status === 403 || res.status === 404) {
      await refreshAfterAccessChange(await accessChangeMessage(res, '審査履歴を閲覧する権限がありません。'),
        { preferredScope: scope });
      return;
    }
    if (!res.ok) {
      setSpeechAdminError(await responseError(res, '審査履歴を取得できませんでした。'));
      return;
    }
    const data = await res.json();
    if (!speechAdminOpen || activeSpeechScope !== scope || seq !== speechLoadSequence
        || speechState !== 'ready' || !slot.isConnected) return;
    renderHistory(slot, data.events || []);
    slot.hidden = false;
    button.textContent = '履歴を隠す';
  } finally {
    if (button.isConnected) button.disabled = false;
  }
}

async function togglePronunciationHistory(entry, scope, slot, button) {
  if (!speechAdminOpen || speechState !== 'ready' || activeSpeechScope !== scope) return;
  if (!slot.hidden) {
    slot.hidden = true;
    slot.replaceChildren();
    button.textContent = '履歴';
    return;
  }
  const seq = speechLoadSequence;
  button.disabled = true;
  try {
    const params = new URLSearchParams();
    params.set('semanticId', entry.semanticId);
    params.set('locale', entry.locale);
    params.set('scope', scope);
    let res;
    try {
      res = await speechFetch('GET', '/speech/pronunciations/history?' + params.toString());
    } catch (_) {
      if (speechAdminOpen && seq === speechLoadSequence) setSpeechAdminError('審査履歴を取得できませんでした。');
      return;
    }
    if (!res) return;
    if (!speechAdminOpen || activeSpeechScope !== scope || seq !== speechLoadSequence
        || speechState !== 'ready') return;
    if (res.status === 403 || res.status === 404) {
      await refreshAfterAccessChange(await accessChangeMessage(res, '審査履歴を閲覧する権限がありません。'),
        { preferredScope: scope });
      return;
    }
    if (!res.ok) {
      setSpeechAdminError(await responseError(res, '審査履歴を取得できませんでした。'));
      return;
    }
    const data = await res.json();
    if (!speechAdminOpen || activeSpeechScope !== scope || seq !== speechLoadSequence
        || speechState !== 'ready' || !slot.isConnected) return;
    renderHistory(slot, data.events || []);
    slot.hidden = false;
    button.textContent = '履歴を隠す';
  } finally {
    if (button.isConnected) button.disabled = false;
  }
}

function renderHistory(slot, events) {
  slot.replaceChildren();
  slot.append(makeElement('div', 'speech-meta-strong', '審査履歴'));
  if (events.length === 0) {
    slot.append(makeElement('div', '', '履歴はありません。'));
    return;
  }
  events.forEach(event => {
    const details = event.details && Object.keys(event.details).length > 0
      ? ' / ' + JSON.stringify(event.details) : '';
    slot.append(makeElement('div', 'speech-history-event',
      `${event.occurredAt} · ${event.action} · ${event.actorType} · ${event.scope} · ${event.targetId}${details}`));
  });
}

function releaseSpeechPreviewAudio() {
  if (!speechPreview) return;
  const current = speechPreview;
  speechPreview = null;
  try {
    current.audio.pause();
    current.audio.removeAttribute('src');
    current.audio.load();
  } catch (_) { /* ignore release errors */ }
  if (current.url) URL.revokeObjectURL(current.url);
}

function stopSpeechPreview() {
  if (speechPreviewRequest) {
    const request = speechPreviewRequest;
    speechPreviewRequest = null;
    try { request.controller.abort(); } catch (_) { /* ignore */ }
  }
  releaseSpeechPreviewAudio();
  updateSpeechPreviewButtons();
}

function updateSpeechPreviewButtons() {
  document.querySelectorAll('.speech-preview-btn').forEach(button => {
    const keyId = button.dataset.keyId;
    const playing = speechPreview != null && speechPreview.keyId === keyId;
    const loading = speechPreviewRequest != null && speechPreviewRequest.keyId === keyId;
    button.textContent = playing ? '⏹ 停止' : loading ? '取得中...' : '▶ 試聴';
  });
}

function currentPreviewRequest(request, scope, loadSeq) {
  return speechPreviewRequest === request
    && !request.controller.signal.aborted
    && speechAdminOpen
    && speechState === 'ready'
    && activeSpeechScope === scope
    && loadSeq === speechLoadSequence;
}

async function toggleSpeechPreview(keyId, scope) {
  if (!speechAdminOpen || speechState !== 'ready' || !activeSpeechScope) return;
  const previewScope = scope || activeSpeechScope;
  if (speechPreview?.keyId === keyId && speechPreview?.scope === previewScope) {
    stopSpeechPreview();
    return;
  }
  if (speechPreviewRequest && speechPreviewRequest.keyId === keyId
      && speechPreviewRequest.scope === previewScope) {
    return;
  }
  stopSpeechPreview();
  setSpeechAdminError('');
  const request = { keyId, scope: previewScope, controller: new AbortController() };
  speechPreviewRequest = request;
  const loadSeq = speechLoadSequence;
  updateSpeechPreviewButtons();
  try {
    const res = await speechFetch('GET',
      `/speech/catalog/${keyId}/preview?scope=${encodeURIComponent(previewScope)}`,
      undefined, request.controller);
    if (!currentPreviewRequest(request, previewScope, loadSeq)) return;
    if (!res) return;
    if (res.status === 403 || res.status === 404) {
      speechPreviewRequest = null;
      updateSpeechPreviewButtons();
      await refreshAfterAccessChange(await accessChangeMessage(res, '試聴する権限がありません。'),
        { preferredScope: previewScope });
      return;
    }
    if (!res.ok) {
      setSpeechAdminError(await responseError(res, '試聴を読み込めませんでした。'));
      return;
    }
    const blob = await res.blob();
    if (!currentPreviewRequest(request, previewScope, loadSeq)) return;
    const url = URL.createObjectURL(blob);
    const audio = new Audio(url);
    speechPreview = { keyId, scope: previewScope, audio, url };
    speechPreviewRequest = null;
    audio.addEventListener('ended', () => {
      if (speechPreview?.audio === audio) stopSpeechPreview();
    });
    audio.addEventListener('error', () => {
      if (speechPreview?.audio === audio) {
        stopSpeechPreview();
        setSpeechAdminError('音源を再生できませんでした。');
      }
    });
    updateSpeechPreviewButtons();
    try {
      await audio.play();
    } catch (_) {
      if (speechPreview?.audio === audio) {
        stopSpeechPreview();
        setSpeechAdminError('音源を再生できませんでした。');
      }
    }
  } catch (error) {
    if (error.name !== 'AbortError' && currentPreviewRequest(request, previewScope, loadSeq)) {
      setSpeechAdminError('試聴を読み込めませんでした。');
    }
  } finally {
    if (speechPreviewRequest === request) {
      speechPreviewRequest = null;
      updateSpeechPreviewButtons();
    }
  }
}

async function responseError(response, fallback) {
  if (!response) return fallback;
  try {
    const body = await response.json();
    return body.error || fallback;
  } catch (_) {
    return fallback;
  }
}

// ── Organization / member admin ───────────────────────
let orgAdminOpen = false;
let orgAdminState = 'closed'; // closed | loading | ready | failed
let orgAdminData = null; // { canCreate, organizations, roles }
let orgAdminSequence = 0;
let orgAdminAbortController = null;
const orgRequestControllers = new Set();
let selectedOrgId = null;
let selectedOrgMembers = null; // { organizationId, members }
let orgMembersState = 'none'; // none | loading | ready | failed
let orgMembersSequence = 0;
let orgMembersAbortController = null;
let orgArchivePending = null; // { organizationId, token, reason, expiresAt }
let orgCreateSaving = false;
let orgMemberAddSaving = false;
let orgArchiveBusy = false;

function setOrgAdminError(message) {
  const element = document.getElementById('org-admin-error');
  if (!element) return;
  element.textContent = message || '';
  element.hidden = !message;
}

function abortOrgRequests() {
  if (orgAdminAbortController) {
    const controller = orgAdminAbortController;
    orgAdminAbortController = null;
    try { controller.abort(); } catch (_) { /* ignore */ }
  }
  if (orgMembersAbortController) {
    const controller = orgMembersAbortController;
    orgMembersAbortController = null;
    try { controller.abort(); } catch (_) { /* ignore */ }
  }
  const controllers = [...orgRequestControllers];
  orgRequestControllers.clear();
  controllers.forEach(controller => {
    try { controller.abort(); } catch (_) { /* ignore */ }
  });
}

async function orgFetch(method, path, body, controller) {
  if (controller) {
    try {
      return await api(method, path, body, controller.signal);
    } catch (error) {
      if (error.name === 'AbortError') return null;
      throw error;
    }
  }
  const active = new AbortController();
  orgRequestControllers.add(active);
  try {
    return await api(method, path, body, active.signal);
  } catch (error) {
    if (error.name === 'AbortError') return null;
    throw error;
  } finally {
    orgRequestControllers.delete(active);
  }
}

function orgRoleCheckbox(role, checked) {
  const label = document.createElement('label');
  label.className = 'role-check';
  const input = document.createElement('input');
  input.type = 'checkbox';
  input.value = role.role;
  input.checked = Boolean(checked);
  input.dataset.role = role.role;
  const text = document.createElement('span');
  text.textContent = role.role;
  label.append(input, text);
  return label;
}

function currentOrg() {
  if (!orgAdminData || !selectedOrgId) return null;
  return orgAdminData.organizations.find(organization => organization.id === selectedOrgId) || null;
}

function clearOrgAddMemberDraft() {
  const uuid = document.getElementById('org-member-add-uuid');
  if (uuid) uuid.value = '';
  const roles = document.getElementById('org-member-add-roles');
  if (roles) roles.querySelectorAll('input[type=checkbox]').forEach(input => { input.checked = false; });
}

function invalidateOrgSession() {
  orgAdminSequence++;
  orgMembersSequence++;
  orgAdminOpen = false;
  orgAdminState = 'closed';
  orgAdminData = null;
  selectedOrgId = null;
  selectedOrgMembers = null;
  orgMembersState = 'none';
  orgArchivePending = null;
  orgCreateSaving = false;
  orgMemberAddSaving = false;
  orgArchiveBusy = false;
  abortOrgRequests();
  const overlay = document.getElementById('org-admin-overlay');
  if (overlay) overlay.hidden = true;
  for (const id of ['org-list', 'org-detail', 'org-members-list', 'org-roles-list']) {
    const element = document.getElementById(id);
    if (element) element.replaceChildren();
  }
  for (const id of ['org-create-section', 'org-detail-section', 'org-archive-request',
    'org-archive-pending', 'org-archive-none', 'org-members-section', 'org-member-add',
    'org-list-empty', 'org-members-empty']) {
    const element = document.getElementById(id);
    if (element) element.hidden = true;
  }
  setOrgAdminError('');
}

function updateOrgAdminControls() {
  const ready = orgAdminOpen && orgAdminState === 'ready' && orgAdminData != null;
  const refresh = document.getElementById('btn-org-admin-refresh');
  if (refresh) refresh.disabled = !orgAdminOpen;
  const createId = document.getElementById('org-create-id');
  const createName = document.getElementById('org-create-name');
  const createButton = document.getElementById('btn-org-create');
  if (createId) createId.disabled = !ready || !orgAdminData.canCreate || orgCreateSaving;
  if (createName) createName.disabled = !ready || !orgAdminData.canCreate || orgCreateSaving;
  if (createButton) createButton.disabled = !ready || !orgAdminData.canCreate || orgCreateSaving;
  const addUuid = document.getElementById('org-member-add-uuid');
  const addButton = document.getElementById('btn-org-member-add');
  const org = currentOrg();
  const canSet = ready && org?.canSetMembers === true;
  if (addUuid) addUuid.disabled = !canSet || orgMemberAddSaving;
  if (addButton) addButton.disabled = !canSet || orgMemberAddSaving;
  const addRoles = document.getElementById('org-member-add-roles');
  if (addRoles) addRoles.querySelectorAll('input[type=checkbox]').forEach(input => {
    input.disabled = !canSet || orgMemberAddSaving;
  });
  const requestArchive = document.getElementById('btn-org-archive-request');
  const requestReason = document.getElementById('org-archive-reason');
  if (requestArchive) requestArchive.disabled = !ready || org?.canArchive !== true || orgArchiveBusy;
  if (requestReason) requestReason.disabled = !ready || org?.canArchive !== true || orgArchiveBusy;
  const confirmArchive = document.getElementById('btn-org-archive-confirm');
  if (confirmArchive) confirmArchive.disabled = !ready || orgArchiveBusy
    || !orgArchivePending || orgArchivePending.organizationId !== selectedOrgId;
}

function renderOrgAddRoleChecks() {
  const container = document.getElementById('org-member-add-roles');
  if (!container || !orgAdminData) return;
  const checked = new Set(Array.from(container.querySelectorAll('input[type=checkbox]:checked'))
    .map(input => input.value));
  container.replaceChildren();
  orgAdminData.roles.forEach(role => {
    container.append(orgRoleCheckbox(role, checked.has(role.role)));
  });
}

function renderOrgList() {
  const list = document.getElementById('org-list');
  const empty = document.getElementById('org-list-empty');
  if (!list) return;
  list.replaceChildren();
  const organizations = orgAdminData?.organizations || [];
  if (empty) {
    empty.hidden = organizations.length !== 0;
    empty.textContent = orgAdminState === 'loading' ? '読み込み中...' : '表示できる組織がありません。';
  }
  organizations.forEach(organization => {
    const row = document.createElement('div');
    row.className = 'audio-row org-row';
    row.dataset.orgId = organization.id;
    if (organization.id === selectedOrgId) row.classList.add('org-row-selected');
    const info = document.createElement('div');
    info.className = 'audio-info';
    info.append(
      makeElement('div', 'audio-name', organization.displayName),
      makeElement('div', 'audio-meta', `ID: ${organization.id} / ${organization.status}`),
      makeElement('div', 'audio-meta',
        `自身のロール: ${(organization.roles || []).length ? organization.roles.join(', ') : 'なし'}`)
    );
    const actions = document.createElement('div');
    actions.className = 'admin-item-actions';
    const open = makeElement('button', 'btn btn-ghost btn-sm', '詳細を開く');
    open.dataset.orgAction = 'select';
    open.disabled = orgAdminState !== 'ready';
    open.addEventListener('click', () => selectOrganization(organization.id));
    actions.append(open);
    row.append(info, actions);
    list.append(row);
  });
}

function renderOrgRoles() {
  const list = document.getElementById('org-roles-list');
  if (!list) return;
  list.replaceChildren();
  (orgAdminData?.roles || []).forEach(role => {
    const row = document.createElement('div');
    row.className = 'audio-row org-role-item';
    row.dataset.role = role.role;
    const info = document.createElement('div');
    info.className = 'audio-info';
    info.append(
      makeElement('div', 'audio-name', role.role),
      makeElement('div', 'audio-meta', `権限: ${(role.permissions || []).join(', ')}`)
    );
    row.append(info);
    list.append(row);
  });
}

function renderOrgMembers() {
  const list = document.getElementById('org-members-list');
  const empty = document.getElementById('org-members-empty');
  if (!list) return;
  list.replaceChildren();
  const org = currentOrg();
  if (orgMembersState === 'loading') {
    if (empty) empty.hidden = true;
    list.append(makeElement('p', 'hint', 'メンバーを読み込み中...'));
    return;
  }
  if (orgMembersState === 'failed') {
    if (empty) empty.hidden = true;
    list.append(makeElement('p', 'hint', 'メンバー一覧を取得できませんでした。'));
    return;
  }
  const members = selectedOrgMembers?.organizationId === selectedOrgId
    ? (selectedOrgMembers.members || []) : [];
  if (empty) {
    empty.hidden = members.length !== 0;
    empty.textContent = 'メンバーがいません。';
  }
  members.forEach(member => {
    const row = document.createElement('div');
    row.className = 'audio-row org-member-row';
    row.dataset.playerUuid = member.playerUuid;
    const info = document.createElement('div');
    info.className = 'audio-info';
    info.append(
      makeElement('div', 'audio-name mono', member.playerUuid),
      makeElement('div', 'audio-meta',
        `現在のロール集合: ${(member.roles || []).join(', ') || 'なし'}`)
    );
    const roleChecks = document.createElement('div');
    roleChecks.className = 'role-checks';
    const canSet = org?.canSetMembers === true;
    (orgAdminData?.roles || []).forEach(role => {
      const checkbox = orgRoleCheckbox(role, (member.roles || []).includes(role.role));
      const input = checkbox.querySelector('input');
      input.disabled = !canSet;
      roleChecks.append(checkbox);
    });
    info.append(roleChecks);
    const actions = document.createElement('div');
    actions.className = 'speech-actions-stack org-member-actions';
    const expectedRoles = [...(member.roles || [])].sort();
    if (canSet) {
      const save = makeElement('button', 'btn btn-primary btn-sm org-member-save', 'ロール集合を保存');
      save.dataset.memberAction = 'save';
      save.addEventListener('click', () => saveMemberRoles(
        selectedOrgId, member.playerUuid, expectedRoles, row));
      actions.append(save);
    }
    if (org?.canRemoveMembers === true) {
      const reason = document.createElement('input');
      reason.className = 'input input-sm org-member-reason';
      reason.type = 'text';
      reason.placeholder = '除去理由（任意）';
      const remove = makeElement('button', 'btn btn-danger btn-sm org-member-remove', '除去');
      remove.dataset.memberAction = 'remove';
      remove.addEventListener('click', () => removeMember(
        selectedOrgId, member.playerUuid, expectedRoles, row));
      actions.append(reason, remove);
    }
    if (!canSet && org?.canRemoveMembers !== true) {
      actions.append(makeElement('span', 'hint', '閲覧のみ'));
    }
    row.append(info, actions);
    list.append(row);
  });
}

function renderOrgDetail() {
  const section = document.getElementById('org-detail-section');
  const detail = document.getElementById('org-detail');
  if (!section || !detail) return;
  const org = currentOrg();
  if (!org || orgAdminState !== 'ready') {
    section.hidden = true;
    detail.replaceChildren();
    for (const id of ['org-archive-request', 'org-archive-pending', 'org-archive-none',
      'org-members-section']) {
      const element = document.getElementById(id);
      if (element) element.hidden = true;
    }
    return;
  }
  section.hidden = false;
  detail.replaceChildren();
  detail.append(
    makeElement('div', 'audio-name', org.displayName),
    makeElement('div', 'audio-meta mono', `組織 ID: ${org.id}`),
    makeElement('div', 'audio-meta', `ライフサイクル状態: ${org.status}`),
    makeElement('div', 'audio-meta',
      `自身の所属ロール: ${(org.roles || []).length ? org.roles.join(', ') : 'なし'}`),
    makeElement('div', 'audio-meta',
      `メンバー管理: ${org.canManageMembers ? '可' : '不可'} / ロール設定: ${org.canSetMembers ? '可' : '不可'} / 除去: ${org.canRemoveMembers ? '可' : '不可'}`)
  );
  const archiveNone = document.getElementById('org-archive-none');
  const archiveRequest = document.getElementById('org-archive-request');
  const archivePending = document.getElementById('org-archive-pending');
  const pendingForOrg = orgArchivePending && orgArchivePending.organizationId === org.id;
  if (archiveNone) {
    archiveNone.hidden = org.canArchive || pendingForOrg;
    archiveNone.textContent = org.canArchive ? '' : `アーカイブ操作は利用できません（状態: ${org.status}）。`;
  }
  if (archiveRequest) archiveRequest.hidden = !org.canArchive || Boolean(pendingForOrg);
  if (archivePending) {
    archivePending.hidden = !pendingForOrg;
    const pendingInfo = document.getElementById('org-archive-pending-info');
    if (pendingInfo) {
      pendingInfo.textContent = pendingForOrg
        ? `対象: ${org.id} / 理由: ${orgArchivePending.reason} / 有効期限: ${orgArchivePending.expiresAt}`
        : '';
    }
  }
  const membersSection = document.getElementById('org-members-section');
  const memberAdd = document.getElementById('org-member-add');
  if (membersSection) membersSection.hidden = !org.canManageMembers;
  if (memberAdd) memberAdd.hidden = !org.canSetMembers;
  if (org.canManageMembers) renderOrgMembers();
  updateOrgAdminControls();
}

function renderOrgAdmin() {
  const createSection = document.getElementById('org-create-section');
  if (createSection) createSection.hidden = !(orgAdminData?.canCreate === true);
  renderOrgList();
  renderOrgRoles();
  renderOrgAddRoleChecks();
  renderOrgDetail();
  updateOrgAdminControls();
}

function showOrgAdminLoading() {
  const list = document.getElementById('org-list');
  const empty = document.getElementById('org-list-empty');
  if (list) list.textContent = '';
  if (empty) { empty.hidden = false; empty.textContent = '読み込み中...'; }
  const detailSection = document.getElementById('org-detail-section');
  if (detailSection) detailSection.hidden = true;
  const detail = document.getElementById('org-detail');
  if (detail) detail.replaceChildren();
  const membersSection = document.getElementById('org-members-section');
  if (membersSection) membersSection.hidden = true;
  const membersList = document.getElementById('org-members-list');
  if (membersList) membersList.replaceChildren();
  const rolesList = document.getElementById('org-roles-list');
  if (rolesList) rolesList.replaceChildren();
  const createSection = document.getElementById('org-create-section');
  if (createSection) createSection.hidden = true;
  updateOrgAdminControls();
}

async function openOrgAdmin() {
  const overlay = document.getElementById('org-admin-overlay');
  if (overlay) overlay.hidden = false;
  orgAdminOpen = true;
  await refreshOrgAdmin();
}

function closeOrgAdmin() {
  orgAdminOpen = false;
  orgAdminState = 'closed';
  orgAdminSequence++;
  orgMembersSequence++;
  abortOrgRequests();
  const overlay = document.getElementById('org-admin-overlay');
  if (overlay) overlay.hidden = true;
  orgAdminData = null;
  selectedOrgId = null;
  selectedOrgMembers = null;
  orgMembersState = 'none';
  orgArchivePending = null;
  orgCreateSaving = false;
  orgMemberAddSaving = false;
  orgArchiveBusy = false;
  for (const id of ['org-list', 'org-detail', 'org-members-list', 'org-roles-list']) {
    const element = document.getElementById(id);
    if (element) element.replaceChildren();
  }
  for (const id of ['org-create-section', 'org-detail-section', 'org-archive-request',
    'org-archive-pending', 'org-archive-none', 'org-members-section', 'org-member-add',
    'org-list-empty', 'org-members-empty']) {
    const element = document.getElementById(id);
    if (element) element.hidden = true;
  }
  setOrgAdminError('');
}

async function refreshOrgAdmin(options = {}) {
  if (!orgAdminOpen) return false;
  const preferred = Object.prototype.hasOwnProperty.call(options, 'preferredOrgId')
    ? options.preferredOrgId : selectedOrgId;
  const seq = ++orgAdminSequence;
  orgMembersSequence++;
  abortOrgRequests();
  orgAdminState = 'loading';
  orgAdminData = null;
  selectedOrgId = preferred;
  selectedOrgMembers = null;
  orgMembersState = 'none';
  orgArchivePending = null;
  showOrgAdminLoading();
  if (!options.preserveError) setOrgAdminError('');
  const controller = new AbortController();
  orgAdminAbortController = controller;
  let listRes;
  let rolesRes;
  try {
    [listRes, rolesRes] = await Promise.all([
      orgFetch('GET', '/organizations', undefined, controller),
      orgFetch('GET', '/organizations/roles', undefined, controller)
    ]);
  } catch (_) {
    if (orgAdminAbortController === controller) orgAdminAbortController = null;
    if (seq === orgAdminSequence && orgAdminOpen) failOrgAdminState('組織一覧を取得できませんでした。');
    return false;
  }
  if (orgAdminAbortController === controller) orgAdminAbortController = null;
  if (seq !== orgAdminSequence || !orgAdminOpen) return false;
  if (!listRes || !rolesRes) return false;
  if (!listRes.ok || !rolesRes.ok) {
    const failed = !listRes.ok ? listRes : rolesRes;
    failOrgAdminState(await responseError(failed, '組織一覧を取得できませんでした。'));
    return false;
  }
  let listData;
  let rolesData;
  try {
    [listData, rolesData] = await Promise.all([listRes.json(), rolesRes.json()]);
  } catch (_) {
    failOrgAdminState('組織一覧を取得できませんでした。');
    return false;
  }
  if (seq !== orgAdminSequence || !orgAdminOpen) return false;
  const organizations = Array.isArray(listData?.organizations) ? listData.organizations : [];
  orgAdminData = {
    canCreate: listData?.canCreate === true,
    organizations,
    roles: Array.isArray(rolesData?.roles) ? rolesData.roles : []
  };
  orgAdminState = 'ready';
  if (selectedOrgId && !organizations.some(organization => organization.id === selectedOrgId)) {
    selectedOrgId = null;
  }
  renderOrgAdmin();
  const selected = currentOrg();
  if (selected && selected.canManageMembers === true) {
    await loadOrgMembers(selected.id);
  }
  return true;
}

function failOrgAdminState(message) {
  orgAdminState = 'failed';
  orgAdminData = null;
  selectedOrgId = null;
  selectedOrgMembers = null;
  orgMembersState = 'none';
  const list = document.getElementById('org-list');
  if (list) list.replaceChildren();
  const empty = document.getElementById('org-list-empty');
  if (empty) { empty.hidden = false; empty.textContent = '取得できませんでした。'; }
  const detailSection = document.getElementById('org-detail-section');
  if (detailSection) detailSection.hidden = true;
  const rolesList = document.getElementById('org-roles-list');
  if (rolesList) rolesList.replaceChildren();
  const createSection = document.getElementById('org-create-section');
  if (createSection) createSection.hidden = true;
  updateOrgAdminControls();
  setOrgAdminError(message);
}

async function refreshAfterOrgAccessChange(message, options = {}) {
  const preferred = Object.prototype.hasOwnProperty.call(options, 'preferredOrgId')
    ? options.preferredOrgId : selectedOrgId;
  const base = message || '操作できませんでした。';
  const ok = await refreshOrgAdmin({ preferredOrgId: preferred, preserveError: true });
  if (!orgAdminOpen) return;
  const text = ok
    ? `${base} 権限と表示内容を再確認しました。`
    : `${base} 権限と表示内容を再取得できませんでした。`;
  setOrgAdminError(text);
}

async function selectOrganization(orgId) {
  if (!orgAdminOpen || orgAdminState !== 'ready' || !orgAdminData) return;
  const org = orgAdminData.organizations.find(organization => organization.id === orgId);
  if (!org) return;
  if (selectedOrgId !== orgId) {
    selectedOrgId = orgId;
    selectedOrgMembers = null;
    orgMembersState = 'none';
    orgArchivePending = null;
    orgMembersSequence++;
  }
  renderOrgList();
  renderOrgDetail();
  if (org.canManageMembers === true) await loadOrgMembers(orgId);
}

async function loadOrgMembers(orgId) {
  if (!orgAdminOpen || orgAdminState !== 'ready' || !orgAdminData) return false;
  const org = orgAdminData.organizations.find(organization => organization.id === orgId);
  if (!org || org.canManageMembers !== true) {
    orgMembersState = 'none';
    selectedOrgMembers = null;
    renderOrgMembers();
    return false;
  }
  if (selectedOrgId !== orgId) return false;
  const seq = ++orgMembersSequence;
  if (orgMembersAbortController) {
    try { orgMembersAbortController.abort(); } catch (_) { /* ignore */ }
  }
  const controller = new AbortController();
  orgMembersAbortController = controller;
  orgMembersState = 'loading';
  selectedOrgMembers = null;
  renderOrgMembers();
  let res;
  try {
    res = await orgFetch('GET',
      `/organizations/${encodeURIComponent(orgId)}/members`, undefined, controller);
  } catch (_) {
    if (orgMembersAbortController === controller) orgMembersAbortController = null;
    if (seq === orgMembersSequence && orgAdminOpen && selectedOrgId === orgId) {
      orgMembersState = 'failed';
      renderOrgDetail();
      setOrgAdminError('メンバー一覧を取得できませんでした。');
    }
    return false;
  }
  if (orgMembersAbortController === controller) orgMembersAbortController = null;
  if (seq !== orgMembersSequence || !orgAdminOpen || selectedOrgId !== orgId
      || orgAdminState !== 'ready' || !res) return false;
  if (res.status === 403 || res.status === 404) {
    orgMembersState = 'none';
    await refreshAfterOrgAccessChange(
      await accessChangeMessage(res, 'メンバー一覧を取得する権限がありません。'),
      { preferredOrgId: orgId });
    return false;
  }
  if (!res.ok) {
    orgMembersState = 'failed';
    renderOrgDetail();
    setOrgAdminError(await responseError(res, 'メンバー一覧を取得できませんでした。'));
    return false;
  }
  let data;
  try { data = await res.json(); } catch (_) {
    if (seq === orgMembersSequence && orgAdminOpen && selectedOrgId === orgId) {
      orgMembersState = 'failed';
      renderOrgDetail();
      setOrgAdminError('メンバー一覧を取得できませんでした。');
    }
    return false;
  }
  if (seq !== orgMembersSequence || !orgAdminOpen || selectedOrgId !== orgId
      || orgAdminState !== 'ready') return false;
  selectedOrgMembers = {
    organizationId: orgId,
    members: Array.isArray(data?.members) ? data.members : []
  };
  orgMembersState = 'ready';
  renderOrgDetail();
  return true;
}

async function createOrganization() {
  if (!orgAdminOpen || orgAdminState !== 'ready' || !orgAdminData?.canCreate || orgCreateSaving) return;
  const id = document.getElementById('org-create-id').value.trim();
  const displayName = document.getElementById('org-create-name').value.trim();
  if (!id || !displayName) {
    setOrgAdminError('組織 ID と表示名を入力してください。');
    return;
  }
  const seq = orgAdminSequence;
  orgCreateSaving = true;
  updateOrgAdminControls();
  let res;
  try {
    res = await orgFetch('POST', '/organizations', { id, displayName });
  } catch (_) {
    if (orgAdminOpen && seq === orgAdminSequence) setOrgAdminError('組織を作成できませんでした。');
    res = null;
  } finally {
    orgCreateSaving = false;
    updateOrgAdminControls();
  }
  if (!res) return;
  if (!orgAdminOpen || seq !== orgAdminSequence) return;
  if (res.status === 403 || res.status === 404) {
    await refreshAfterOrgAccessChange(await accessChangeMessage(res, '組織を作成する権限がありません。'),
      { preferredOrgId: selectedOrgId });
    return;
  }
  if (!res.ok) {
    setOrgAdminError(await responseError(res, '組織を作成できませんでした。'));
    return;
  }
  let createdId = id;
  try { createdId = (await res.json()).id || id; } catch (_) { /* use input id */ }
  document.getElementById('org-create-id').value = '';
  document.getElementById('org-create-name').value = '';
  setOrgAdminError('');
  await refreshOrgAdmin({ preferredOrgId: createdId });
}

async function addOrganizationMember() {
  if (!orgAdminOpen || orgAdminState !== 'ready' || orgMemberAddSaving) return;
  const org = currentOrg();
  if (!org || org.canSetMembers !== true) return;
  const uuid = document.getElementById('org-member-add-uuid').value.trim();
  const roleChecks = document.getElementById('org-member-add-roles');
  const roles = Array.from(roleChecks.querySelectorAll('input[type=checkbox]:checked'))
    .map(input => input.value);
  if (!uuid) {
    setOrgAdminError('追加するプレイヤーの UUID を入力してください。');
    return;
  }
  if (roles.length === 0) {
    setOrgAdminError('設定するロール集合を1つ以上選択してください。');
    return;
  }
  const orgId = org.id;
  const seq = orgAdminSequence;
  orgMemberAddSaving = true;
  updateOrgAdminControls();
  let res;
  try {
    res = await orgFetch('POST',
      `/organizations/${encodeURIComponent(orgId)}/members/${encodeURIComponent(uuid)}`,
      { roles, expectedRoles: [] });
  } catch (_) {
    if (orgAdminOpen && seq === orgAdminSequence) setOrgAdminError('メンバーを追加できませんでした。');
    res = null;
  } finally {
    orgMemberAddSaving = false;
    updateOrgAdminControls();
  }
  if (!res) return;
  if (!orgAdminOpen || seq !== orgAdminSequence) return;
  if (res.status === 409) {
    setOrgAdminError('メンバーが既に存在するか、状態が変更されました。最新の情報を確認してください。');
    return;
  }
  if (res.status === 403 || res.status === 404) {
    await refreshAfterOrgAccessChange(await accessChangeMessage(res, 'メンバーを追加する権限がありません。'),
      { preferredOrgId: orgId });
    return;
  }
  if (!res.ok) {
    setOrgAdminError(await responseError(res, 'メンバーを追加できませんでした。'));
    return;
  }
  clearOrgAddMemberDraft();
  setOrgAdminError('');
  await refreshOrgAdmin({ preferredOrgId: orgId });
}

async function saveMemberRoles(orgId, playerUuid, expectedRoles, row) {
  if (!orgAdminOpen || orgAdminState !== 'ready' || !orgAdminData) return;
  const org = orgAdminData.organizations.find(organization => organization.id === orgId);
  if (!org || org.canSetMembers !== true || selectedOrgId !== orgId) return;
  const roles = Array.from(row.querySelectorAll('.role-checks input[type=checkbox]:checked'))
    .map(input => input.value);
  if (roles.length === 0) {
    setOrgAdminError('設定するロール集合を1つ以上選択してください。');
    return;
  }
  const seq = orgAdminSequence;
  const memberSeq = orgMembersSequence;
  row.querySelectorAll('button, input').forEach(element => { element.disabled = true; });
  let res;
  try {
    res = await orgFetch('POST',
      `/organizations/${encodeURIComponent(orgId)}/members/${encodeURIComponent(playerUuid)}`,
      { roles, expectedRoles });
  } catch (_) {
    if (orgAdminOpen && seq === orgAdminSequence) setOrgAdminError('メンバーのロール集合を保存できませんでした。');
    res = null;
  } finally {
    if (row.isConnected) row.querySelectorAll('button, input').forEach(element => { element.disabled = false; });
  }
  if (!res) return;
  if (!orgAdminOpen || seq !== orgAdminSequence || memberSeq !== orgMembersSequence
      || selectedOrgId !== orgId) return;
  if (res.status === 409) {
    setOrgAdminError('メンバーのロール集合が変更されました。最新の情報を確認してから再試行してください。');
    return;
  }
  if (res.status === 403 || res.status === 404) {
    await refreshAfterOrgAccessChange(await accessChangeMessage(res, 'メンバーを変更する権限がありません。'),
      { preferredOrgId: orgId });
    return;
  }
  if (!res.ok) {
    setOrgAdminError(await responseError(res, 'メンバーのロール集合を保存できませんでした。'));
    return;
  }
  setOrgAdminError('');
  await refreshOrgAdmin({ preferredOrgId: orgId });
}

async function removeMember(orgId, playerUuid, expectedRoles, row) {
  if (!orgAdminOpen || orgAdminState !== 'ready' || !orgAdminData) return;
  const org = orgAdminData.organizations.find(organization => organization.id === orgId);
  if (!org || org.canRemoveMembers !== true || selectedOrgId !== orgId) return;
  const reasonInput = row.querySelector('.org-member-reason');
  const body = { expectedRoles };
  const reason = reasonInput ? reasonInput.value.trim() : '';
  if (reason) body.reason = reason;
  const seq = orgAdminSequence;
  const memberSeq = orgMembersSequence;
  row.querySelectorAll('button, input').forEach(element => { element.disabled = true; });
  let res;
  try {
    res = await orgFetch('DELETE',
      `/organizations/${encodeURIComponent(orgId)}/members/${encodeURIComponent(playerUuid)}`, body);
  } catch (_) {
    if (orgAdminOpen && seq === orgAdminSequence) setOrgAdminError('メンバーを除去できませんでした。');
    res = null;
  } finally {
    if (row.isConnected) row.querySelectorAll('button, input').forEach(element => { element.disabled = false; });
  }
  if (!res) return;
  if (!orgAdminOpen || seq !== orgAdminSequence || memberSeq !== orgMembersSequence
      || selectedOrgId !== orgId) return;
  if (res.status === 409) {
    setOrgAdminError('メンバーのロール集合が変更されました。最新の情報を確認してから再試行してください。');
    return;
  }
  if (res.status === 403 || res.status === 404) {
    await refreshAfterOrgAccessChange(await accessChangeMessage(res, 'メンバーを除去する権限がありません。'),
      { preferredOrgId: orgId });
    return;
  }
  if (!res.ok) {
    setOrgAdminError(await responseError(res, 'メンバーを除去できませんでした。'));
    return;
  }
  setOrgAdminError('');
  await refreshOrgAdmin({ preferredOrgId: orgId });
}

async function requestOrganizationArchive() {
  if (!orgAdminOpen || orgAdminState !== 'ready' || orgArchiveBusy) return;
  const org = currentOrg();
  if (!org || org.canArchive !== true) return;
  const reason = document.getElementById('org-archive-reason').value.trim();
  if (!reason) {
    setOrgAdminError('アーカイブ理由を入力してください。');
    return;
  }
  const orgId = org.id;
  const seq = orgAdminSequence;
  orgArchiveBusy = true;
  updateOrgAdminControls();
  let res;
  try {
    res = await orgFetch('POST',
      `/organizations/${encodeURIComponent(orgId)}/archive/request`, { reason });
  } catch (_) {
    if (orgAdminOpen && seq === orgAdminSequence) setOrgAdminError('アーカイブ確認を要求できませんでした。');
    res = null;
  } finally {
    orgArchiveBusy = false;
    updateOrgAdminControls();
  }
  if (!res) return;
  if (!orgAdminOpen || seq !== orgAdminSequence || selectedOrgId !== orgId) return;
  if (res.status === 403 || res.status === 404) {
    await refreshAfterOrgAccessChange(await accessChangeMessage(res, '組織をアーカイブする権限がありません。'),
      { preferredOrgId: orgId });
    return;
  }
  if (!res.ok) {
    setOrgAdminError(await responseError(res, 'アーカイブ確認を要求できませんでした。'));
    return;
  }
  let data;
  try { data = await res.json(); } catch (_) {
    setOrgAdminError('アーカイブ確認応答を読み取れませんでした。');
    return;
  }
  if (!data?.token || !data?.expiresAt) {
    setOrgAdminError('アーカイブ確認応答が不足しています。');
    return;
  }
  orgArchivePending = {
    organizationId: orgId,
    token: data.token,
    reason: data.reason || reason,
    expiresAt: data.expiresAt
  };
  setOrgAdminError('');
  renderOrgDetail();
}

async function confirmOrganizationArchive() {
  if (!orgAdminOpen || orgAdminState !== 'ready' || orgArchiveBusy) return;
  const org = currentOrg();
  if (!org || !orgArchivePending || orgArchivePending.organizationId !== org.id) return;
  const orgId = org.id;
  const token = orgArchivePending.token;
  const seq = orgAdminSequence;
  orgArchiveBusy = true;
  updateOrgAdminControls();
  let res;
  try {
    res = await orgFetch('POST',
      `/organizations/${encodeURIComponent(orgId)}/archive/confirm`, { token });
  } catch (_) {
    if (orgAdminOpen && seq === orgAdminSequence) setOrgAdminError('組織をアーカイブできませんでした。');
    res = null;
  } finally {
    orgArchiveBusy = false;
    updateOrgAdminControls();
  }
  if (!res) return;
  if (!orgAdminOpen || seq !== orgAdminSequence || selectedOrgId !== orgId) return;
  if (res.status === 403 || res.status === 404) {
    orgArchivePending = null;
    await refreshAfterOrgAccessChange(await accessChangeMessage(res, '組織をアーカイブする権限がありません。'),
      { preferredOrgId: orgId });
    return;
  }
  if (res.status === 409) {
    orgArchivePending = null;
    renderOrgDetail();
    setOrgAdminError('アーカイブ確認の有効期限が切れたか、状態が変更されました。必要なら再要求してください。');
    return;
  }
  if (!res.ok) {
    orgArchivePending = null;
    renderOrgDetail();
    setOrgAdminError(await responseError(res, '組織をアーカイブできませんでした。'));
    return;
  }
  orgArchivePending = null;
  setOrgAdminError('');
  await refreshOrgAdmin({ preferredOrgId: orgId });
}

// ── event bindings ─────────────────────────────────────
document.getElementById('btn-new-folder').addEventListener('click', openDialog);
document.getElementById('btn-settings').addEventListener('click', () => { settingsOpen = !settingsOpen; render(); });
document.getElementById('btn-dialog-cancel').addEventListener('click', closeDialog);
document.getElementById('btn-dialog-create').addEventListener('click', createFolder);
document.getElementById('btn-save-name').addEventListener('click', saveDisplayName);
document.getElementById('btn-delete-folder').addEventListener('click', deleteFolder);
document.getElementById('audio-upload').addEventListener('change', e => {
  const file = e.target.files[0];
  if (file) uploadAudio(file);
  e.target.value = '';
});
document.getElementById('btn-new-tts').addEventListener('click', openTtsDialog);
document.getElementById('btn-tts-cancel').addEventListener('click', closeTtsDialog);
document.getElementById('btn-tts-synth').addEventListener('click', synthesizeTts);
document.getElementById('tts-engine').addEventListener('change', populateEngine);
document.getElementById('tts-overlay').addEventListener('click', e => {
  if (e.target === e.currentTarget) closeTtsDialog();
});
document.getElementById('dialog-overlay').addEventListener('click', e => {
  if (e.target === e.currentTarget) closeDialog();
});
document.getElementById('btn-new-seq').addEventListener('click', () => openSeqDialog(null));
document.getElementById('btn-add-seq-step').addEventListener('click', addSeqStep);
document.getElementById('btn-seq-cancel').addEventListener('click', closeSeqDialog);
document.getElementById('btn-seq-save').addEventListener('click', saveSeq);
document.getElementById('seq-overlay').addEventListener('click', e => {
  if (e.target === e.currentTarget) closeSeqDialog();
});
document.getElementById('btn-assign-cancel').addEventListener('click', closeAssignDialog);
document.getElementById('assign-overlay').addEventListener('click', e => {
  if (e.target === e.currentTarget) closeAssignDialog();
});
document.getElementById('btn-speakers').addEventListener('click', openSpeakersPanel);
document.getElementById('btn-speakers-close').addEventListener('click', () => {
  document.getElementById('speakers-overlay').hidden = true;
});
document.getElementById('btn-speakers-refresh').addEventListener('click', refreshSpeakersPanel);
document.getElementById('speakers-overlay').addEventListener('click', e => {
  if (e.target === e.currentTarget) document.getElementById('speakers-overlay').hidden = true;
});
document.getElementById('btn-picker-close').addEventListener('click', closePickerOverlay);
document.getElementById('picker-overlay').addEventListener('click', e => {
  if (e.target === e.currentTarget) closePickerOverlay();
});
document.getElementById('btn-speech-admin').addEventListener('click', openSpeechAdmin);
document.getElementById('btn-org-admin').addEventListener('click', openOrgAdmin);
document.getElementById('btn-org-admin-refresh').addEventListener('click', () => refreshOrgAdmin());
document.getElementById('btn-org-admin-close').addEventListener('click', closeOrgAdmin);
document.getElementById('org-admin-overlay').addEventListener('click', e => {
  if (e.target === e.currentTarget) closeOrgAdmin();
});
document.getElementById('btn-org-create').addEventListener('click', createOrganization);
document.getElementById('btn-org-member-add').addEventListener('click', addOrganizationMember);
document.getElementById('btn-org-archive-request').addEventListener('click', requestOrganizationArchive);
document.getElementById('btn-org-archive-confirm').addEventListener('click', confirmOrganizationArchive);
document.getElementById('btn-speech-admin-refresh').addEventListener('click', refreshSpeechAdmin);
document.getElementById('btn-speech-admin-close').addEventListener('click', closeSpeechAdmin);
document.getElementById('speech-admin-overlay').addEventListener('click', e => {
  if (e.target === e.currentTarget) closeSpeechAdmin();
});
document.getElementById('speech-scope').addEventListener('change', e => selectSpeechScope(e.target.value));
document.getElementById('speech-search-form').addEventListener('submit', e => {
  e.preventDefault();
  if (speechAdminOpen && speechState === 'ready') reloadCurrentSpeechScope();
});
document.getElementById('speech-catalog-status-filter').addEventListener('change', () => {
  if (speechAdminOpen && speechState === 'ready') renderSpeechCatalog();
});
document.getElementById('speech-pronunciation-status-filter').addEventListener('change', () => {
  if (speechAdminOpen && speechState === 'ready') renderPronunciations();
});
document.getElementById('btn-new-pronunciation').addEventListener('click', () => openPronunciationDialog(null));
document.getElementById('btn-pronunciation-cancel').addEventListener('click', closePronunciationDialog);
document.getElementById('btn-pronunciation-save').addEventListener('click', savePronunciation);
document.getElementById('pronunciation-overlay').addEventListener('click', e => {
  if (e.target === e.currentTarget) closePronunciationDialog();
});

const changeField = key => document.getElementById('change-' + key);
changeField('current').onclick = () => { changeField('folder').value = currentId ?? ''; };
changeField('kind').onchange = () => {
  const kind = changeField('kind').value;
  changeField('reason-label').hidden = kind !== 'RECOVERY';
  changeField('minutes').disabled = kind === 'RECOVERY';
  changeField('target').disabled = kind === 'UNLINK';
  document.querySelector('#library-changes [data-action="propose"]').textContent =
    kind === 'RECOVERY' ? 'OP 復旧を実行' : '起案する';
};

const changeKinds = {TRANSFER:'所有者の移転', LINK:'組織の関連付け', UNLINK:'組織の解除', RECOVERY:'OP 復旧'};
function describeChange(c) {
  const status = {OPEN:'未確定', EXPIRED:'期限切れ', PENDING:'確定済み・反映待ち', COMPLETE:'反映完了'};
  const lines = [changeKinds[c.kind] + '　' + status[c.status], 'フォルダー ' + c.folder + ' 版 ' + c.revision,
    '要求 ' + c.request, '起案者 ' + c.initiator, c.from + ' → ' + c.to];
  if (c.kind !== 'RECOVERY') {
    lines.push('期限 ' + new Date(c.expiresAt).toLocaleString(), '所有者の承認 ' + (c.ownerApproved ? '済' : '未'));
    if (c.kind === 'TRANSFER') lines.push('新所有者の承認 ' + (c.targetApproved ? '済' : '未'));
  }
  return lines.join('\n');
}

async function runChange(action) {
  const folder = changeField('folder').value.trim();
  const request = changeField('id').value.trim();
  if (!/^[a-z0-9_-]{1,64}$/.test(folder) || (action !== 'propose' && !/^[a-f0-9-]{36}$/.test(request)))
    throw Error('フォルダー ID と、照会・承認・確定には要求 ID を指定してください。');
  const base = '/library/' + folder;
  const call = async (method, path, body) => {
    const response = await api(method, base + path, body);
    if (response?.status === 503) {
      const error = await response.json().catch(() => null);
      if (error?.status === 'UNKNOWN') {
        changeField('id').value = error.request;
        throw Error('保存結果が不明です。管理者による確認後に照会してください。要求 ' + error.request);
      }
    }
    if (!response?.ok) throw Error(response?.status === 409 ? '期限、承認、対象の版を再確認してください。'
      : '処理結果を確認できません。再送前に要求を照会してください。');
    return response.json();
  };
  let result;
  if (action === 'propose') {
    const {revision} = await call('GET', '/permissions');
    const kind = changeField('kind').value;
    const target = kind === 'UNLINK' ? '-' : changeField('target').value.trim();
    const data = {kind, target, revision};
    if (kind === 'RECOVERY') data.reason = changeField('reason').value.trim();
    else data.minutes = Number(changeField('minutes').value);
    if (!confirm([changeKinds[kind], folder, target, kind === 'RECOVERY'
        ? '双方承認なしで直ちに復旧し、理由を監査記録に残します。' : 'この変更を起案しますか？'].join('\n'))) return;
    result = await call('POST', '/changes', data);
  } else {
    const path = '/changes/' + request;
    result = await call('GET', path);
    if (action !== 'inspect' && result.status === 'OPEN') {
      if (!confirm(describeChange(result) + '\n' + (action === 'approve' ? '承認しますか？' : '確定しますか？'))) return;
      result = await call('POST', path + '/' + action, {});
    }
  }
  changeField('folder').value = result.folder;
  changeField('id').value = result.request;
  changeField('result').textContent = describeChange(result);
  if (result.status === 'COMPLETE' || result.status === 'PENDING') await reload();
}
document.querySelectorAll('#library-changes [data-action]').forEach(button => {
  button.onclick = async () => {
    button.disabled = true;
    try { await runChange(button.dataset.action); }
    catch (error) { changeField('result').textContent = error.message; }
    finally { button.disabled = false; }
  };
});

init();

// ── Sequence ──────────────────────────────────────────
let editingSeqEntry   = null;
let seqDialogSteps    = [];    // [{audioRef, delayTicks, label}]
let seqAvailableItems = [];    // [{ref, displayName, type}]

// playback state
let seqPlayingId    = null;
let seqPlaybackAudio = null;
let seqStepResolve  = null;
let seqDelayTimer   = null;
let seqStopped      = false;

async function previewSeq(folderId, entry) {
  if (seqPlayingId === entry.id) { stopSeqPreview(); return; }
  stopSeqPreview();

  const [audioRes, ttsRes] = await Promise.all([
    api('GET', '/library/' + folderId + '/audio'),
    api('GET', '/library/' + folderId + '/tts')
  ]);
  const cacheMap = new Map();
  if (audioRes?.ok) {
    (await audioRes.json()).forEach(a => {
      const url = '/api/library/' + folderId + '/audio/' + a.id + '/preview';
      cacheMap.set('lib:' + folderId + '/audio/' + a.id, url);
    });
  }
  if (ttsRes?.ok) {
    (await ttsRes.json()).forEach(t => {
      const url = '/api/library/' + folderId + '/tts/' + t.id + '/preview';
      cacheMap.set('lib:' + folderId + '/tts/' + t.id, url);
    });
  }

  const steps = (entry.steps || []).filter(s => s.audioRef && cacheMap.has(s.audioRef));
  if (steps.length === 0) return;

  seqStopped = false;
  seqPlayingId = entry.id;
  updateSeqPlayBtn(entry.id);

  for (const step of steps) {
    if (seqStopped) break;
    await new Promise(resolve => {
      seqStepResolve = resolve;
      seqPlaybackAudio = new Audio(cacheMap.get(step.audioRef));
      seqPlaybackAudio.addEventListener('ended', () => {
        seqPlaybackAudio = null;
        if (!seqStopped && step.delayTicks > 0) {
          seqDelayTimer = setTimeout(() => { seqDelayTimer = null; resolve(); }, step.delayTicks * 50);
        } else {
          resolve();
        }
      });
      seqPlaybackAudio.addEventListener('error', resolve);
      seqPlaybackAudio.play();
    });
    seqStepResolve = null;
  }

  if (seqPlayingId === entry.id) {
    seqPlayingId = null;
    updateSeqPlayBtn(null);
  }
}

function stopSeqPreview() {
  seqStopped = true;
  if (seqDelayTimer) { clearTimeout(seqDelayTimer); seqDelayTimer = null; }
  if (seqPlaybackAudio) { seqPlaybackAudio.pause(); seqPlaybackAudio = null; }
  if (seqStepResolve) { seqStepResolve(); seqStepResolve = null; }
  seqPlayingId = null;
  updateSeqPlayBtn(null);
}

function updateSeqPlayBtn(playingId) {
  document.querySelectorAll('#seq-list .seq-play').forEach(btn => {
    btn.textContent = btn.dataset.seqId === playingId ? '⏹' : '▶';
  });
}

function renderSequenceSection(current) {
  const section = document.getElementById('seq-section');
  if (!current) { section.hidden = true; return; }
  section.hidden = false;
  loadSequences(current.id);
}

async function loadSequences(folderId) {
  const res = await api('GET', '/library/' + folderId + '/sequences');
  if (!res || !res.ok) return;
  if (currentId !== folderId) return;
  renderSequenceList(await res.json(), folderId);
}

function renderSequenceList(entries, folderId) {
  const list  = document.getElementById('seq-list');
  const empty = document.getElementById('seq-empty');
  list.innerHTML = '';
  if (entries.length === 0) { empty.hidden = false; return; }
  empty.hidden = true;

  const writable = permitted(folders.get(folderId), 'WRITE');
  entries.forEach(e => {
    const row = document.createElement('div');
    row.className = 'audio-row';
    row.innerHTML = `
      <button class="btn-icon seq-play" data-seq-id="${esc(e.id)}" title="試聴">▶</button>
      <div class="audio-info">
        <div class="audio-name">${esc(e.displayName)}</div>
        <div class="audio-meta">${(e.steps || []).length} ステップ</div>
      </div>
      ${writable ? '<button class="btn-icon edit" title="編集">✎</button>' : ''}
      ${permitted(folders.get(folderId), 'CONFIGURE') ? '<button class="btn-icon del" title="削除">✕</button>' : ''}`;
    const playBtn = row.querySelector('.seq-play');
    if (seqPlayingId === e.id) playBtn.textContent = '⏹';
    playBtn.addEventListener('click', () => previewSeq(folderId, e));
    if (writable) row.querySelector('.edit').addEventListener('click', () => openSeqDialog(e));
    if (permitted(folders.get(folderId), 'CONFIGURE')) row.querySelector('.del').addEventListener('click', () => deleteSeq(folderId, e));
    list.appendChild(row);
  });
}

async function openSeqDialog(entry) {
  editingSeqEntry = entry || null;
  seqDialogSteps = entry ? (entry.steps || []).map(s => ({ ...s })) : [];

  document.getElementById('seq-dialog-title').textContent = entry ? 'シーケンスを編集' : '新規シーケンス';
  document.getElementById('seq-name').value = entry ? (entry.displayName || '') : '';
  document.getElementById('seq-error').hidden = true;

  // フォルダ内の音声・TTS を取得してドロップダウン用リストを構築
  const [audioRes, ttsRes] = await Promise.all([
    api('GET', '/library/' + currentId + '/audio'),
    api('GET', '/library/' + currentId + '/tts')
  ]);
  seqAvailableItems = [];
  if (audioRes && audioRes.ok) {
    (await audioRes.json()).forEach(a =>
      seqAvailableItems.push({
        ref: 'lib:' + currentId + '/audio/' + a.id,
        displayName: a.displayName, type: 'audio'
      }));
  }
  if (ttsRes && ttsRes.ok) {
    (await ttsRes.json()).forEach(t =>
      seqAvailableItems.push({
        ref: 'lib:' + currentId + '/tts/' + t.id,
        displayName: t.displayName, type: 'tts'
      }));
  }

  renderSeqSteps();
  document.getElementById('seq-overlay').hidden = false;
}

function renderSeqSteps() {
  const container = document.getElementById('seq-steps');
  container.innerHTML = '';
  if (seqDialogSteps.length === 0) {
    container.innerHTML = '<p class="hint" style="margin:8px 0">ステップがありません。「＋ ステップを追加」で追加してください。</p>';
    return;
  }

  const audioOpts = seqAvailableItems.filter(it => it.type === 'audio');
  const ttsOpts   = seqAvailableItems.filter(it => it.type === 'tts');

  seqDialogSteps.forEach((step, i) => {
    let opts = `<option value="">── 選択してください ──</option>`;
    if (audioOpts.length > 0) {
      opts += `<optgroup label="音声ファイル">`;
      audioOpts.forEach(it => {
        const selected = it.ref === step.audioRef;
        opts += `<option value="${esc(it.ref)}"${selected ? ' selected' : ''}>${esc(it.displayName)}</option>`;
      });
      opts += `</optgroup>`;
    }
    if (ttsOpts.length > 0) {
      opts += `<optgroup label="TTS セリフ">`;
      ttsOpts.forEach(it => {
        const selected = it.ref === step.audioRef;
        opts += `<option value="${esc(it.ref)}"${selected ? ' selected' : ''}>${esc(it.displayName)}</option>`;
      });
      opts += `</optgroup>`;
    }

    const row = document.createElement('div');
    row.className = 'seq-step-row';
    row.innerHTML = `
      <div class="seq-step-header">
        <span class="seq-step-num">${i + 1}</span>
        <select class="input seq-audio-sel">${opts}</select>
        <button class="btn-icon" title="上へ" ${i === 0 ? 'disabled' : ''}>▲</button>
        <button class="btn-icon" title="下へ" ${i === seqDialogSteps.length - 1 ? 'disabled' : ''}>▼</button>
        <button class="btn-icon del" title="削除">✕</button>
      </div>
      <div class="seq-step-meta">
        <label class="seq-delay-label">遅延
          <input type="number" class="input seq-delay" min="0" value="${step.delayTicks || 0}">
          <span>ticks</span>
        </label>
        <input type="text" class="input seq-label-inp" placeholder="ラベル（省略可）" value="${esc(step.label || '')}">
      </div>`;

    const btns = row.querySelectorAll('.seq-step-header .btn-icon');
    btns[0].addEventListener('click', () => { syncSeqStepsFromDom(); moveSeqStep(i, -1); });
    btns[1].addEventListener('click', () => { syncSeqStepsFromDom(); moveSeqStep(i, +1); });
    btns[2].addEventListener('click', () => { syncSeqStepsFromDom(); removeSeqStep(i); });
    container.appendChild(row);
  });
}

function syncSeqStepsFromDom() {
  seqDialogSteps = Array.from(document.querySelectorAll('#seq-steps .seq-step-row')).map(row => ({
    audioRef:   row.querySelector('.seq-audio-sel').value,
    delayTicks: parseInt(row.querySelector('.seq-delay').value) || 0,
    label:      row.querySelector('.seq-label-inp').value.trim()
  }));
}

function addSeqStep() {
  syncSeqStepsFromDom();
  seqDialogSteps.push({ audioRef: '', delayTicks: 0, label: '' });
  renderSeqSteps();
}

function moveSeqStep(i, dir) {
  const j = i + dir;
  if (j < 0 || j >= seqDialogSteps.length) return;
  [seqDialogSteps[i], seqDialogSteps[j]] = [seqDialogSteps[j], seqDialogSteps[i]];
  renderSeqSteps();
}

function removeSeqStep(i) {
  seqDialogSteps.splice(i, 1);
  renderSeqSteps();
}

function closeSeqDialog() {
  document.getElementById('seq-overlay').hidden = true;
  editingSeqEntry = null;
  seqDialogSteps = [];
}

async function saveSeq() {
  const name = document.getElementById('seq-name').value.trim();
  if (!name) { seqError('表示名を入力してください。'); return; }

  const steps = Array.from(document.querySelectorAll('#seq-steps .seq-step-row')).map(row => ({
    audioRef:   row.querySelector('.seq-audio-sel').value,
    delayTicks: parseInt(row.querySelector('.seq-delay').value) || 0,
    label:      row.querySelector('.seq-label-inp').value.trim()
  }));

  const payload = { displayName: name, steps };
  const btn = document.getElementById('btn-seq-save');
  btn.disabled = true;
  try {
    let res;
    if (editingSeqEntry) {
      res = await api('PATCH', '/library/' + currentId + '/sequences/' + editingSeqEntry.id, payload);
    } else {
      res = await api('POST', '/library/' + currentId + '/sequences', payload);
    }
    if (!res) return;
    if (!res.ok) {
      const e = await res.json().catch(() => ({}));
      seqError(e.error || '保存に失敗しました。');
      return;
    }
    closeSeqDialog();
    loadSequences(currentId);
  } finally {
    btn.disabled = false;
  }
}

function seqError(msg) {
  const el = document.getElementById('seq-error');
  el.textContent = msg; el.hidden = false;
}

async function deleteSeq(folderId, entry) {
  if (!confirm(`「${entry.displayName}」を削除しますか？`)) return;
  const res = await api('DELETE', '/library/' + folderId + '/sequences/' + entry.id);
  if (res && res.ok) loadSequences(folderId);
}

// ── スピーカー割り当てダイアログ ──────────────────────────
let assignRef  = null;
let assignName = '';

async function openAssignDialog(ref, name) {
  assignRef  = ref;
  assignName = name;
  document.getElementById('assign-audio-name').textContent = name;
  document.getElementById('assign-error').hidden = true;
  document.getElementById('assign-list').innerHTML = '<p class="hint">読み込み中...</p>';
  document.getElementById('assign-overlay').hidden = false;

  const res = await api('GET', '/blocks/speakers');
  if (!res || !res.ok) {
    document.getElementById('assign-list').innerHTML = '<p class="hint" style="color:var(--danger)">スピーカー一覧の取得に失敗しました。</p>';
    return;
  }
  const speakers = await res.json();
  renderAssignList(speakers);
}

function renderAssignList(speakers) {
  const list = document.getElementById('assign-list');
  if (speakers.length === 0) {
    list.innerHTML = '<p class="hint">設定済みのスピーカーがありません。<br>インゲームで Speaker Block を右クリックして一度設定を保存してください。</p>';
    return;
  }
  list.innerHTML = '';
  speakers.forEach(sp => {
    const row = document.createElement('div');
    row.className = 'audio-row';
    const posLabel = `${sp.x}, ${sp.y}, ${sp.z}`;
    const label    = sp.displayName || `${sp.dim} (${posLabel})`;
    const audioLabel = sp.audioDisplayName || (sp.audioRef ? '(不明)' : '（未設定）');
    row.innerHTML = `
      <div class="audio-info">
        <div class="audio-name">${esc(label)}</div>
        <div class="audio-meta">${esc(sp.dim)} (${esc(posLabel)}) ・ 現在: ${esc(audioLabel)}</div>
      </div>
      <button class="btn btn-primary btn-sm">割り当て</button>`;
    row.querySelector('button').addEventListener('click', () => assignToSpeaker(sp));
    list.appendChild(row);
  });
}

async function assignToSpeaker(sp) {
  const errEl = document.getElementById('assign-error');
  errEl.hidden = true;
  const res = await api('POST', '/blocks/speakers/assign', {
    dim: sp.dim, x: sp.x, y: sp.y, z: sp.z,
    audioRef: assignRef,
    trackTitle: '', subtitle: ''
  });
  if (!res) return;
  if (!res.ok) {
    const e = await res.json().catch(() => ({}));
    errEl.textContent = e.error || '割り当てに失敗しました。';
    errEl.hidden = false;
    return;
  }
  closeAssignDialog();
}

function closeAssignDialog() {
  document.getElementById('assign-overlay').hidden = true;
  assignRef = null;
}

// ── スピーカー管理パネル ────────────────────────────────────
let speakersCache = [];   // 最後に取得したスピーカー一覧

async function openSpeakersPanel() {
  document.getElementById('speakers-overlay').hidden = false;
  document.getElementById('speakers-empty').hidden = true;
  document.getElementById('speakers-list').innerHTML = '<p class="hint">読み込み中...</p>';
  await refreshSpeakersPanel();
}

async function refreshSpeakersPanel() {
  const res = await api('GET', '/blocks/speakers');
  if (!res || !res.ok) {
    document.getElementById('speakers-list').innerHTML = '<p class="hint" style="color:var(--danger)">取得に失敗しました。</p>';
    return;
  }
  speakersCache = await res.json();
  renderSpeakerList(speakersCache);
}

function renderSpeakerList(speakers) {
  const list  = document.getElementById('speakers-list');
  const empty = document.getElementById('speakers-empty');
  list.innerHTML = '';
  if (speakers.length === 0) {
    empty.hidden = false;
    return;
  }
  empty.hidden = true;

  speakers.forEach(sp => {
    const posLabel = `${sp.x}, ${sp.y}, ${sp.z}`;
    const nameText = sp.displayName || '';
    const audioLabel = sp.audioDisplayName || (sp.audioRef ? '(不明)' : '（未設定）');

    const row = document.createElement('div');
    row.className = 'audio-row';
    row.innerHTML = `
      <div class="audio-info sp-info">
        <div class="sp-name-row">
          <span class="audio-name sp-name-text">${esc(nameText || `${sp.dim} (${posLabel})`)}</span>
          <input class="input sp-name-input" type="text" value="${esc(nameText)}" placeholder="スピーカー名" hidden>
          <button class="btn-icon sp-edit-btn" title="名前を変更">✎</button>
          <button class="btn-icon sp-save-btn" title="保存" hidden>✓</button>
          <button class="btn-icon sp-cancel-btn" title="キャンセル" hidden>✕</button>
        </div>
        <div class="audio-meta">${esc(sp.dim)} (${esc(posLabel)})</div>
        <div class="audio-meta sp-audio-label">音声: <strong>${esc(audioLabel)}</strong></div>
      </div>
      <button class="btn btn-primary btn-sm sp-pick-btn">音声を選ぶ</button>`;

    const nameText2 = row.querySelector('.sp-name-text');
    const nameInput = row.querySelector('.sp-name-input');
    const editBtn   = row.querySelector('.sp-edit-btn');
    const saveBtn   = row.querySelector('.sp-save-btn');
    const cancelBtn = row.querySelector('.sp-cancel-btn');

    editBtn.addEventListener('click', () => {
      nameText2.hidden = true;
      editBtn.hidden   = true;
      nameInput.hidden = false;
      saveBtn.hidden   = false;
      cancelBtn.hidden = false;
      nameInput.focus();
      nameInput.select();
    });
    cancelBtn.addEventListener('click', () => {
      nameInput.hidden = true;
      saveBtn.hidden   = true;
      cancelBtn.hidden = true;
      nameText2.hidden = false;
      editBtn.hidden   = false;
    });
    saveBtn.addEventListener('click', () => saveSpeakerName(sp, nameInput.value.trim(), row));
    nameInput.addEventListener('keydown', e => {
      if (e.key === 'Enter') saveSpeakerName(sp, nameInput.value.trim(), row);
      if (e.key === 'Escape') cancelBtn.click();
    });

    row.querySelector('.sp-pick-btn').addEventListener('click', () => openPickerForSpeaker(sp));
    list.appendChild(row);
  });
}

async function saveSpeakerName(sp, name, rowEl) {
  const res = await api('POST', '/blocks/speakers/rename', { dim: sp.dim, x: sp.x, y: sp.y, z: sp.z, name });
  if (!res || !res.ok) return;
  sp.displayName = name;
  const posLabel  = `${sp.x}, ${sp.y}, ${sp.z}`;
  const nameText2 = rowEl.querySelector('.sp-name-text');
  nameText2.textContent = name || `${sp.dim} (${posLabel})`;
  rowEl.querySelector('.sp-name-input').hidden = true;
  rowEl.querySelector('.sp-save-btn').hidden   = true;
  rowEl.querySelector('.sp-cancel-btn').hidden = true;
  nameText2.hidden = false;
  rowEl.querySelector('.sp-edit-btn').hidden = false;
}

// ── ライブラリピッカー ──────────────────────────────────────
let pickerSpeaker    = null;  // 割り当て先のスピーカー
let pickerFolderStack = [];   // [{id, displayName}]

function openPickerForSpeaker(sp) {
  pickerSpeaker     = sp;
  pickerFolderStack = [];
  document.getElementById('picker-speaker-name').textContent =
    sp.displayName || `${sp.dim} (${sp.x}, ${sp.y}, ${sp.z})`;
  document.getElementById('picker-overlay').hidden = false;
  renderPickerLevel();
}

function closePickerOverlay() {
  document.getElementById('picker-overlay').hidden = true;
  pickerSpeaker     = null;
  pickerFolderStack = [];
}

function renderPickerBreadcrumb() {
  const bc = document.getElementById('picker-breadcrumb');
  bc.innerHTML = '';
  const addCrumb = (label, depth) => {
    const sp = document.createElement('span');
    sp.className = 'crumb';
    sp.textContent = label;
    sp.addEventListener('click', () => {
      pickerFolderStack = pickerFolderStack.slice(0, depth);
      renderPickerLevel();
    });
    bc.appendChild(sp);
  };
  addCrumb('ライブラリ', 0);
  pickerFolderStack.forEach((f, i) => {
    const sep = document.createElement('span');
    sep.className = 'crumb-sep';
    sep.textContent = '/';
    bc.appendChild(sep);
    addCrumb(f.displayName, i + 1);
  });
}

function renderPickerLevel() {
  renderPickerBreadcrumb();

  const currentFolderEntry = pickerFolderStack.length > 0
    ? pickerFolderStack[pickerFolderStack.length - 1]
    : null;
  const currentFolderId = currentFolderEntry ? currentFolderEntry.id : null;

  const subFolders = currentFolderId
    ? childrenOf(currentFolderId)
    : topLevel();

  const grid = document.getElementById('picker-folder-grid');
  grid.innerHTML = '';
  subFolders.forEach(f => {
    const card = document.createElement('div');
    card.className = 'folder-card';
    card.innerHTML = `<div class="name">${esc(f.displayName)}</div>`;
    card.addEventListener('click', () => {
      pickerFolderStack.push({ id: f.id, displayName: f.displayName });
      renderPickerLevel();
    });
    grid.appendChild(card);
  });

  const audioListEl = document.getElementById('picker-audio-list');
  const emptyEl     = document.getElementById('picker-empty');
  audioListEl.innerHTML = '';

  if (!currentFolderId) {
    emptyEl.hidden = subFolders.length > 0;
    emptyEl.textContent = 'フォルダを選択してください。';
    return;
  }

  // フォルダ内の音声・TTS を取得してリスト表示
  Promise.all([
    api('GET', '/library/' + currentFolderId + '/audio'),
    api('GET', '/library/' + currentFolderId + '/tts')
  ]).then(async ([audioRes, ttsRes]) => {
    const audioEntries = (audioRes && audioRes.ok) ? await audioRes.json() : [];
    const ttsEntries   = (ttsRes   && ttsRes.ok)  ? await ttsRes.json()   : [];
    renderPickerEntries(currentFolderId, audioEntries, ttsEntries);
  });
}

function renderPickerEntries(folderId, audioEntries, ttsEntries) {
  const audioListEl = document.getElementById('picker-audio-list');
  const emptyEl     = document.getElementById('picker-empty');
  audioListEl.innerHTML = '';

  if (audioEntries.length === 0 && ttsEntries.length === 0) {
    emptyEl.hidden = false;
    emptyEl.textContent = 'このフォルダに音声がありません。';
    return;
  }
  emptyEl.hidden = true;

  const makePickerRow = (ref, displayName, meta) => {
    const row = document.createElement('div');
    row.className = 'audio-row';
    row.innerHTML = `
      <div class="audio-info">
        <div class="audio-name">${esc(displayName)}</div>
        <div class="audio-meta">${esc(meta)}</div>
      </div>
      <button class="btn btn-primary btn-sm">選択</button>`;
    row.querySelector('button').addEventListener('click', () => pickAudioForSpeaker(ref, displayName));
    return row;
  };

  if (audioEntries.length > 0) {
    const hdr = document.createElement('p');
    hdr.className = 'hint'; hdr.style.margin = '4px 0';
    hdr.textContent = '音声ファイル';
    audioListEl.appendChild(hdr);
    audioEntries.forEach(e => {
      audioListEl.appendChild(makePickerRow(
        'lib:' + folderId + '/audio/' + e.id,
        e.displayName,
        fmtDuration(e.durationTicks)
      ));
    });
  }
  if (ttsEntries.length > 0) {
    const hdr = document.createElement('p');
    hdr.className = 'hint'; hdr.style.margin = '8px 0 4px';
    hdr.textContent = 'TTS セリフ';
    audioListEl.appendChild(hdr);
    ttsEntries.forEach(e => {
      audioListEl.appendChild(makePickerRow(
        'lib:' + folderId + '/tts/' + e.id,
        e.displayName,
        `${esc(e.speakerName || e.speakerId)} ・ ${fmtDuration(e.durationTicks)}`
      ));
    });
  }
}

async function pickAudioForSpeaker(ref, displayName) {
  if (!pickerSpeaker) return;
  const sp = pickerSpeaker;
  const res = await api('POST', '/blocks/speakers/assign', {
    dim: sp.dim, x: sp.x, y: sp.y, z: sp.z,
    audioRef: ref,
    trackTitle: '', subtitle: ''
  });
  if (!res || !res.ok) return;
  const data = await res.json().catch(() => ({}));
  closePickerOverlay();
  // スピーカー管理パネルを更新
  sp.audioRef         = ref;
  sp.audioDisplayName = data.audioDisplayName || displayName;
  renderSpeakerList(speakersCache);
}
