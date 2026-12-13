import assert from 'node:assert/strict';
import {access, readFile, stat, writeFile} from 'node:fs/promises';
import {join} from 'node:path';
import {fileHash, root} from '../lib/util.mjs';
import {harness} from './support.mjs';
import {markAudioBoundary, observe, playingSource} from './audio-observation.mjs';
import {openWebUi} from './web-session.mjs';

const primary = {dimension: 'minecraft:overworld', x: 0, y: -60, z: 0};
const secondary = {...primary, x: 3};
const controller = {x:5, y:-60, z:0};
const subtitle = '音声観測テスト';
const fixture = name => join(root, 'e2e/fixtures/audio', name + '.ogg');

async function registerAudio(h, clientDir) {
  const actor = (await h.server.call('players')).players.find(p => p.name === 'PlayerOne');
  assert(actor && !actor.op);
  const web = await openWebUi(h, clientDir);
  const folders = await (await web.request('/api/library')).json();
  const folder = folders.find(item => item.root && item.ownerUuid === actor.uuid);
  assert(folder, 'owned root was not created');
  const endpoint = '/api/library/' + folder.id + '/audio';
  const entries = [];
  for (const name of ['long', 'alternate']) {
    const response = await web.request(endpoint, {
      method: 'POST', timeoutMs: 70000,
      headers: {'X-ABS-CSRF': '1', 'X-Filename': 'phase5-tone.ogg'},
      body: await readFile(fixture(name)),
    });
    assert.equal(response.status, 201, `upload ${name}: ${response.status === 201 ? '' : await response.text()}`);
    const entry = await response.json();
    assert.match(entry.id, /^[a-z0-9_-]{1,64}$/);
    assert.match(entry.cacheFile, /^[a-z0-9_-]+\.ogg$/);
    assert.match(entry.contentHash, /^[a-f0-9]{64}$/);
    const path = join(h.serverDir, 'world/abs_cache', entry.cacheFile);
    assert.equal(await fileHash(path), entry.contentHash, 'hash of registered delivery file');
    entries.push({...entry, reference: `lib:${folder.id}/audio/${entry.id}`, bytes: (await stat(path)).size});
    h.record({audioRegistered: name, sourceHash: await fileHash(fixture(name)), deliveryHash: entry.contentHash, bytes: entries.at(-1).bytes});
  }
  assert.notEqual(entries[0].contentHash, entries[1].contentHash);
  assert.equal(entries[0].displayName, entries[1].displayName, 'both uploads use the same name');
  return {entries,folder,web};
}

export async function configureSpeaker(h, target, entry) {
  const {x,y,z} = target;
  await h.command('give PlayerOne abs:speaker');
  await h.wait(async () => (await h.a.call('player')).inventory.some(item => item.item === 'abs:speaker'), 'speaker item sync');
  await h.a.call('selectItem', {item: 'abs:speaker'});
  await h.a.call('useOn', {x,y:y-1,z,face:'up'});
  await h.wait(async () => (await h.block({x,y,z})).id === 'abs:speaker', 'speaker placed');
  await h.open(h.a, {x,y,z}, true);
  if(target===secondary){
    const mode=await h.visible(h.a,'Redstone: LEVEL');
    await h.a.call('clickWidget',{id:mode.id});
  }
  const browse = await h.visible(h.a, 'Browse...');
  assert(browse.active);
  await h.a.call('clickWidget', {id:browse.id});
  await selectAudio(h, entry);
  const subtitles = await h.visible(h.a, 'Subtitles: Off');
  await h.a.call('clickWidget', {id:subtitles.id});
  const save = await h.visible(h.a, 'Save');
  const configured = await h.a.call('snapshot');
  const subtitleField = configured.widgets.filter(w => w.type === 'textbox').at(-1);
  assert(subtitleField?.visible, 'subtitle field visible after scrolling');
  await h.edit(h.a, subtitleField.id, subtitle);
  await h.a.call('clickWidget', {id:save.id});
  await h.wait(async () => (await h.a.call('snapshot')).screen === null, 'speaker GUI saved');
  await h.wait(async () => (await h.block({x,y,z})).blockEntity?.nbt.includes(entry.reference), 'registered reference persisted by GUI');
}

async function selectAudio(h, entry) {
  await h.click(h.a, w => w.text === '▶ PlayerOne', 'personal library folder');
  const seconds=Math.floor(entry.durationTicks/20);
  const prefix=entry.engineId?'TTS ':'♪ ';
  const label=`${prefix}${entry.displayName} (${Math.floor(seconds/60)}:${String(seconds%60).padStart(2,'0')})`;
  const {screen, widget} = await h.click(h.a, w => w.text===label, 'registered audio row by duration');
  const select = screen.widgets.filter(w => w.text === '選択' && w.visible && w.active);
  const row = screen.widgets.filter(w => /^(♪ |TTS |⟳ )/.test(w.text) && w.visible && w.active).indexOf(widget);
  assert(select[row], 'audio row has a select button');
  await h.a.call('clickWidget', {id:select[row].id});
}

async function configureController(h, entries) {
  const {x,y,z}=controller;
  await h.command('give PlayerOne abs:audio_controller');
  await h.wait(async () => (await h.a.call('player')).inventory.some(item => item.item === 'abs:audio_controller'), 'controller item sync');
  await h.a.call('selectItem', {item:'abs:audio_controller'});
  await h.a.call('useOn', {x,y:y-1,z,face:'up'});
  await h.wait(async () => (await h.block(controller)).id === 'abs:audio_controller', 'controller placed');
  const form=await h.open(h.a,controller,true);
  const [name,targets]=form.widgets.filter(w => w.type === 'textbox');
  await h.edit(h.a,name.id,'E2E Audio Controller');
  await h.edit(h.a,targets.id,'0,-60,0');
  for(const [index,entry] of entries.entries()){
    await h.click(h.a,w=>w.text==='＋ 追加','add queue item');
    const screen=await h.a.call('snapshot');
    const browse=screen.widgets.filter(w=>w.text==='Browse'&&w.visible&&w.active);
    assert(browse[index], 'queue browse widget');
    await h.a.call('clickWidget',{id:browse[index].id});
    await selectAudio(h,entry);
  }
  await h.click(h.a,w=>w.text==='Save','save configured Controller');
  await h.wait(async () => (await h.a.call('snapshot')).screen === null, 'Controller GUI saved');
  await h.wait(async () => {
    const nbt=(await h.block(controller)).blockEntity?.nbt??'';
    return entries.every(entry=>nbt.includes(entry.reference));
  },'Controller queue saved');
}

export async function audioScenario(context) {
  const h = harness(context);
  const dirs = Object.values(context.clientDirs);
  const snapshot = dir => observe(dir, h.wait, 'audio');
  const serverSnapshot = pos => observe(h.serverDir, h.wait, 'audio', pos);
  const switchSignal = (pos, on) => h.command(`setblock ${pos.x} ${pos.y} ${pos.z-1} minecraft:${on ? 'redstone_block' : 'air'}`);
  const waitForPlayback = pos => h.wait(async () => {
    const clients = await Promise.all(dirs.map(snapshot));
    return clients.every(client => playingSource(client, pos)) && clients;
  }, `both clients playing ${pos.x},${pos.y},${pos.z}`);
  const waitForStop = () => h.wait(async () => {
    const clients = await Promise.all(dirs.map(snapshot));
    return clients.every(client => client.sources.length === 0 && client.downloads === 0 &&
      client.clientTransfers === 0 && client.dynamicResources === 0 &&
      client.streamingChannelsUsed === 0 && client.subtitleTicks === 0);
  }, 'both clients released playback and subtitles');
  const cache = (dir, entry) => join(dir, 'abs_client_cache/audio', entry.contentHash + '.ogg');
  for (const client of context.order === 'ba' ? [h.b,h.a] : [h.a,h.b]) {
    await client.call('connect', {address:'127.0.0.1:25665'}, {timeoutMs:45000});
  }
  await h.command('tp PlayerOne 1.5 -60 2.5');
  await h.command('tp PlayerTwo 2.5 -60 2.5');
  await h.playerCommand(h.a, 'abs ownership place personal');
  const {entries,folder,web} = await h.check('audio-registration', () => registerAudio(h, context.clientDirs.a));
  const [long, alternate] = entries;
  await h.check('audio-gui-configuration', async () => {
    await configureSpeaker(h, primary, long);
    await configureSpeaker(h, secondary, alternate);
    await h.open(h.b, primary, false);
    await h.b.call('closeScreen');
  });
  const windows = [];
  async function transferWindow(id, count, fn, additional = []) {
    await markAudioBoundary(h.serverDir, h.wait, 'begin', id);
    await fn();
    await h.wait(async () => {
      const state = await serverSnapshot(primary);
      return !state.playing && state.activeTransfers === 0 && state.outstandingTokens === 0;
    }, 'server released playback, transfers and tokens before the JFR boundary');
    await markAudioBoundary(h.serverDir, h.wait, 'end', id);
    windows.push({id, files:[{file:long.cacheFile, expected:count*long.bytes}, ...additional]});
  }
  await h.check('audio-two-client-cold-playback', () => transferWindow('cold', 2, async () => {
    for (const dir of dirs)await assert.rejects(access(cache(dir,long)), {code:'ENOENT'});
    await switchSignal(primary,true);
    const clients = await waitForPlayback(primary);
    for (const state of clients) {
      assert.equal(state.subtitle, subtitle);
      assert(state.subtitleTicks > 0);
    }
    assert.equal((await serverSnapshot(primary)).content, long.reference);
    for (const dir of dirs)assert.equal(await fileHash(cache(dir,long)), long.contentHash);

    await switchSignal(secondary,true);
    const concurrent = await waitForPlayback(secondary);
    for (const state of concurrent) {
      assert(playingSource(state, primary), 'first speaker continues concurrently');
      assert.notEqual(playingSource(state, primary).playbackId, playingSource(state, secondary).playbackId);
    }
    h.record({audio: 'two concurrent speakers', clients:concurrent});
    await h.wait(async () => {
      if((await serverSnapshot(secondary)).playing)return false;
      const clients=await Promise.all(dirs.map(snapshot));
      return clients.every(client=>!client.sources.some(source=>source.position.join(',')==='3,-60,0'));
    }, 'short PULSE audio naturally ended and released its channels');
    for (const dir of dirs)assert.equal(await fileHash(cache(dir,alternate)), alternate.contentHash);
    await switchSignal(secondary,false);
    await switchSignal(primary,false);
    await waitForStop();
  }, [{file:alternate.cacheFile, expected:2*alternate.bytes}]));
  await h.check('audio-cache-hit-both-clients', () => transferWindow('warm', 0, async () => {
    await switchSignal(primary,true);
    await waitForPlayback(primary);
    await switchSignal(primary,false);
    await waitForStop();
  }));
  await h.check('audio-corrupt-cache-recovery', () => transferWindow('corrupt-client-a', 1, async () => {
    await writeFile(cache(context.clientDirs.a,long), await readFile(fixture('invalid')));
    await switchSignal(primary,true);
    await waitForPlayback(primary);
    for (const dir of dirs)assert.equal(await fileHash(cache(dir,long)), long.contentHash);
    await switchSignal(primary,false);
    await waitForStop();
  }));
  await h.check('audio-late-join-and-cache-reuse', () => transferWindow('late-join', 0, async () => {
    await switchSignal(primary,true);
    const [initial]=await waitForPlayback(primary);
    const first=playingSource(initial,primary);
    await h.b.call('key',{key:'escape'});
    await h.click(h.b,w=>w.text==='Disconnect','disconnect PlayerTwo');
    await h.wait(async () => !(await h.server.call('players')).players.some(p=>p.name==='PlayerTwo'), 'PlayerTwo disconnected');
    const offline=await snapshot(context.clientDirs.b);
    assert.equal(offline.subtitleTicks,0);
    assert.equal(offline.activeSources,0);
    const joinPoint=await h.wait(async()=>{
      const state=await serverSnapshot(primary);
      return state.playing && long.durationTicks-state.remainingTicks>=20 && state;
    },'audio has advanced at least 20 server ticks before reconnect');
    await h.b.call('connect',{address:'127.0.0.1:25665'},{timeoutMs:45000});
    const [a,b]=await waitForPlayback(primary);
    const afterJoin=await serverSnapshot(primary);
    const offset=playingSource(b,primary).startOffsetSeconds;
    const earliest=(long.durationTicks-joinPoint.remainingTicks)*0.05-0.25;
    const latest=(long.durationTicks-afterJoin.remainingTicks)*0.05+0.75;
    assert(offset > 0 && offset >= earliest && offset <= latest, `late join offset ${offset}s outside [${earliest}, ${latest}]`);
    assert.equal(playingSource(a,primary).playbackId,first.playbackId);
    assert.equal(b.subtitle,subtitle);
    assert(b.subtitleTicks > 0 && b.subtitleTicks <= afterJoin.remainingTicks+25);
    h.record({audio:'late join',offset,earliest,latest});
    await switchSignal(primary,false);
    await waitForStop();
  }));
  await h.check('audio-controller-queue-stop-and-denial',async()=>{
    await h.command('tp PlayerOne 3.5 -60 2.5');
    await h.command('tp PlayerTwo 3.5 -60 2.5');
    await h.open(h.a,primary,true);
    const browse=await h.visible(h.a,'Browse...');
    await h.a.call('clickWidget',{id:browse.id});
    await selectAudio(h,alternate);
    const save=await h.visible(h.a,'Save');
    await h.a.call('clickWidget',{id:save.id});
    await h.wait(async()=>{
      const nbt=(await h.block(primary)).blockEntity?.nbt??'';
      return nbt.includes(alternate.reference)&&(await h.a.call('snapshot')).screen===null;
    },'speaker configuration differs from the Controller long track');
    await configureController(h,[alternate,long]);
    const denied=await h.open(h.b,controller,false);
    for(const label of ['Play','Stop'])assert(denied.widgets.some(w=>w.text===label&&!w.active));
    await h.b.call('closeScreen');
    await h.open(h.a,controller,true);
    await h.click(h.a,w=>w.text==='Play','owner starts Controller queue');
    const initial=await waitForPlayback(primary);
    for(const client of initial)assert.equal(playingSource(client,primary).dynamicBytes,alternate.bytes);
    const longTrack=await h.wait(async()=>{
      const clients=await Promise.all(dirs.map(snapshot));
      return clients.every((client,index)=>{
        const source=playingSource(client,primary);
        return source?.dynamicBytes===long.bytes&&source.playbackId!==playingSource(initial[index],primary).playbackId;
      })&&clients;
    },'Controller advances to second track on both clients');
    const playingOnA=playingSource(longTrack[0],primary);
    assert.equal((await serverSnapshot(primary)).content,long.reference);
    assert((await h.block(primary)).blockEntity?.nbt.includes(alternate.reference));
    await h.b.call('key',{key:'escape'});
    await h.click(h.b,w=>w.text==='Disconnect','disconnect during the Controller long track');
    await h.wait(async()=>!(await h.server.call('players')).players.some(p=>p.name==='PlayerTwo'),'PlayerTwo disconnected from Controller playback');
    await h.b.call('connect',{address:'127.0.0.1:25665'},{timeoutMs:45000});
    const [continuous,joined]=await waitForPlayback(primary);
    assert.equal(playingSource(continuous,primary).playbackId,playingOnA.playbackId);
    assert.equal(playingSource(joined,primary).dynamicBytes,long.bytes,'Controller playback uses its actual track for late joins');
    assert(playingSource(joined,primary).startOffsetSeconds>playingOnA.startOffsetSeconds);
    assert.equal(joined.subtitle,subtitle);
    h.record({audio:'Controller late join',configured:alternate.reference,playing:long.reference,offset:playingSource(joined,primary).startOffsetSeconds});
    await h.click(h.a,w=>w.text==='Play','owner retriggers Controller queue');
    await h.wait(async()=>{
      const clients=await Promise.all(dirs.map(snapshot));
      return clients.every((client,index)=>{
        const source=playingSource(client,primary);
        return source?.dynamicBytes===alternate.bytes&&source.playbackId!==playingSource(initial[index],primary).playbackId;
      });
    },'Controller restarts queue on retrigger');
    await h.click(h.a,w=>w.text==='Stop','owner stops Controller playback');
    await waitForStop();
    await h.a.call('closeScreen');
  });
  await h.check('audio-level-loop-and-release',async()=>{
    await h.open(h.a,controller,true);
    await h.click(h.a,w=>w.text==='Redstone Mode: PULSE','select LEVEL redstone mode');
    const queue=await h.a.call('snapshot');
    const remove=queue.widgets.filter(w=>w.text==='✕'&&w.visible&&w.active).at(-1);
    assert(remove,'second queue item removable');
    await h.a.call('clickWidget',{id:remove.id});
    await h.click(h.a,w=>w.text==='Save','save looping short queue');
    await h.wait(async () => (await h.a.call('snapshot')).screen===null,'loop settings saved');
    await switchSignal(controller,true);
    const original=await waitForPlayback(primary);
    await h.wait(async()=>{
      const clients=await Promise.all(dirs.map(snapshot));
      return clients.every((client,index)=>{
        const source=playingSource(client,primary);
        return source?.dynamicBytes===alternate.bytes&&source.playbackId!==playingSource(original[index],primary).playbackId;
      });
    },'LEVEL queue loops while powered');
    await switchSignal(controller,false);
    await waitForStop();
  });
  await h.check('audio-playback-permission-after-ownership-transfer',async()=>{
    // The Controller and its target must have compatible owners.
    for(const pos of [primary,controller]){
      const screen=await h.transferScreen(h.a,pos,true);
      const playerField=screen.widgets.find(w=>w.type==='textbox');
      await h.edit(h.a,playerField.id,'PlayerTwo');
      await h.click(h.a,w=>w.text==='移転を依頼','request transfer for playback object');
      const pending=await h.wait(async()=>{
        const state=await h.state().catch(error=>{
          if(error.code==='ENOENT')return null;
          throw error;
        });
        return state?.ownershipTransfers.find(transfer=>transfer.status==='PENDING');
      },'playback object transfer pending');
      await h.a.call('closeScreen');
      await h.transferScreen(h.b,pos,false);
      await h.click(h.b,w=>w.text==='承認','accept transfer for playback object');
      await h.wait(async()=>{
        const state=await h.state();
        return state.ownershipTransfers.some(transfer=>transfer.requestId===pending.requestId&&transfer.status==='COMPLETED');
      },'playback object transfer completed');
      await h.b.call('closeScreen');
    }
    await h.open(h.b,controller,true);
    await h.click(h.b,w=>w.text==='Play','new owner attempts playback without READ');
    await h.command('time query daytime');
    assert.equal((await serverSnapshot(primary)).playing,false, 'transfer must not lend former owner READ');
    await h.b.call('closeScreen');
    // The new block owner must independently have READ before the positive replay below.
    const shared = await web.request('/api/library/' + folder.id + '/permissions', {
      method:'PATCH', headers:{'Content-Type':'application/json','X-ABS-CSRF':'1'},
      body:JSON.stringify({revision:folder.revision,organization:[],others:['READ']}),
    });
    assert.equal(shared.status, 200);
    await h.open(h.b,controller,true);
    await h.click(h.b,w=>w.text==='Play','new owner starts playback');
    const active=await waitForPlayback(primary);
    const denied=await h.open(h.a,controller,false);
    for(const label of ['Play','Stop'])assert(denied.widgets.some(w=>w.text===label&&!w.active));
    await h.a.call('closeScreen');
    const continuing=await waitForPlayback(primary);
    for(const [index,client] of continuing.entries()){
      assert.equal(playingSource(client,primary).playbackId,playingSource(active[index],primary).playbackId);
    }
    await h.click(h.b,w=>w.text==='Stop','new owner stops playback');
    await waitForStop();
    await h.b.call('closeScreen');
  });
  const stopped = await h.wait(async () => {
    const state = await serverSnapshot(primary);
    return !state.playing && state.activeTransfers === 0 && state.outstandingTokens === 0 && state;
  }, 'server released finished transfers and tokens');
  h.record({audio:'released', server:stopped});
  return {transferWindows:windows};
}
