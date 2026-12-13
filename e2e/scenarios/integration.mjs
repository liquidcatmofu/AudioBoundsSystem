import assert from 'node:assert/strict';
import {access} from 'node:fs/promises';
import {join} from 'node:path';
import {fileHash} from '../lib/util.mjs';
import {configureSpeaker} from './audio.mjs';
import {observe, playingSource} from './audio-observation.mjs';
import {harness} from './support.mjs';
import {ownedRoot, verifyWebSession} from './web-session.mjs';

const target = {dimension:'minecraft:overworld', x:0, y:-60, z:0};
const requestHeaders = {'Content-Type':'application/json', 'X-ABS-CSRF':'1'};

export async function integrationScenario(context) {
  const h = harness(context);
  const dir = context.clientDirs.a;
  const provider = context.provider;
  await h.a.call('connect', {address:'127.0.0.1:25665'}, {timeoutMs:45000});
  const web = await h.check('webui-access-rotation-and-disconnect', () => verifyWebSession(h, dir));
  const actor = (await h.server.call('players')).players.find(player=>player.name==='PlayerOne');
  assert(actor && !actor.op);
  const rootId = (await ownedRoot(web, actor.uuid)).id;
  const synthesis = async (folder, text) => web.request(`/api/library/${folder}/tts`, {
    method:'POST', timeoutMs:90000, headers:requestHeaders,
    body:JSON.stringify({engineId:'voicevox', speakerId:'1', text, displayName:'Phase5 TTS', params:{speedScale:1.2}}),
  });
  const normalText = '音声統合テスト';
  let entry;
  await h.check('tts-provider-errors-timeout-and-recovery', async () => {
    const engines = await web.request('/api/tts');
    assert.equal(engines.status,200);
    const catalog = await engines.json();
    assert(catalog.installed && catalog.available);
    assert.deepEqual(catalog.engines.map(engine=>engine.id), ['voicevox']);
    for (const [text, status] of [['provider error',502], ['provider timeout',504]]) {
      const response = await synthesis(rootId, text);
      assert.equal(response.status,status);
      assert(!(await response.text()).includes('provider diagnostic sentinel'), 'Provider body must stay private');
      assert(provider.requests.some(request=>request.kind==='query' && request.text===text));
    }
    const response = await synthesis(rootId, normalText);
    assert.equal(response.status,201);
    entry = await response.json();
    assert.match(entry.contentHash, /^[a-f0-9]{64}$/);
    assert.match(entry.id, /^[a-z0-9_-]{1,64}$/);
    assert.match(entry.cacheFile, /^[a-z0-9_-]+\.ogg$/);
    assert.equal(await fileHash(join(h.serverDir,'world/abs_cache',entry.cacheFile)),entry.contentHash);
    assert.deepEqual(provider.requests.filter(request=>request.kind==='synthesis'),
      [{kind:'synthesis',speaker:'1',speedScale:1.2}]);
  });
  await h.check('tts-library-and-provider-cache-reuse', async () => {
    const repeated = await synthesis(rootId, normalText);
    assert.equal(repeated.status,200);
    assert.equal((await repeated.json()).id,entry.id);
    const folder = await web.request('/api/library', {method:'POST',headers:requestHeaders,
      body:JSON.stringify({parentId:rootId,displayName:'Phase5 cache'})});
    assert.equal(folder.status,201);
    const created = await synthesis((await folder.json()).id, normalText);
    assert.equal(created.status,201);
    const other = await created.json();
    assert.notEqual(other.id,entry.id);
    assert.equal(other.contentHash,entry.contentHash);
    assert.equal(provider.requests.filter(request=>request.kind==='query').length,3);
    assert.equal(provider.requests.filter(request=>request.kind==='synthesis').length,1);
    h.record({tts:'cache reuse',queries:3,syntheses:1,contentHash:entry.contentHash});
  });
  await h.check('tts-delivery-playback-and-subtitles', async () => {
    await h.command('tp PlayerOne 1.5 -60 2.5');
    await h.playerCommand(h.a, 'abs ownership place personal');
    await configureSpeaker(h,target,{...entry,reference:`lib:${rootId}/tts/${entry.id}`});
    const cached = join(dir,'abs_client_cache/audio',entry.contentHash+'.ogg');
    await assert.rejects(access(cached),{code:'ENOENT'});
    await h.command('setblock 0 -60 -1 minecraft:redstone_block');
    const sample = await h.wait(async () => {
      const snapshot = await observe(dir,h.wait,'audio');
      return playingSource(snapshot,target) && snapshot;
    }, 'generated audio reaches SoundEngine and OpenAL');
    const first = playingSource(sample,target);
    const progressed = await h.wait(async () => {
      const next = playingSource(await observe(dir,h.wait,'audio'),target);
      return next?.playbackId===first.playbackId && next.openAlBufferSeconds>first.openAlBufferSeconds && next;
    },'generated audio OpenAL offset advances');
    assert.equal(sample.subtitle,'音声観測テスト');
    assert(sample.subtitleTicks>0);
    assert.equal(await fileHash(cached),entry.contentHash);
    h.record({tts:'playing',first,progressed,subtitle:sample.subtitle,contentHash:entry.contentHash});
    const before = await observe(h.serverDir,h.wait,'audio',target);
    assert.equal(before.sessionHash,entry.contentHash);
    assert.equal(before.sessionTicks,entry.durationTicks);
    const update = await web.request(`/api/library/${rootId}/tts/${entry.id}`, {
      method:'PATCH', headers:requestHeaders,
      body:JSON.stringify({engineId:'voicevox',speakerId:'1',text:normalText,params:{speedScale:1.5}}),
    });
    assert.equal(update.status,200);
    const replacement = await update.json();
    assert.equal(replacement.id,entry.id);
    assert.notEqual(replacement.contentHash,entry.contentHash);
    assert.notEqual(replacement.durationTicks,entry.durationTicks);
    const after = await observe(h.serverDir,h.wait,'audio',target);
    assert(after.playing && after.remainingTicks>0);
    for (const key of ['content','startedAtNanos','sessionHash','sessionTicks']) assert.equal(after[key],before[key]);
    assert.equal(playingSource(await observe(dir,h.wait,'audio'),target)?.playbackId,first.playbackId);
    h.record({tts:'resynthesis during playback',before,after,nextHash:replacement.contentHash});
    await h.command('setblock 0 -60 -1 minecraft:air');
    await h.wait(async () => {
      const state = await observe(dir,h.wait,'audio');
      return state.sources.length===0 && state.subtitleTicks===0 && state.dynamicResources===0 &&
        state.streamingChannelsUsed===0 && state.clientTransfers===0;
    },'generated audio released');
  });
  return {providerRequests:provider.requests};
}
