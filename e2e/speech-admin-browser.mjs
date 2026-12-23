import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const TOKEN = 'speech-admin-browser';
const steps = [];

function log(message) {
  console.log(`[${TOKEN}] ${message}`);
}

async function step(name, fn) {
  const started = Date.now();
  log(`START ${name}`);
  await fn();
  const ms = Date.now() - started;
  steps.push({ name, ms });
  log(`PASS  ${name} (${ms}ms)`);
}

function findBrowser() {
  const candidates = [
    process.env.ABS_BROWSER_PATH,
    'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
    'C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe',
    'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
    'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe',
    '/usr/bin/google-chrome',
    '/usr/bin/google-chrome-stable',
    '/usr/bin/chromium',
    '/usr/bin/chromium-browser',
    '/snap/bin/chromium',
    '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
  ].filter(Boolean);
  const found = candidates.find(candidate => fs.existsSync(candidate));
  if (!found) throw new Error('No Chromium/Chrome/Edge executable found. Set ABS_BROWSER_PATH.');
  return found;
}

function startFixture(env) {
  return new Promise((resolve, reject) => {
    const gradleArgs = [':permissions-addon:speechBrowserFixture', '--no-daemon', '-q'];
    const child = process.platform === 'win32'
      ? spawn(process.env.ComSpec || 'cmd.exe',
        ['/d', '/s', '/c', `gradlew.bat ${gradleArgs.join(' ')}`],
        { cwd: ROOT, env, stdio: ['ignore', 'pipe', 'pipe'], windowsVerbatimArguments: true })
      : spawn('./gradlew', gradleArgs, {
        cwd: ROOT, env, stdio: ['ignore', 'pipe', 'pipe']
      });
    let stdout = '';
    let stderr = '';
    let settled = false;
    const timer = setTimeout(() => {
      if (settled) return;
      settled = true;
      reject(new Error(`Timed out waiting for fixture. stdout=${stdout}\nstderr=${stderr}`));
    }, 240000);
    child.stdout.on('data', chunk => {
      const text = chunk.toString();
      stdout += text;
      const match = stdout.match(/FIXTURE_READY port=(\d+)/);
      if (match && !settled) {
        settled = true;
        clearTimeout(timer);
        resolve({ child, port: Number(match[1]) });
      }
    });
    child.stderr.on('data', chunk => { stderr += chunk.toString(); });
    child.on('exit', code => {
      if (!settled) {
        settled = true;
        clearTimeout(timer);
        reject(new Error(`Fixture exited before ready with ${code}. stdout=${stdout}\nstderr=${stderr}`));
      }
    });
  });
}

function sleep(ms) {
  return new Promise(resolve => setTimeout(resolve, ms));
}

async function waitForFile(file, timeoutMs) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (fs.existsSync(file)) {
      const text = fs.readFileSync(file, 'utf8').trim();
      if (text) return text;
    }
    await sleep(50);
  }
  throw new Error(`Timed out waiting for ${file}`);
}

async function launchBrowser(browserPath) {
  const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'abs-browser-'));
  const args = [
    '--headless=new',
    '--disable-gpu',
    '--no-sandbox',
    '--disable-dev-shm-usage',
    '--mute-audio',
    '--autoplay-policy=no-user-gesture-required',
    '--no-first-run',
    '--no-default-browser-check',
    '--disable-background-networking',
    '--disable-component-update',
    '--window-size=1440,1200',
    '--remote-debugging-port=0',
    `--user-data-dir=${profile}`,
    'about:blank'
  ];
  const child = spawn(browserPath, args, { stdio: ['ignore', 'ignore', 'pipe'] });
  let stderr = '';
  child.stderr.on('data', chunk => { stderr += chunk.toString(); });
  const activePort = await waitForFile(path.join(profile, 'DevToolsActivePort'), 20000);
  const port = Number(activePort.split(/\r?\n/)[0]);
  if (!Number.isInteger(port) || port <= 0) throw new Error(`Invalid DevTools port: ${activePort}`);
  let target;
  const deadline = Date.now() + 15000;
  while (Date.now() < deadline) {
    try {
      const response = await fetch(`http://127.0.0.1:${port}/json/list`);
      if (response.ok) {
        const list = await response.json();
        target = list.find(item => item.type === 'page' && item.webSocketDebuggerUrl);
        if (target) break;
      }
    } catch (_) { /* retry */ }
    await sleep(100);
  }
  if (!target) throw new Error(`No page target. browser stderr=${stderr}`);
  return { child, profile, port, wsUrl: target.webSocketDebuggerUrl };
}

class Cdp {
  constructor(url) {
    this.url = url;
    this.nextId = 1;
    this.pending = new Map();
    this.listeners = new Map();
    this.exceptions = [];
  }

  async connect() {
    this.ws = new WebSocket(this.url);
    await new Promise((resolve, reject) => {
      this.ws.addEventListener('open', resolve, { once: true });
      this.ws.addEventListener('error', event => reject(new Error(`WebSocket error: ${event.message || ''}`)), { once: true });
    });
    this.ws.addEventListener('message', event => {
      const message = JSON.parse(String(event.data));
      if (message.id) {
        const pending = this.pending.get(message.id);
        if (!pending) return;
        this.pending.delete(message.id);
        if (message.error) pending.reject(new Error(`${pending.method}: ${message.error.message}`));
        else pending.resolve(message.result || {});
        return;
      }
      if (message.method === 'Runtime.exceptionThrown') {
        const details = message.params?.exceptionDetails;
        this.exceptions.push(details?.exception?.description || details?.text || 'unknown exception');
      }
      const callbacks = this.listeners.get(message.method) || [];
      callbacks.forEach(callback => callback(message.params));
    });
    await this.send('Page.enable');
    await this.send('Runtime.enable');
    await this.send('Log.enable');
    await this.send('Emulation.setDeviceMetricsOverride', {
      width: 1440, height: 1200, deviceScaleFactor: 1, mobile: false
    });
    await this.send('Page.addScriptToEvaluateOnNewDocument', {
      source: `(() => {
        const probe = { plays: 0, pauses: 0, revokes: 0, playSources: [], pauseSources: [], revokeUrls: [], fetches: [], abortedFetches: [] };
        window.__browserProbe = probe;
        const originalFetch = window.fetch;
        window.fetch = function(input, init) {
          let url = typeof input === 'string' ? input : input?.url;
          try {
            const parsed = new URL(url, location.href);
            url = parsed.pathname + parsed.search;
          } catch (_) { /* keep raw url */ }
          const entry = { url: String(url), aborted: false };
          probe.fetches.push(entry);
          const signal = init?.signal;
          if (signal) {
            if (signal.aborted) {
              entry.aborted = true;
              probe.abortedFetches.push(entry.url);
            } else {
              signal.addEventListener('abort', () => {
                if (!entry.aborted) {
                  entry.aborted = true;
                  probe.abortedFetches.push(entry.url);
                }
              }, { once: true });
            }
          }
          return originalFetch.apply(this, arguments);
        };
        const originalPlay = HTMLMediaElement.prototype.play;
        HTMLMediaElement.prototype.play = function() {
          probe.plays++;
          probe.playSources.push(this.src);
          const result = originalPlay.apply(this, arguments);
          if (result && result.catch) result.catch(() => {});
          return result;
        };
        const originalPause = HTMLMediaElement.prototype.pause;
        HTMLMediaElement.prototype.pause = function() {
          probe.pauses++;
          probe.pauseSources.push(this.src);
          return originalPause.apply(this, arguments);
        };
        const originalRevoke = URL.revokeObjectURL;
        URL.revokeObjectURL = function(url) {
          probe.revokes++;
          probe.revokeUrls.push(String(url));
          return originalRevoke.apply(this, arguments);
        };
      })();`
    });
  }

  send(method, params = {}) {
    const id = this.nextId++;
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject, method });
      this.ws.send(JSON.stringify({ id, method, params }));
    });
  }

  async evaluate(expression) {
    const result = await this.send('Runtime.evaluate', {
      expression,
      awaitPromise: true,
      returnByValue: true
    });
    if (result.exceptionDetails) {
      const detail = result.exceptionDetails.exception?.description || result.exceptionDetails.text;
      throw new Error(`Page evaluation failed: ${detail}\n${expression}`);
    }
    return result.result?.value;
  }

  close() {
    try { this.ws?.close(); } catch (_) { /* ignore */ }
  }
}

function decodeJsonResponse(text) {
  try { return JSON.parse(text); } catch (_) { return null; }
}

async function main() {
  const env = { ...process.env };
  if (process.env.ABS_JAVA17_HOME) env.JAVA_HOME = process.env.ABS_JAVA17_HOME;

  log('starting fixture');
  const fixture = await startFixture(env);
  const base = `http://127.0.0.1:${fixture.port}`;
  const browserPath = findBrowser();
  log(`fixture ready on ${base}; browser=${browserPath}`);
  const browser = await launchBrowser(browserPath);
  const cdp = new Cdp(browser.wsUrl);
  let dialogFailure = null;

  try {
    await cdp.connect();

    const evaluate = expression => cdp.evaluate(expression);
    const waitFor = async (expression, description, timeout = 10000) => {
      const deadline = Date.now() + timeout;
      let lastError = null;
      while (Date.now() < deadline) {
        try {
          const value = await evaluate(`(() => { try { return Boolean(${expression}); } catch (_) { return false; } })()`);
          if (value) return;
        } catch (error) {
          lastError = error;
        }
        await sleep(50);
      }
      throw new Error(`Timed out waiting for ${description}${lastError ? `: ${lastError.message}` : ''}`);
    };
    const textOf = async selector => {
      const value = await evaluate(`(() => { const el = document.querySelector(${JSON.stringify(selector)}); return el ? el.textContent : null; })()`);
      return value || '';
    };
    const count = selector => evaluate(`document.querySelectorAll(${JSON.stringify(selector)}).length`);
    const exists = selector => evaluate(`Boolean(document.querySelector(${JSON.stringify(selector)}))`);
    const valueOf = selector => evaluate(`(() => { const el = document.querySelector(${JSON.stringify(selector)}); return el ? el.value : null; })()`);
    const click = async selector => {
      const rect = await evaluate(`(() => {
        const el = document.querySelector(${JSON.stringify(selector)});
        if (!el) throw new Error('missing element: ' + ${JSON.stringify(selector)});
        if (el.disabled) throw new Error('disabled element: ' + ${JSON.stringify(selector)});
        el.scrollIntoView({ block: 'center', inline: 'center' });
        const rect = el.getBoundingClientRect();
        if (rect.width <= 0 || rect.height <= 0) throw new Error('invisible element: ' + ${JSON.stringify(selector)});
        return { x: rect.left + rect.width / 2, y: rect.top + rect.height / 2 };
      })()`);
      await cdp.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: rect.x, y: rect.y });
      await cdp.send('Input.dispatchMouseEvent', {
        type: 'mousePressed', x: rect.x, y: rect.y, button: 'left', clickCount: 1
      });
      await cdp.send('Input.dispatchMouseEvent', {
        type: 'mouseReleased', x: rect.x, y: rect.y, button: 'left', clickCount: 1
      });
    };
    const fill = (selector, value) => evaluate(`(() => {
      const el = document.querySelector(${JSON.stringify(selector)});
      if (!el) throw new Error('missing input: ' + ${JSON.stringify(selector)});
      if (el.disabled) throw new Error('disabled input: ' + ${JSON.stringify(selector)});
      const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      const setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
      setter.call(el, ${JSON.stringify(value)});
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
      el.focus();
      return el.value;
    })()`);
    const selectValue = (selector, value) => evaluate(`(() => {
      const el = document.querySelector(${JSON.stringify(selector)});
      if (!el) throw new Error('missing select: ' + ${JSON.stringify(selector)});
      el.value = ${JSON.stringify(value)};
      if (el.value !== ${JSON.stringify(value)}) throw new Error('option not found: ' + ${JSON.stringify(value)});
      el.dispatchEvent(new Event('change', { bubbles: true }));
      return el.value;
    })()`);
    const go = async url => {
      await cdp.send('Page.navigate', { url });
      await waitFor(`document.readyState === 'complete'`, `load ${url}`);
    };
    const login = async player => {
      await go(`${base}/__fixture/login?player=${encodeURIComponent(player)}`);
      await waitFor(
        `document.querySelector('#player-name') && !document.querySelector('#player-name').textContent.includes('読み込み中') && document.querySelector('#btn-speech-admin') && !document.querySelector('#btn-speech-admin').hidden && document.querySelector('#btn-org-admin') && !document.querySelector('#btn-org-admin').hidden`,
        `login ${player}`
      );
    };
    const fixtureJson = async pathname => {
      const response = await fetch(`${base}${pathname}`);
      const text = await response.text();
      if (!response.ok) throw new Error(`Fixture ${pathname} -> ${response.status}: ${text}`);
      return decodeJsonResponse(text);
    };
    const fixtureAction = async (name, params = {}) => {
      const query = new URLSearchParams({ name, ...params });
      const response = await fetch(`${base}/__fixture/action?${query.toString()}`, { method: 'POST' });
      const text = await response.text();
      if (!response.ok) throw new Error(`Fixture action ${name} -> ${response.status}: ${text}`);
      return decodeJsonResponse(text);
    };
    const clearRequests = () => fixtureAction('clearRequests');
    const fixtureRequests = async () => (await fixtureJson('/__fixture/requests')).requests;
    const browserFetch = async (pathname, method = 'GET', body) => {
      const expression = `(async () => {
        const headers = { 'Content-Type': 'application/json' };
        if (${JSON.stringify(method)} !== 'GET') headers['X-ABS-CSRF'] = '1';
        const response = await fetch(${JSON.stringify(pathname)}, {
          method: ${JSON.stringify(method)}, headers,
          body: ${body === undefined ? 'undefined' : JSON.stringify(JSON.stringify(body))},
          credentials: 'same-origin'
        });
        return { status: response.status, text: await response.text() };
      })()`;
      return evaluate(expression);
    };

    const READY_EXPR = `(() => {
      const overlay = document.getElementById('speech-admin-overlay');
      if (!overlay || overlay.hidden) return false;
      if (!document.getElementById('speech-scope').value) return false;
      const cat = document.getElementById('speech-catalog-list');
      const pron = document.getElementById('pronunciation-list');
      if (!cat || !pron) return false;
      if (cat.textContent.includes('読み込み中...') || pron.textContent.includes('読み込み中...')) return false;
      const catReady = cat.querySelectorAll('.admin-row').length > 0 || !document.getElementById('speech-catalog-empty').hidden;
      const pronReady = pron.querySelectorAll('.admin-row').length > 0 || !document.getElementById('pronunciation-empty').hidden;
      return catReady && pronReady;
    })()`;
    const waitSpeechReady = async expectedScope => {
      await waitFor(`${READY_EXPR}${expectedScope ? ` && document.getElementById('speech-scope').value === ${JSON.stringify(expectedScope)}` : ''}`,
        `speech admin ready ${expectedScope || ''}`);
    };
    const openSpeechAdmin = async (scope = null) => {
      await click('#btn-speech-admin');
      await waitSpeechReady();
      if (scope) {
        const current = await valueOf('#speech-scope');
        if (current !== scope) {
          await selectValue('#speech-scope', scope);
          await waitSpeechReady(scope);
        }
      }
    };
    const switchScope = async scope => {
      await selectValue('#speech-scope', scope);
      await waitSpeechReady(scope);
    };
    const closeSpeechAdmin = async () => {
      await click('#btn-speech-admin-close');
      await waitFor(`document.getElementById('speech-admin-overlay').hidden === true`, 'admin overlay closed');
    };
    const catalogRow = semanticId => `#speech-catalog-list .admin-row[data-semantic-id="${semanticId}"]`;
    const pronRow = (semanticId, locale = 'ja-JP') =>
      `#pronunciation-list .admin-row[data-semantic-id="${semanticId}"][data-locale="${locale}"]`;
    const inRow = (row, selector) => `${row} ${selector}`;
    const waitRowContains = (row, text, description) => waitFor(
      `(() => { const el = document.querySelector(${JSON.stringify(row)}); return el && el.textContent.includes(${JSON.stringify(text)}); })()`,
      description || `${row} contains ${text}`
    );
    const scopeOptions = () => evaluate(`Array.from(document.querySelectorAll('#speech-scope option')).map(o => o.value)`);
    const catalogIds = () => evaluate(`Array.from(document.querySelectorAll('#speech-catalog-list .admin-row')).map(r => r.dataset.semanticId)`);
    const pronIds = () => evaluate(`Array.from(document.querySelectorAll('#pronunciation-list .admin-row')).map(r => r.dataset.semanticId)`);
    const probe = () => evaluate(`window.__browserProbe`);
    const errorText = () => textOf('#speech-admin-error');
    const pronErrorText = () => textOf('#pronunciation-error');
    const waitNoException = () => {
      if (cdp.exceptions.length > 0) {
        throw new Error(`Uncaught page exceptions:\n${cdp.exceptions.join('\n---\n')}`);
      }
    };

    await step('static Library and existing TTS WebUI still render and open dialogs', async () => {
      await login('viewer');
      await waitFor(`document.getElementById('current-title')?.textContent === 'マイライブラリ'`, 'library root');
      await waitFor(`document.getElementById('audio-list')?.textContent.includes('静的サンプル')`, 'static audio row');
      await waitFor(`document.getElementById('tts-list')?.textContent.includes('既存TTS')`, 'existing TTS row');
      await waitFor(`document.querySelector('#btn-new-tts') && !document.querySelector('#btn-new-tts').disabled`, 'TTS button enabled');
      await click('#btn-new-tts');
      await waitFor(`!document.getElementById('tts-overlay').hidden`, 'TTS dialog open');
      await waitFor(`document.querySelectorAll('#tts-engine option').length > 0`, 'TTS engines populated');
      await assertTtsDialog();
      await click('#btn-tts-cancel');
      await waitFor(`document.getElementById('tts-overlay').hidden`, 'TTS dialog closed');
      assert.equal(await evaluate(`document.getElementById('btn-speech-admin').hidden`), false,
        'non-OP viewer can see the speech admin button');
      async function assertTtsDialog() {
        const speakers = await evaluate(`Array.from(document.querySelectorAll('#tts-speaker option')).map(o => o.textContent)`);
        assert.ok(speakers.includes('ずんだもん'), `existing TTS speaker option: ${speakers}`);
        assert.equal(await count('#tts-params input[type=range]'), 1, 'existing TTS parameter row');
      }
    });

    await step('Viewer, Editor, Reviewer, Combined, Manager and OP receive server-filtered actions', async () => {
      await login('viewer');
      await openSpeechAdmin('org.company_a');
      assert.deepEqual(await scopeOptions(), ['public', 'org.company_a']);
      assert.deepEqual(await catalogIds(), ['org.company_a:cat.approved']);
      assert.deepEqual(await pronIds(), ['org.company_a:pron.approved']);
      assert.equal(await count('[data-speech-action="catalog-approve"]'), 0);
      assert.equal(await count('.speech-history-btn'), 0);
      assert.equal(await count('.pronunciation-edit-btn'), 0);
      assert.equal(await exists('#btn-new-pronunciation:not([hidden])'), false);
      assert.equal(await evaluate(`document.getElementById('speech-catalog-revision').textContent`), '');
      assert.equal(await evaluate(`document.getElementById('pronunciation-revision').textContent`), '');
      await closeSpeechAdmin();

      await login('editor');
      await openSpeechAdmin('org.company_a');
      assert.deepEqual((await catalogIds()).sort(), ['org.company_a:cat.approved']);
      assert.deepEqual((await pronIds()).sort(), ['org.company_a:pron.approved', 'org.company_a:pron.draft', 'org.company_a:pron.needs']);
      assert.ok(await exists(inRow(pronRow('org.company_a:pron.draft'), '.pronunciation-edit-btn')));
      assert.ok(await exists(inRow(pronRow('org.company_a:pron.draft'), '.pronunciation-submit-btn')));
      assert.ok(await exists(inRow(pronRow('org.company_a:pron.needs'), '.pronunciation-edit-btn')));
      assert.equal(await exists(inRow(pronRow('org.company_a:pron.needs'), '.pronunciation-submit-btn')), false);
      assert.equal(await count('[data-speech-action="pronunciation-approve"]'), 0);
      assert.equal(await count('.speech-history-btn'), 0);
      assert.ok(await exists('#btn-new-pronunciation:not([hidden])'));
      await closeSpeechAdmin();

      await login('reviewer');
      await openSpeechAdmin('org.company_a');
      assert.deepEqual((await catalogIds()).sort(), ['org.company_a:cat.approved', 'org.company_a:cat.needs']);
      assert.equal(await exists(inRow(catalogRow('org.company_a:cat.approved'), '[data-speech-action="catalog-approve"]')), false);
      assert.ok(await exists(inRow(catalogRow('org.company_a:cat.needs'), '[data-speech-action="catalog-approve"]')));
      assert.ok(await exists(inRow(catalogRow('org.company_a:cat.needs'), '[data-speech-action="catalog-reject"]')));
      assert.ok(await exists(inRow(catalogRow('org.company_a:cat.needs'), '.speech-history-btn')));
      assert.ok((await textOf(inRow(catalogRow('org.company_a:cat.needs'), '.speech-detail-grid'))).includes('Generation:'));
      assert.equal(await count('.pronunciation-edit-btn'), 0);
      assert.equal(await count('.pronunciation-submit-btn'), 0);
      assert.ok(await exists(inRow(pronRow('org.company_a:pron.needs'), '[data-speech-action="pronunciation-approve"]')));
      assert.ok(await exists(inRow(pronRow('org.company_a:pron.needs'), '[data-speech-action="pronunciation-reject"]')));
      assert.ok(await exists(inRow(pronRow('org.company_a:pron.needs'), '.speech-history-btn')));
      assert.equal(await exists(inRow(pronRow('org.company_a:pron.draft'), '[data-speech-action="pronunciation-approve"]')), false);
      assert.equal(await exists('#btn-new-pronunciation:not([hidden])'), false);
      await closeSpeechAdmin();

      await login('combined');
      await openSpeechAdmin('org.company_a');
      assert.ok(await exists(inRow(pronRow('org.company_a:pron.draft'), '.pronunciation-edit-btn')));
      assert.ok(await exists(inRow(pronRow('org.company_a:pron.draft'), '.pronunciation-submit-btn')));
      assert.ok(await exists(inRow(pronRow('org.company_a:pron.needs'), '.pronunciation-edit-btn')));
      assert.ok(await exists(inRow(pronRow('org.company_a:pron.needs'), '[data-speech-action="pronunciation-approve"]')));
      assert.ok(await exists(inRow(pronRow('org.company_a:pron.needs'), '.speech-history-btn')));
      await closeSpeechAdmin();

      await login('manager');
      await openSpeechAdmin('org.company_a');
      assert.ok(await exists(inRow(catalogRow('org.company_a:cat.needs'), '[data-speech-action="catalog-approve"]')));
      assert.ok(await exists(inRow(pronRow('org.company_a:pron.needs'), '.pronunciation-edit-btn')));
      assert.ok(await exists(inRow(pronRow('org.company_a:pron.needs'), '[data-speech-action="pronunciation-approve"]')));
      assert.ok(await exists('#btn-new-pronunciation:not([hidden])'));
      await closeSpeechAdmin();

      await login('op');
      await openSpeechAdmin('public');
      assert.deepEqual(await scopeOptions(), ['public', 'org.company_a', 'org.company_arch', 'org.company_b', 'org.company_empty']);
      assert.ok((await textOf('#speech-catalog-revision')).includes('Snapshot revision'));
      assert.ok((await textOf('#pronunciation-revision')).includes('Snapshot revision'));
      await switchScope('org.company_arch');
      assert.deepEqual(await catalogIds(), ['org.company_arch:cat.approved']);
      assert.deepEqual(await pronIds(), ['org.company_arch:pron.approved']);
      assert.equal(await count('[data-speech-action="catalog-approve"]'), 0);
      assert.equal(await count('.pronunciation-edit-btn'), 0);
      assert.equal(await count('.pronunciation-submit-btn'), 0);
      assert.equal(await count('[data-speech-action="pronunciation-approve"]'), 0);
      assert.equal(await exists('#btn-new-pronunciation:not([hidden])'), false);
      await switchScope('org.company_empty');
      assert.deepEqual(await catalogIds(), []);
      assert.deepEqual(await pronIds(), []);
      assert.ok(await exists('#btn-new-pronunciation:not([hidden])'));
      await closeSpeechAdmin();
    });

    await step('another organization is hidden and non-interfering; Public and ARCHIVED stay restricted', async () => {
      await login('editor_b');
      await openSpeechAdmin('public');
      assert.deepEqual(await scopeOptions(), ['public', 'org.company_b']);
      assert.equal((await catalogIds()).includes('org.company_a:cat.approved'), false);
      await switchScope('org.company_b');
      assert.deepEqual((await catalogIds()).sort(), ['org.company_b:cat.approved']);
      assert.deepEqual((await pronIds()).sort(), ['org.company_b:pron.draft']);
      assert.equal(await exists('#btn-new-pronunciation:not([hidden])'), true);
      const html = await evaluate(`document.body.textContent`);
      assert.equal(html.includes('org.company_a:'), false);
      const fetchResult = await browserFetch('/api/speech/catalog?scope=org.company_a');
      assert.equal(fetchResult.status, 200);
      assert.deepEqual(JSON.parse(fetchResult.text).entries, []);
      await closeSpeechAdmin();

      await login('viewer');
      await openSpeechAdmin('public');
      assert.deepEqual((await catalogIds()).sort(), ['public:cat.approved']);
      assert.deepEqual((await pronIds()).sort(), ['public:pron.approved']);
      assert.equal(await count('.pronunciation-edit-btn'), 0);
      assert.equal(await exists('#btn-new-pronunciation:not([hidden])'), false);
      await closeSpeechAdmin();

      await login('public_editor');
      await openSpeechAdmin('public');
      assert.deepEqual(await scopeOptions(), ['public']);
      assert.deepEqual((await pronIds()).sort(), ['public:pron.approved', 'public:pron.draft']);
      assert.ok(await exists(inRow(pronRow('public:pron.draft'), '.pronunciation-edit-btn')));
      assert.ok(await exists(inRow(pronRow('public:pron.draft'), '.pronunciation-submit-btn')));
      assert.ok(await exists('#btn-new-pronunciation:not([hidden])'));
      await closeSpeechAdmin();

      await login('reviewer_arch');
      await openSpeechAdmin('org.company_arch');
      assert.deepEqual((await catalogIds()).sort(), ['org.company_arch:cat.approved']);
      assert.deepEqual((await pronIds()).sort(), ['org.company_arch:pron.approved']);
      assert.equal(await count('[data-speech-action="catalog-approve"]'), 0);
      assert.equal(await count('.pronunciation-edit-btn'), 0);
      assert.equal(await count('[data-speech-action="pronunciation-approve"]'), 0);
      assert.equal(await exists('#btn-new-pronunciation:not([hidden])'), false);
      assert.ok((await textOf('#speech-scope-note')).includes('アーカイブ'));
      const denied = await browserFetch('/api/speech/pronunciations?scope=org.company_arch', 'POST', {
        semanticId: 'org.company_arch:should.fail', locale: 'ja-JP', displayText: '不可',
        reading: 'ふか', strategy: 'PHRASE_DICTIONARY', providerNotation: '', providerOverrides: {},
        revision: 1, scope: 'org.company_arch'
      });
      assert.equal(denied.status, 403, denied.text);
      await closeSpeechAdmin();
    });

    await step('authorized preview is lazy and released; unapproved preview is denied', async () => {
      await login('reviewer');
      await openSpeechAdmin('org.company_a');
      await clearRequests();
      assert.equal((await fixtureRequests()).filter(r => r.path.endsWith('/preview')).length, 0);
      assert.equal((await probe()).plays, 0);
      const previewButton = inRow(catalogRow('org.company_a:cat.approved'), '.speech-preview-btn');
      await click(previewButton);
      await waitFor(`window.__browserProbe.plays >= 1`, 'authorized preview play');
      let requests = await fixtureRequests();
      let previews = requests.filter(r => r.path.endsWith('/preview'));
      assert.equal(previews.length, 1, JSON.stringify(previews));
      assert.equal(previews[0].status, 200);
      await switchScope('public');
      let currentProbe = await probe();
      assert.ok(currentProbe.pauses >= 1, JSON.stringify(currentProbe));
      assert.ok(currentProbe.revokes >= 1, JSON.stringify(currentProbe));
      previews = (await fixtureRequests()).filter(r => r.path.endsWith('/preview'));
      assert.equal(previews.length, 1, 'scope switch must not prefetch new previews');

      await switchScope('org.company_a');
      const candidatePreview = inRow(catalogRow('org.company_a:cat.needs'), '.speech-preview-btn');
      assert.ok(await exists(candidatePreview));
      await click(candidatePreview);
      await waitFor(`window.__browserProbe.plays >= 2`, 'candidate preview play');
      previews = (await fixtureRequests()).filter(r => r.path.endsWith('/preview'));
      assert.equal(previews.length, 2);
      assert.equal(previews[1].status, 200);
      await closeSpeechAdmin();
      currentProbe = await probe();
      assert.ok(currentProbe.pauses >= 2, JSON.stringify(currentProbe));
      assert.ok(currentProbe.revokes >= 2, JSON.stringify(currentProbe));
      previews = (await fixtureRequests()).filter(r => r.path.endsWith('/preview'));
      assert.equal(previews.length, 2, 'closing admin must release preview without new fetches');

      await login('viewer');
      await openSpeechAdmin('org.company_a');
      assert.equal(await exists(catalogRow('org.company_a:cat.needs')), false);
      assert.equal(await exists(inRow(catalogRow('org.company_a:cat.approved'), '.speech-preview-btn')), true);
      const keyInfo = await fixtureAction('catalogKeyId', { semanticId: 'org.company_a:cat.needs' });
      await clearRequests();
      const denied = await browserFetch(`/api/speech/catalog/${keyInfo.keyId}/preview?scope=org.company_a`);
      assert.equal(denied.status, 404);
      const deniedRequests = (await fixtureRequests()).filter(r => r.path.endsWith('/preview'));
      assert.equal(deniedRequests.length, 1);
      assert.equal(deniedRequests[0].status, 404);
      assert.equal((await probe()).plays, 0, 'denied preview must not create playback');
      await closeSpeechAdmin();
    });

    await step('empty scope supports create/edit/submit/reject/approve and canonical IDs', async () => {
      await login('editor_empty');
      await openSpeechAdmin('org.company_empty');
      assert.deepEqual(await catalogIds(), []);
      assert.deepEqual(await pronIds(), []);
      assert.equal(await textOf('#pronunciation-empty'), '発音エントリがありません。');
      assert.ok(await exists('#btn-new-pronunciation:not([hidden])'));

      await click('#btn-new-pronunciation');
      await waitFor(`!document.getElementById('pronunciation-overlay').hidden`, 'new pronunciation dialog');
      assert.equal(await exists('#pronunciation-review-status'), false, 'review status selector must be removed');
      assert.equal(await valueOf('#pronunciation-semantic-id'), 'org.company_empty:');
      await fill('#pronunciation-semantic-id', 'org.company_empty: leading');
      await fill('#pronunciation-display-text', '検証');
      await fill('#pronunciation-reading', 'けんしょう');
      await click('#btn-pronunciation-save');
      await waitFor(`!document.getElementById('pronunciation-error').hidden`, 'noncanonical error');
      assert.ok((await pronErrorText()).includes('noncanonical'), await pronErrorText());
      assert.equal(await valueOf('#pronunciation-semantic-id'), 'org.company_empty: leading');
      assert.equal(await valueOf('#pronunciation-display-text'), '検証');
      await click('#btn-pronunciation-cancel');
      await waitFor(`document.getElementById('pronunciation-overlay').hidden`, 'closed noncanonical dialog');

      await click('#btn-new-pronunciation');
      await waitFor(`!document.getElementById('pronunciation-overlay').hidden`, 'new pronunciation dialog');
      await fill('#pronunciation-semantic-id', 'org.company_empty:station.new');
      await fill('#pronunciation-display-text', '新駅');
      await fill('#pronunciation-reading', 'しんえき');
      await selectValue('#pronunciation-strategy', 'PHRASE_DICTIONARY');
      await fill('#pronunciation-provider-notation', 'shin');
      await fill('#pronunciation-overrides', '{"accent":2}');
      await click('#btn-pronunciation-save');
      await waitFor(`document.getElementById('pronunciation-overlay').hidden`, 'pronunciation saved');
      await waitSpeechReady('org.company_empty');
      let row = pronRow('org.company_empty:station.new');
      assert.ok(await exists(row));
      assert.ok((await textOf(row)).includes('UNREVIEWED'));
      assert.ok((await textOf(row)).includes('revision 1'));
      assert.ok(await exists(inRow(row, '.pronunciation-edit-btn')));
      assert.ok(await exists(inRow(row, '.pronunciation-submit-btn')));
      assert.equal(await count(inRow(row, '[data-speech-action="pronunciation-approve"]')), 0);

      await click(inRow(row, '.pronunciation-edit-btn'));
      await waitFor(`!document.getElementById('pronunciation-overlay').hidden`, 'edit dialog');
      assert.equal(await valueOf('#pronunciation-semantic-id'), 'org.company_empty:station.new');
      assert.equal(await evaluate(`document.getElementById('pronunciation-semantic-id').disabled`), true);
      await fill('#pronunciation-display-text', '新駅改');
      await click('#btn-pronunciation-save');
      await waitFor(`document.getElementById('pronunciation-overlay').hidden`, 'edit saved');
      await waitSpeechReady('org.company_empty');
      assert.ok((await textOf(row)).includes('新駅改'));
      assert.ok((await textOf(row)).includes('revision 2'));
      assert.ok((await textOf(row)).includes('UNREVIEWED'));

      await click(inRow(row, '.pronunciation-submit-btn'));
      await waitRowContains(row, 'NEEDS_REVIEW', 'submitted');
      assert.equal(await exists(inRow(row, '.pronunciation-edit-btn')), true, 'editor still edits submitted entry');
      await closeSpeechAdmin();

      await login('reviewer_empty');
      await openSpeechAdmin('org.company_empty');
      row = pronRow('org.company_empty:station.new');
      assert.equal(await exists(inRow(row, '.pronunciation-edit-btn')), false);
      assert.ok(await exists(inRow(row, '[data-speech-action="pronunciation-approve"]')));
      await fill(inRow(row, '.speech-review-reason'), '初回却下');
      await click(inRow(row, '[data-speech-action="pronunciation-reject"]'));
      await waitRowContains(row, 'REJECTED', 'rejected');
      assert.ok((await textOf(row)).includes('初回却下'));
      await closeSpeechAdmin();

      await login('editor_empty');
      await openSpeechAdmin('org.company_empty');
      row = pronRow('org.company_empty:station.new');
      assert.ok((await textOf(row)).includes('REJECTED'));
      await click(inRow(row, '.pronunciation-edit-btn'));
      await waitFor(`!document.getElementById('pronunciation-overlay').hidden`, 'edit rejected entry');
      await fill('#pronunciation-display-text', '新駅再提出');
      await click('#btn-pronunciation-save');
      await waitFor(`document.getElementById('pronunciation-overlay').hidden`, 'rejected edit saved');
      await waitSpeechReady('org.company_empty');
      assert.ok((await textOf(row)).includes('UNREVIEWED'));
      assert.ok((await textOf(row)).includes('revision 3'));
      await click(inRow(row, '.pronunciation-submit-btn'));
      await waitRowContains(row, 'NEEDS_REVIEW', 'resubmitted');
      await closeSpeechAdmin();

      await login('reviewer_empty');
      await openSpeechAdmin('org.company_empty');
      row = pronRow('org.company_empty:station.new');
      await fill(inRow(row, '.speech-review-reason'), '再審査承認');
      await click(inRow(row, '[data-speech-action="pronunciation-approve"]'));
      await waitRowContains(row, 'APPROVED', 'approved');
      assert.ok((await textOf(row)).includes('再審査承認'));
      await closeSpeechAdmin();
    });

    await step('old pronunciation revision is rejected, draft preserved, and manual refresh required', async () => {
      await login('editor_empty');
      await openSpeechAdmin('org.company_empty');
      let row = pronRow('org.company_empty:station.new');
      assert.ok((await textOf(row)).includes('APPROVED'));
      await click(inRow(row, '.pronunciation-edit-btn'));
      await waitFor(`!document.getElementById('pronunciation-overlay').hidden`, 'edit dialog for conflict');
      await fill('#pronunciation-display-text', '競合編集');
      await fixtureAction('editPronunciation', {
        semanticId: 'org.company_empty:station.new', locale: 'ja-JP',
        displayText: '背後更新', reading: 'はいご'
      });
      await click('#btn-pronunciation-save');
      await waitFor(`!document.getElementById('pronunciation-error').hidden && document.getElementById('pronunciation-error').textContent.includes('変更')`, 'stale revision conflict');
      assert.ok((await pronErrorText()).includes('最新の情報'), await pronErrorText());
      assert.equal(await valueOf('#pronunciation-display-text'), '競合編集', 'draft must survive conflict');
      assert.equal(await evaluate(`document.getElementById('pronunciation-overlay').hidden`), false);
      await sleep(300);
      assert.ok((await textOf(row)).includes('新駅再提出'), 'stale response must not overwrite list before refresh');
      await click('#btn-pronunciation-cancel');
      await waitFor(`document.getElementById('pronunciation-overlay').hidden`, 'closed conflict dialog');
      await click('#btn-speech-admin-refresh');
      await waitSpeechReady('org.company_empty');
      row = pronRow('org.company_empty:station.new');
      assert.ok((await textOf(row)).includes('背後更新'));
      assert.ok((await textOf(row)).includes('revision 4'));
      await click(inRow(row, '.pronunciation-edit-btn'));
      await waitFor(`!document.getElementById('pronunciation-overlay').hidden`, 'edit latest dialog');
      await fill('#pronunciation-display-text', '競合解決');
      await click('#btn-pronunciation-save');
      await waitFor(`document.getElementById('pronunciation-overlay').hidden`, 'latest edit saved');
      await waitSpeechReady('org.company_empty');
      assert.ok((await textOf(row)).includes('競合解決'));
      assert.ok((await textOf(row)).includes('revision 5'));
      await closeSpeechAdmin();
    });

    await step('404 refreshes all visible resources after removal from a multi-resource organization', async () => {
      await login('manager');
      await openSpeechAdmin('org.company_a');
      assert.ok((await catalogIds()).length >= 2);
      assert.ok((await pronIds()).length >= 3);
      const target = catalogRow('org.company_a:cat.needs');
      assert.ok(await exists(inRow(target, '[data-speech-action="catalog-approve"]')));
      await fixtureAction('revokeMembership', { org: 'company_a', player: 'manager' });
      await click(inRow(target, '[data-speech-action="catalog-approve"]'));
      await waitSpeechReady('public');
      assert.deepEqual(await scopeOptions(), ['public']);
      assert.deepEqual(await catalogIds(), ['public:cat.approved']);
      assert.deepEqual(await pronIds(), ['public:pron.approved']);
      const listText = await evaluate(`document.getElementById('speech-catalog-list').textContent + document.getElementById('pronunciation-list').textContent`);
      assert.equal(listText.includes('org.company_a:'), false, 'every stale scope row must be removed');
      // A filter event must not bring back any pre-refresh row.
      await evaluate(`(() => {
        const catalog = document.getElementById('speech-catalog-status-filter');
        catalog.value = 'NEEDS_REVIEW';
        catalog.dispatchEvent(new Event('change', { bubbles: true }));
        const pron = document.getElementById('speech-pronunciation-status-filter');
        pron.value = 'NEEDS_REVIEW';
        pron.dispatchEvent(new Event('change', { bubbles: true }));
      })()`);
      assert.equal((await evaluate(`document.querySelectorAll('.admin-row').length`)), 0);
      assert.ok((await errorText()).includes('再確認'), await errorText());
      await closeSpeechAdmin();
    });

    await step('delayed or failed permission re-fetch never re-displays stale lists', async () => {
      await login('combined');
      await openSpeechAdmin('org.company_a');
      assert.ok((await catalogIds()).length >= 2);
      assert.ok((await pronIds()).length >= 3);
      await fixtureAction('delayAccess', { ms: '700' });
      await fixtureAction('revokeMembership', { org: 'company_a', player: 'combined' });
      await click(inRow(catalogRow('org.company_a:cat.needs'), '[data-speech-action="catalog-approve"]'));
      await waitFor(`document.getElementById('speech-catalog-list').textContent.includes('読み込み中...')`, 'permission refresh loading');
      assert.equal(await evaluate(`document.querySelectorAll('.admin-row').length`), 0, 'old rows must clear immediately');
      assert.equal(await evaluate(`document.getElementById('speech-scope').disabled`), true);
      assert.equal(await evaluate(`document.getElementById('speech-scope').options.length`), 0);
      assert.equal(await evaluate(`document.getElementById('speech-catalog-status-filter').disabled`), true);
      assert.equal(await evaluate(`document.getElementById('speech-pronunciation-status-filter').disabled`), true);
      await evaluate(`(() => {
        const catalog = document.getElementById('speech-catalog-status-filter');
        catalog.value = 'NEEDS_REVIEW';
        catalog.dispatchEvent(new Event('change', { bubbles: true }));
        const pron = document.getElementById('speech-pronunciation-status-filter');
        pron.value = 'NEEDS_REVIEW';
        pron.dispatchEvent(new Event('change', { bubbles: true }));
      })()`);
      assert.equal(await evaluate(`document.querySelectorAll('.admin-row').length`), 0,
        'filter events during refresh must not render old snapshots');
      await evaluate(`(() => {
        for (const id of ['speech-catalog-status-filter', 'speech-pronunciation-status-filter']) {
          const select = document.getElementById(id);
          select.value = 'ALL';
          select.dispatchEvent(new Event('change', { bubbles: true }));
        }
      })()`);
      assert.equal(await evaluate(`document.querySelectorAll('.admin-row').length`), 0);
      await waitSpeechReady('public');
      assert.deepEqual(await scopeOptions(), ['public']);
      assert.deepEqual(await catalogIds(), ['public:cat.approved']);
      assert.equal((await pronIds()).includes('org.company_a:pron.draft'), false);
      await closeSpeechAdmin();

      await login('viewer');
      await openSpeechAdmin('public');
      assert.deepEqual(await catalogIds(), ['public:cat.approved']);
      await fixtureAction('failAccess', { status: '503' });
      await click('#btn-speech-admin-refresh');
      await waitFor(`!document.getElementById('speech-admin-error').hidden && document.getElementById('speech-admin-error').textContent.includes('fixture access failure')`, 'failed permission fetch');
      assert.equal(await evaluate(`document.querySelectorAll('.admin-row').length`), 0);
      assert.equal(await evaluate(`document.getElementById('speech-catalog-list').textContent.includes('取得できませんでした')`), true);
      assert.equal(await evaluate(`document.getElementById('speech-scope').disabled`), true);
      assert.equal(await evaluate(`document.getElementById('speech-scope').options.length`), 0);
      assert.equal(await evaluate(`document.getElementById('speech-catalog-status-filter').disabled`), true);
      assert.equal(await evaluate(`document.getElementById('btn-new-pronunciation').hidden`), true);
      await evaluate(`(() => {
        const catalog = document.getElementById('speech-catalog-status-filter');
        catalog.value = 'APPROVED';
        catalog.dispatchEvent(new Event('change', { bubbles: true }));
      })()`);
      assert.equal(await evaluate(`document.querySelectorAll('.admin-row').length`), 0,
        'failed refresh must not restore old list through filters');
      await click('#btn-speech-admin-refresh');
      await waitSpeechReady('public');
      assert.deepEqual(await catalogIds(), ['public:cat.approved']);
      await closeSpeechAdmin();
    });

    await step('late pronunciation save response does not close or alter another edit dialog', async () => {
      await login('public_editor');
      await openSpeechAdmin('public');
      await click(inRow(pronRow('public:pron.draft'), '.pronunciation-edit-btn'));
      await waitFor(`!document.getElementById('pronunciation-overlay').hidden`, 'dialog A open');
      assert.equal(await valueOf('#pronunciation-semantic-id'), 'public:pron.draft');
      await fill('#pronunciation-display-text', 'A保存遅延');
      await fixtureAction('delayPronunciationSave', { ms: '900' });
      await click('#btn-pronunciation-save');
      await waitFor(`document.getElementById('btn-pronunciation-save').disabled`, 'dialog A save in flight');
      await click('#btn-pronunciation-cancel');
      await waitFor(`document.getElementById('pronunciation-overlay').hidden`, 'dialog A closed');
      await click(inRow(pronRow('public:pron.approved'), '.pronunciation-edit-btn'));
      await waitFor(`!document.getElementById('pronunciation-overlay').hidden`, 'dialog B open');
      assert.equal(await valueOf('#pronunciation-semantic-id'), 'public:pron.approved');
      await fill('#pronunciation-display-text', 'B編集中');
      await sleep(1300);
      assert.equal(await evaluate(`document.getElementById('pronunciation-overlay').hidden`), false,
        'late A response must not close dialog B');
      assert.equal(await valueOf('#pronunciation-semantic-id'), 'public:pron.approved');
      assert.equal(await valueOf('#pronunciation-display-text'), 'B編集中');
      assert.equal(await evaluate(`document.getElementById('pronunciation-error').hidden`), true);
      assert.equal(await evaluate(`document.getElementById('btn-pronunciation-save').disabled`), false);
      await click('#btn-pronunciation-cancel');
      await waitFor(`document.getElementById('pronunciation-overlay').hidden`, 'dialog B closed');
      await click('#btn-speech-admin-refresh');
      await waitSpeechReady('public');
      assert.ok((await textOf(pronRow('public:pron.draft'))).includes('A保存遅延'));
      await closeSpeechAdmin();
    });

    await step('Catalog A to B to A replacement rejects the old generation; approve and reject work', async () => {
      await login('reviewer');
      await openSpeechAdmin('org.company_a');
      const row = catalogRow('org.company_a:cat.needs');
      const generationOf = async () => {
        const text = await textOf(inRow(row, '.speech-detail-grid'));
        const match = text.match(/Generation:\s*([0-9a-f]+)/);
        return match ? match[1] : null;
      };
      const oldGeneration = await generationOf();
      assert.ok(oldGeneration, 'candidate generation should be visible to reviewer');
      await fixtureAction('replaceCatalog', { semanticId: 'org.company_a:cat.needs', audio: '2' });
      await fixtureAction('replaceCatalog', { semanticId: 'org.company_a:cat.needs', audio: '1' });
      await fill(inRow(row, '.speech-review-reason'), '旧世代');
      await click(inRow(row, '[data-speech-action="catalog-approve"]'));
      await waitFor(`!document.getElementById('speech-admin-error').hidden && document.getElementById('speech-admin-error').textContent.includes('変更')`, 'stale generation conflict');
      assert.ok((await errorText()).includes('最新の情報'), await errorText());
      assert.ok((await textOf(row)).includes('NEEDS_REVIEW'), 'old review must not mutate status');
      assert.equal(await generationOf(), oldGeneration, 'no automatic generation refresh');
      await sleep(300);
      assert.equal(await generationOf(), oldGeneration, 'no automatic retry with new generation');
      await click('#btn-speech-admin-refresh');
      await waitSpeechReady('org.company_a');
      const currentGeneration = await generationOf();
      assert.ok(currentGeneration && currentGeneration !== oldGeneration, 'manual refresh shows new generation');
      await fill(inRow(row, '.speech-review-reason'), '再確認承認');
      await click(inRow(row, '[data-speech-action="catalog-approve"]'));
      await waitRowContains(row, 'APPROVED', 'catalog approved');
      assert.ok((await textOf(row)).includes('再確認承認'));
      await closeSpeechAdmin();

      await login('reviewer_b');
      await openSpeechAdmin('org.company_b');
      const rowB = catalogRow('org.company_b:cat.needs');
      await fill(inRow(rowB, '.speech-review-reason'), '却下理由');
      await click(inRow(rowB, '[data-speech-action="catalog-reject"]'));
      await waitRowContains(rowB, 'REJECTED', 'catalog rejected');
      assert.ok((await textOf(rowB)).includes('却下理由'));
      await closeSpeechAdmin();
    });

    await step('rapid preview clicks, scope changes and close abort only one in-flight download', async () => {
      await login('reviewer');
      await openSpeechAdmin('org.company_a');
      const approved = inRow(catalogRow('org.company_a:cat.approved'), '.speech-preview-btn');
      const candidate = inRow(catalogRow('org.company_a:cat.needs'), '.speech-preview-btn');
      const previewFetches = () => evaluate(`window.__browserProbe.fetches.filter(f => f.url.includes('/preview')).length`);
      const previewAborts = () => evaluate(`window.__browserProbe.abortedFetches.filter(url => url.includes('/preview')).length`);
      await fixtureAction('delayPreview', { ms: '800' });
      await clearRequests();
      for (let i = 0; i < 4; i++) await click(approved);
      await waitFor(`document.querySelector(${JSON.stringify(approved)}).textContent === '取得中...'`, 'preview loading indicator');
      assert.equal(await previewFetches(), 1, 'rapid clicks must share one in-flight preview request');
      await waitFor(`window.__browserProbe.plays >= 1`, 'delayed first preview played', 5000);
      assert.equal(await previewFetches(), 1);
      assert.equal((await fixtureRequests()).filter(r => r.path.endsWith('/preview')).length, 1);

      await fixtureAction('delayPreview', { ms: '800' });
      await click(candidate);
      await waitFor(`document.querySelector(${JSON.stringify(candidate)}).textContent === '取得中...'`, 'candidate preview loading');
      await click(candidate);
      await click(candidate);
      assert.equal(await previewFetches(), 2, 'repeated clicks while loading must not add downloads');
      await switchScope('public');
      await waitFor(`window.__browserProbe.abortedFetches.filter(url => url.includes('/preview')).length >= 1`, 'scope switch aborts pending preview');
      const afterSwitch = await probe();
      assert.equal(afterSwitch.plays, 1, 'aborted preview must never start playback');
      assert.ok(afterSwitch.pauses >= 1 && afterSwitch.revokes >= 1, JSON.stringify(afterSwitch));
      await sleep(900);
      assert.equal((await probe()).plays, 1);
      assert.equal(await previewAborts(), 1);

      await fixtureAction('delayPreview', { ms: '800' });
      const publicPreview = inRow(catalogRow('public:cat.approved'), '.speech-preview-btn');
      await click(publicPreview);
      await waitFor(`document.querySelector(${JSON.stringify(publicPreview)}).textContent === '取得中...'`, 'public preview loading');
      await closeSpeechAdmin();
      await waitFor(`window.__browserProbe.abortedFetches.filter(url => url.includes('/preview')).length >= 2`, 'close aborts pending preview');
      await sleep(900);
      assert.equal((await probe()).plays, 1, 'closed screen must discard delayed preview response');
      assert.equal(await exists('#speech-admin-overlay:not([hidden])'), false);
      assert.equal((await probe()).revokes >= 1, true);
    });

    await step('session expiry during concurrent requests invalidates state without exceptions or redisplay', async () => {
      await login('reviewer');
      await openSpeechAdmin('org.company_a');
      await fixtureAction('delayPreview', { ms: '700' });
      await fixtureAction('delayHistory', { ms: '700' });
      await clearRequests();
      const row = catalogRow('org.company_a:cat.approved');
      await click(inRow(row, '.speech-preview-btn'));
      await click(inRow(row, '.speech-history-btn'));
      await waitFor(`document.querySelector(${JSON.stringify(inRow(row, '.speech-preview-btn'))}).textContent === '取得中...'`, 'preview in flight');
      await waitFor(`document.querySelector(${JSON.stringify(inRow(row, '.speech-history-btn'))}).disabled === true`, 'history in flight');
      await fixtureAction('invalidateSession', { player: 'reviewer' });
      await waitFor(`document.body.textContent.includes('セッションが切れています')`, 'session expired during concurrent requests', 6000);
      await sleep(1000);
      assert.equal(await exists('#speech-admin-overlay'), false);
      assert.equal(await evaluate(`document.querySelectorAll('.admin-row').length`), 0);
      assert.equal(await evaluate(`document.body.textContent.includes('org.company_a:cat.approved')`), false,
        'late responses must not redisplay resources');
      waitNoException();
    });

    await step('permission revocation while editing refreshes capabilities and removes hidden resources', async () => {
      await login('editor');
      await openSpeechAdmin('org.company_a');
      const row = pronRow('org.company_a:pron.draft');
      await click(inRow(row, '.pronunciation-edit-btn'));
      await waitFor(`!document.getElementById('pronunciation-overlay').hidden`, 'edit dialog before revocation');
      await fill('#pronunciation-display-text', '権限失効前の編集');
      await fixtureAction('revokeMembership', { org: 'company_a', player: 'editor' });
      await click('#btn-pronunciation-save');
      await waitFor(`!document.getElementById('pronunciation-error').hidden && document.getElementById('pronunciation-error').textContent.includes('再確認')`, 'forbidden refresh');
      await waitFor(`document.getElementById('speech-scope').value === 'public'`, 'scope falls back after revocation');
      await waitSpeechReady('public');
      assert.equal(await valueOf('#speech-scope'), 'public');
      const listText = await evaluate(`document.getElementById('speech-catalog-list').textContent + document.getElementById('pronunciation-list').textContent`);
      assert.equal(listText.includes('org.company_a:'), false, 'revoked org resources must be removed');
      assert.equal(await valueOf('#pronunciation-display-text'), '権限失効前の編集', 'draft retained on forbidden');
      assert.equal(await evaluate(`document.getElementById('btn-pronunciation-save').disabled`), true,
        'cannot save an entry whose edit permission was revoked');
      await click('#btn-pronunciation-cancel');
      await closeSpeechAdmin();
    });

    await step('scope switching ignores a late response from the previous scope', async () => {
      await login('op');
      await openSpeechAdmin('public');
      assert.ok((await textOf('#speech-catalog-revision')).includes('Snapshot revision'));
      await fixtureAction('delayCatalog', { scope: 'org.company_a', ms: '900' });
      await selectValue('#speech-scope', 'org.company_a');
      await sleep(100);
      await selectValue('#speech-scope', 'org.company_b');
      await waitSpeechReady('org.company_b');
      let ids = await catalogIds();
      assert.ok(ids.length > 0 && ids.every(id => id.startsWith('org.company_b:')), JSON.stringify(ids));
      await sleep(1200);
      ids = await catalogIds();
      assert.ok(ids.length > 0 && ids.every(id => id.startsWith('org.company_b:')), JSON.stringify(ids));
      assert.equal(await valueOf('#speech-scope'), 'org.company_b');
      const listText = await evaluate(`document.getElementById('speech-catalog-list').textContent + document.getElementById('pronunciation-list').textContent`);
      assert.equal(listText.includes('org.company_a:'), false);
      await closeSpeechAdmin();
    });

    await step('session expiry during an open admin screen becomes 401 handling', async () => {
      await login('reviewer');
      await openSpeechAdmin('org.company_a');
      await fixtureAction('invalidateSession', { player: 'reviewer' });
      await click('#btn-speech-admin-refresh');
      await waitFor(`document.body.textContent.includes('セッションが切れています')`, 'session expired message');
      assert.equal(await exists('#speech-admin-overlay'), false, 'admin content is cleared on 401');
    });

    // ── Organization / member admin ─────────────────────
    const ORG_READY = `(() => {
      const overlay = document.getElementById('org-admin-overlay');
      if (!overlay || overlay.hidden) return false;
      const list = document.getElementById('org-list');
      const roles = document.getElementById('org-roles-list');
      if (!list || !roles) return false;
      if (list.textContent.includes('読み込み中...')) return false;
      if (roles.children.length === 0) return false;
      const listReady = list.querySelectorAll('.org-row').length > 0
        || !document.getElementById('org-list-empty').hidden;
      return listReady;
    })()`;
    const openOrgAdmin = async () => {
      await click('#btn-org-admin');
      await waitFor(ORG_READY, 'organization admin ready');
    };
    const closeOrgAdmin = async () => {
      await click('#btn-org-admin-close');
      await waitFor(`document.getElementById('org-admin-overlay').hidden === true`, 'organization admin closed');
    };
    const orgRow = id => `#org-list .org-row[data-org-id="${id}"]`;
    const memberRow = uuid => `#org-members-list .org-member-row[data-player-uuid="${uuid}"]`;
    const selectOrg = async id => {
      await click(`${orgRow(id)} [data-org-action="select"]`);
      await waitFor(`(() => { const el = document.getElementById('org-detail'); return el && el.textContent.includes(${JSON.stringify('組織 ID: ' + id)}); })()`, `detail ${id}`);
    };
    const setRoleChecks = async (selector, values) => {
      await evaluate(`(() => {
        const root = document.querySelector(${JSON.stringify(selector)});
        if (!root) throw new Error('missing role checks: ' + ${JSON.stringify(selector)});
        root.querySelectorAll('input[type=checkbox]').forEach(input => {
          input.checked = ${JSON.stringify(values)}.includes(input.value);
          input.dispatchEvent(new Event('change', { bubbles: true }));
        });
        return true;
      })()`);
    };
    const orgErrorText = () => textOf('#org-admin-error');
    const createOrg = async (id, name) => {
      await fill('#org-create-id', id);
      await fill('#org-create-name', name);
      await click('#btn-org-create');
      await waitFor(`document.querySelector(${JSON.stringify(orgRow(id))}) !== null`, `created org ${id}`);
      await waitFor(`document.getElementById('org-detail').textContent.includes(${JSON.stringify('組織 ID: ' + id)})`, `selected created org ${id}`);
    };
    const addMember = async (uuid, roles) => {
      await fill('#org-member-add-uuid', uuid);
      await setRoleChecks('#org-member-add-roles', roles);
      await click('#btn-org-member-add');
      await waitFor(`document.querySelector(${JSON.stringify(memberRow(uuid))}) !== null`, `member ${uuid} added`);
    };
    const managerUuid = '00000000-0000-0000-0000-000000000505';
    const editorUuid = '00000000-0000-0000-0000-000000000502';

    await step('viewer sees only visible organization and has no server-granted member/admin actions', async () => {
      await login('viewer');
      await openOrgAdmin();
      assert.ok(await exists(orgRow('company_a')));
      assert.equal(await exists(orgRow('company_b')), false);
      assert.equal(await exists(orgRow('company_arch')), false);
      assert.equal(await evaluate(`document.getElementById('org-create-section').hidden`), true);
      await selectOrg('company_a');
      assert.ok((await textOf('#org-detail')).includes('自身の所属ロール: VIEWER'));
      assert.equal(await evaluate(`document.getElementById('org-members-section').hidden`), true);
      assert.equal(await evaluate(`document.getElementById('org-archive-request').hidden`), true);
      const directMembers = await browserFetch('/api/organizations/company_a/members');
      assert.equal(directMembers.status, 403, directMembers.text);
      const directOther = await browserFetch('/api/organizations/company_b');
      assert.equal(directOther.status, 404, directOther.text);
      const directOtherMembers = await browserFetch('/api/organizations/company_b/members');
      assert.equal(directOtherMembers.status, 404, directOtherMembers.text);
      const rolesText = await textOf('#org-roles-list');
      assert.ok(rolesText.includes('MANAGER') && rolesText.includes('MEMBERSHIP_MANAGE'));
      await closeOrgAdmin();
    });

    await step('OP creates organizations, manages multi-role membership, and confirms archive in two steps', async () => {
      await login('op');
      await openOrgAdmin();
      await createOrg('ui_org', 'UI Organization');
      assert.equal(await evaluate(`document.getElementById('org-create-section').hidden`), false);
      assert.ok((await textOf('#org-detail')).includes('ACTIVE'));
      assert.ok((await textOf('#org-detail')).includes('自身の所属ロール: なし'));
      await addMember(managerUuid, ['EDITOR', 'MANAGER']);
      assert.ok((await textOf(memberRow(managerUuid))).includes('ロール集合: EDITOR, MANAGER'));
      const addEditorRow = memberRow(editorUuid);
      await addMember(editorUuid, ['EDITOR', 'REVIEWER']);
      assert.ok((await textOf(addEditorRow)).includes('ロール集合: EDITOR, REVIEWER'));
      // The row save replaces the whole role set; unchecking one role removes only that role.
      await setRoleChecks(`${addEditorRow} .role-checks`, ['EDITOR']);
      await click(`${addEditorRow} [data-member-action="save"]`);
      await waitFor(`(() => { const row = document.querySelector(${JSON.stringify(addEditorRow)}); const meta = row?.querySelector('.audio-meta'); return meta && meta.textContent.includes('ロール集合: EDITOR') && !meta.textContent.includes('REVIEWER'); })()`, 'multi-role changed');

      // Archived organization: request alone does not mutate; expiry is rejected; then confirm succeeds.
      await createOrg('ui_archive', 'UI Archive');
      await addMember(managerUuid, ['VIEWER']);
      await fill('#org-archive-reason', 'browser archive');
      await click('#btn-org-archive-request');
      await waitFor(`!document.getElementById('org-archive-pending').hidden`, 'archive pending');
      assert.ok((await textOf('#org-archive-pending-info')).includes('browser archive'));
      const stillActive = await browserFetch('/api/organizations/ui_archive');
      assert.equal(stillActive.status, 200);
      assert.equal(JSON.parse(stillActive.text).status, 'ACTIVE');
      await fixtureAction('advanceOrgClock', { seconds: '61' });
      await click('#btn-org-archive-confirm');
      await waitFor(`!document.getElementById('org-admin-error').hidden && document.getElementById('org-admin-error').textContent.includes('有効期限')`, 'archive expired rejection');
      assert.equal(await evaluate(`document.getElementById('org-archive-pending').hidden`), true);
      assert.equal(JSON.parse((await browserFetch('/api/organizations/ui_archive')).text).status, 'ACTIVE');
      await fill('#org-archive-reason', 'browser archive confirmed');
      await click('#btn-org-archive-request');
      await waitFor(`!document.getElementById('org-archive-pending').hidden`, 'new archive pending');
      await click('#btn-org-archive-confirm');
      await waitFor(`document.getElementById('org-detail').textContent.includes('ARCHIVED')`, 'organization archived');
      assert.equal(JSON.parse((await browserFetch('/api/organizations/ui_archive')).text).status, 'ARCHIVED');
      assert.equal(await evaluate(`document.getElementById('org-archive-request').hidden`), true);
      const archivedRemoval = await browserFetch(
        `/api/organizations/ui_archive/members/${managerUuid}`, 'DELETE', { expectedRoles: ['VIEWER'] });
      assert.equal(archivedRemoval.status, 409, archivedRemoval.text);
      const archivedMembers = await browserFetch('/api/organizations/ui_archive/members');
      assert.equal(archivedMembers.status, 200);
      assert.ok(JSON.parse(archivedMembers.text).members.some(member => member.playerUuid === managerUuid));

      // Token is bound to the actor; another OP cannot confirm it, and single use rejects replay.
      await createOrg('ui_actor', 'UI Actor');
      const requestToken = await browserFetch('/api/organizations/ui_actor/archive/request', 'POST',
        { reason: 'actor binding' });
      assert.equal(requestToken.status, 200, requestToken.text);
      const actorToken = JSON.parse(requestToken.text).token;
      await login('op2');
      await openOrgAdmin();
      const otherConfirm = await browserFetch('/api/organizations/ui_actor/archive/confirm', 'POST',
        { token: actorToken });
      assert.equal(otherConfirm.status, 403, otherConfirm.text);
      await closeOrgAdmin();
      await login('op');
      await openOrgAdmin();
      const ownConfirm = await browserFetch('/api/organizations/ui_actor/archive/confirm', 'POST',
        { token: actorToken });
      assert.equal(ownConfirm.status, 200, ownConfirm.text);
      const replay = await browserFetch('/api/organizations/ui_actor/archive/confirm', 'POST',
        { token: actorToken });
      assert.equal(replay.status, 403, replay.text);
      await closeOrgAdmin();

      // Losing OP authority before confirmation rejects without mutation and refreshes server capabilities.
      await login('op');
      await openOrgAdmin();
      await createOrg('ui_loss', 'UI Loss');
      await fill('#org-archive-reason', 'will lose op');
      await click('#btn-org-archive-request');
      await waitFor(`!document.getElementById('org-archive-pending').hidden`, 'loss pending');
      await fixtureAction('setOp', { player: 'op', value: 'false' });
      await click('#btn-org-archive-confirm');
      await waitFor(`!document.getElementById('org-admin-error').hidden && document.getElementById('org-admin-error').textContent.includes('再確認')`, 'op loss refresh');
      await waitFor(`document.getElementById('org-create-section').hidden === true`, 'server removed create action');
      assert.equal(await evaluate(`document.getElementById('org-detail-section').hidden`), true);
      await fixtureAction('setOp', { player: 'op', value: 'true' });
      await click('#btn-org-admin-refresh');
      await waitFor(ORG_READY, 'org admin ready after op restore');
      await selectOrg('ui_loss');
      assert.ok((await textOf('#org-detail')).includes('ACTIVE'));
      await closeOrgAdmin();
    });

    await step('manager edits full role sets, stale row save is rejected with draft retained, and removal revokes speech scope', async () => {
      await login('manager');
      await openOrgAdmin();
      await selectOrg('ui_org');
      await waitFor(`document.querySelector(${JSON.stringify(memberRow(editorUuid))}) !== null`, 'editor member row');
      const editorRow = memberRow(editorUuid);
      await setRoleChecks(`${editorRow} .role-checks`, ['VIEWER', 'EDITOR']);
      await fixtureAction('setMembership', { org: 'ui_org', player: 'editor', roles: 'VIEWER' });
      await click(`${editorRow} [data-member-action="save"]`);
      await waitFor(`!document.getElementById('org-admin-error').hidden && document.getElementById('org-admin-error').textContent.includes('変更されました')`, 'stale member conflict');
      assert.equal(await evaluate(`(() => { const root = document.querySelector(${JSON.stringify(editorRow)} + ' .role-checks'); return root.querySelector('input[value="VIEWER"]').checked && root.querySelector('input[value="EDITOR"]').checked && !root.querySelector('input[value="REVIEWER"]').checked; })()`), true,
        'stale save draft must remain on screen');
      await click('#btn-org-admin-refresh');
      await waitFor(ORG_READY, 'org list refreshed');
      await selectOrg('ui_org');
      await waitFor(`document.querySelector(${JSON.stringify(editorRow)}) !== null`, 'editor row after refresh');
      assert.ok((await textOf(editorRow)).includes('現在のロール集合: VIEWER'));
      const omittedExpected = await browserFetch(
        `/api/organizations/ui_org/members/${editorUuid}`, 'POST', { roles: ['EDITOR'] });
      assert.equal(omittedExpected.status, 400, omittedExpected.text);
      const invalidExpected = await browserFetch(
        `/api/organizations/ui_org/members/${editorUuid}`, 'POST',
        { roles: ['EDITOR'], expectedRoles: 'VIEWER' });
      assert.equal(invalidExpected.status, 400, invalidExpected.text);
      assert.ok((await textOf(editorRow)).includes('現在のロール集合: VIEWER'));

      // Verify Dynamic Speech sees the membership before removal.
      await closeOrgAdmin();
      await login('editor');
      await openSpeechAdmin('public');
      assert.ok((await scopeOptions()).includes('org.ui_org'), 'editor should see organization speech scope');
      await closeSpeechAdmin();

      // Manager removes the member using expected roles; speech access disappears for the removed player.
      await login('manager');
      await openOrgAdmin();
      await selectOrg('ui_org');
      await waitFor(`document.querySelector(${JSON.stringify(editorRow)}) !== null`, 'editor row for removal');
      await fill(`${editorRow} .org-member-reason`, 'no longer needed');
      await click(`${editorRow} [data-member-action="remove"]`);
      await waitFor(`document.querySelector(${JSON.stringify(editorRow)}) === null`, 'member removed');
      await closeOrgAdmin();
      await login('editor');
      await openSpeechAdmin('public');
      assert.equal((await scopeOptions()).includes('org.ui_org'), false, 'removed member speech scope revoked');
      assert.equal((await scopeOptions()).includes('org.company_a'), false, 'earlier removed scope remains hidden');
      await closeSpeechAdmin();

      // Permission revocation while the manager screen is open refreshes and removes stale action controls.
      await login('manager');
      await openOrgAdmin();
      await selectOrg('ui_org');
      await waitFor(`document.querySelector(${JSON.stringify(memberRow(managerUuid))}) !== null`, 'manager self row');
      const managerRow = memberRow(managerUuid);
      await setRoleChecks(`${managerRow} .role-checks`, ['VIEWER']);
      await fixtureAction('revokeMembership', { org: 'ui_org', player: 'manager' });
      await click(`${managerRow} [data-member-action="save"]`);
      await waitFor(`!document.getElementById('org-admin-error').hidden && document.getElementById('org-admin-error').textContent.includes('権限')`, 'revoked member refresh');
      assert.equal(await evaluate(`document.getElementById('org-detail-section').hidden`), true);
      assert.equal(await exists(orgRow('ui_org')), false);
      await closeOrgAdmin();
    });

    await step('organization admin session expiry clears state and returns to 401 handling', async () => {
      await login('op');
      await openOrgAdmin();
      await fixtureAction('invalidateSession', { player: 'op' });
      await click('#btn-org-admin-refresh');
      await waitFor(`document.body.textContent.includes('セッションが切れています')`, 'organization session expired message');
      assert.equal(await exists('#org-admin-overlay'), false);
      assert.equal(await exists('#org-list .org-row'), false);
    });

    waitNoException();
  } catch (error) {
    dialogFailure = error;
    try {
      const shot = await cdp.send('Page.captureScreenshot', { format: 'png' });
      const outDir = path.join(ROOT, 'out', 'speech-admin-browser');
      fs.mkdirSync(outDir, { recursive: true });
      fs.writeFileSync(path.join(outDir, 'failure.png'), Buffer.from(shot.data, 'base64'));
      fs.writeFileSync(path.join(outDir, 'failure.txt'),
        `${error.stack || error.message}\n\nPage exceptions:\n${cdp.exceptions.join('\n---\n')}\n`);
    } catch (_) { /* ignore capture failure */ }
  } finally {
    try { await fetch(`${base}/__fixture/action?name=shutdown`, { method: 'POST' }); } catch (_) { /* ignore */ }
    cdp.close();
    try { browser.child.kill(); } catch (_) { /* ignore */ }
    await Promise.race([
      new Promise(resolve => fixture.child.once('exit', resolve)),
      sleep(8000).then(() => { try { fixture.child.kill(); } catch (_) { /* ignore */ } })
    ]);
    await sleep(200);
    try { fs.rmSync(browser.profile, { recursive: true, force: true }); } catch (_) { /* ignore */ }
  }

  const summary = { ok: dialogFailure == null, steps, exceptions: cdp.exceptions };
  const resultDir = path.join(ROOT, 'out', 'speech-admin-browser');
  try {
    fs.mkdirSync(resultDir, { recursive: true });
    fs.writeFileSync(path.join(resultDir, 'result.json'), JSON.stringify(summary, null, 2));
  } catch (_) { /* ignore */ }
  if (dialogFailure) {
    console.error(dialogFailure.stack || dialogFailure.message);
    throw dialogFailure;
  }
  log(`ALL PASS (${steps.length} browser steps)`);
  console.log(JSON.stringify(summary, null, 2));
}

main().catch(error => {
  console.error(`[${TOKEN}] FAILED: ${error.stack || error.message}`);
  process.exitCode = 1;
});
