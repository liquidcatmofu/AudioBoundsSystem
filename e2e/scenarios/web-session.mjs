import assert from 'node:assert/strict';
import {observe} from './audio-observation.mjs';

export async function localRequest(origin, path, {cookie, timeoutMs = 10000, ...options} = {}) {
  const headers = {...options.headers};
  if (cookie) headers.cookie = cookie;
  try {
    return await fetch(origin + path, {...options, headers, redirect:'manual', signal:AbortSignal.timeout(timeoutMs)});
  } catch {
    throw Error('Local WebUI request failed');
  }
}

export async function openWebUi(h, clientDir, previousCookie, player = h.a) {
  await h.playerCommand(player, 'abs ui');
  const {port, token} = await h.wait(async () => {
    const snapshot = await observe(clientDir, h.wait, 'web-session');
    return snapshot.ready && 'abs_local=' + snapshot.token !== previousCookie && snapshot;
  }, 'local WebUI ready');
  assert(Number.isInteger(port) && port > 0 && port <= 65535);
  assert(typeof token === 'string' && /^[0-9a-f-]{36}$/.test(token), 'missing local WebUI credential');
  const origin = `http://127.0.0.1:${port}`;
  const auth = await localRequest(origin, '/auth/' + token);
  assert.equal(auth.status, 302);
  assert.equal(auth.headers.get('location'), '/ui');
  const setCookie = auth.headers.get('set-cookie');
  assert(setCookie?.includes('HttpOnly') && setCookie.includes('SameSite=Strict'), 'missing local cookie protections');
  const cookie = setCookie.split(';')[0];
  return {origin, cookie, request: (path, options) => localRequest(origin, path, {...options, cookie})};
}

export async function verifyWebSession(h, clientDir) {
  const initial = await openWebUi(h, clientDir);
  assert.equal((await localRequest(initial.origin, '/ui')).status, 401);
  assert.equal((await localRequest(initial.origin, '/api/library')).status, 401);
  assert.equal((await localRequest(initial.origin, '/auth/invalid')).status, 403);
  assert.equal((await initial.request('/ui')).status, 200);
  assert.equal((await initial.request('/api/library')).status, 200);
  assert.equal((await initial.request('/api/library', {
    method:'POST', headers:{'Content-Type':'application/json'}, body:'{}',
  })).status, 403);

  const rotated = await openWebUi(h, clientDir, initial.cookie);
  assert.equal(initial.origin, rotated.origin);
  assert.equal((await initial.request('/ui')).status, 401);
  assert.equal((await rotated.request('/api/library')).status, 200);
  await h.a.call('key', {key:'escape'});
  await h.click(h.a, widget=>widget.text==='Disconnect', 'disconnect WebUI player');
  await h.wait(async () => !(await h.server.call('players')).players.length, 'WebUI player disconnected');
  await h.wait(async () => {
    const snapshot = await observe(clientDir, h.wait, 'web-session');
    return !snapshot.ready;
  }, 'old local WebUI listener shut down');
  await assert.rejects(rotated.request('/ui'), {message:'Local WebUI request failed'});

  await h.a.call('connect', {address:'127.0.0.1:25665'}, {timeoutMs:45000});
  const reconnected = await openWebUi(h, clientDir);
  assert.equal((await localRequest(reconnected.origin, '/api/library', {cookie:rotated.cookie})).status, 401);
  assert.equal((await reconnected.request('/api/library')).status, 200);
  return reconnected;
}

export async function ownedRoot(web, uuid) {
  const response = await web.request('/api/library');
  assert.equal(response.status, 200);
  const folders = await response.json();
  const folder = folders.filter(item => item.root && item.ownerUuid === uuid)
    .sort((a,b) => a.id.localeCompare(b.id))[0];
  assert(folder, 'owned root missing');
  return folder;
}
