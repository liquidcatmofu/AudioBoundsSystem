import assert from 'node:assert/strict';
import {copyFile} from 'node:fs/promises';
import {join} from 'node:path';
import {createAudioFixtureDirectory, fileHash, root, writeAudioFixture} from '../lib/util.mjs';
import {openWebUi} from './web-session.mjs';
import {harness} from './support.mjs';
import {observe, playingSource} from './audio-observation.mjs';

const target = {dimension:'minecraft:the_nether', x:0, y:180, z:0};
const reference = 'lib:phase5d/audio/long';
const subtitle = 'Nether playback';
const overworld = {...target,dimension:'minecraft:overworld'};
const overworldReference = 'lib:phase5d/audio/alternate-long';
const overworldSubtitle = 'Overworld playback';

export async function dimensionScenario(context) {
  const h = harness(context);
  const client = side => observe(context.clientDirs[side], h.wait, 'audio');
  const server = () => observe(h.serverDir, h.wait, 'audio', target);
  const nether = command => h.command(`execute in ${target.dimension} run ${command}`);
  const surface = command => h.command(`execute in ${overworld.dimension} run ${command}`);
  const move = name => nether(`tp ${name} 1.5 180 2.5`);
  const moveBack = () => surface('tp PlayerTwo 1.5 180 2.5');

  for (const side of context.order === 'ba' ? [h.b,h.a] : [h.a,h.b]) {
    await side.call('connect', {address:'127.0.0.1:25665'}, {timeoutMs:45000});
  }
  const audioDir = join(h.serverDir, 'world/abs_library/phase5d/audio');
  const owner = (await h.server.call('players')).players.find(p => p.name === 'PlayerOne');
  assert(owner && !owner.op);
  await createAudioFixtureDirectory(audioDir, owner.uuid);
  async function seedAudio(id) {
    const file = join(root, 'e2e/fixtures/audio', id+'.ogg');
    const cacheFile = 'phase5d-'+id+'.ogg';
    const contentHash = await fileHash(file);
    await copyFile(file, join(h.serverDir, 'world/abs_cache', cacheFile));
    await writeAudioFixture(join(audioDir, id+'.json'), {
      id, displayName:'Phase 5D '+id, cacheFile, contentHash, durationTicks:900,
    });
    return contentHash;
  }
  const netherHash = await seedAudio('long');
  const overworldHash = await seedAudio('alternate-long');
  assert.notEqual(netherHash,overworldHash);
  const cachedHash = hash => fileHash(join(context.clientDirs.b,'abs_client_cache/audio',hash+'.ogg'));
  await nether('forceload add 0 0');
  await nether('fill 0 179 0 4 179 4 minecraft:stone');
  await move('PlayerOne');
  await h.wait(async () => (await client('a')).dimension === target.dimension, 'PlayerOne entered Nether');
  assert.equal((await client('b')).dimension, 'minecraft:overworld');
  await h.playerCommand(h.a, 'abs ownership place personal');
  await h.command('give PlayerOne abs:speaker');
  await h.wait(async () => (await h.a.call('player')).inventory.some(item => item.item === 'abs:speaker'), 'Nether speaker item sync');
  await h.a.call('selectItem', {item:'abs:speaker'});
  await h.a.call('useOn', {x:0,y:179,z:0,face:'up'});
  await h.wait(async () => (await server()).speakerPresent, 'Nether speaker placed');
  // Seed known audio on the already placed block for this reproduction.
  await nether(`data merge block 0 180 0 {AudioFile:"${reference}",SubtitleEnabled:1b,Subtitle:"${subtitle}"}`);
  await h.wait(async () => (await h.a.call('block', {x:0,y:180,z:0,source:'client'})).id === 'abs:speaker', 'speaker loaded for PlayerOne');
  await surface('forceload add 0 0');
  await surface('fill 0 179 0 4 179 4 minecraft:stone');
  await surface(`setblock 0 180 0 abs:speaker{WorldObjectId:[I;0,0,0,93],WorldObjectOwner:{Kind:"PUBLIC"},OwnershipRevision:0L,AudioFile:"${overworldReference}",SubtitleEnabled:1b,Subtitle:"${overworldSubtitle}"}`);
  await moveBack();
  await h.wait(async()=> (await h.b.call('block',{x:0,y:180,z:0,source:'client'})).id==='abs:speaker','Overworld speaker loaded');
  await surface('setblock 1 180 0 minecraft:redstone_block');
  const original=await h.wait(async()=>{
    const snapshot=await client('b');
    const source=playingSource(snapshot,overworld);
    return snapshot.dimension===overworld.dimension && snapshot.subtitle===overworldSubtitle && source;
  },'PlayerTwo starts the same-coordinate Overworld source');
  assert.equal(await cachedHash(overworldHash),overworldHash);
  await assert.rejects(cachedHash(netherHash),{code:'ENOENT'});
  await nether('setblock 1 180 0 minecraft:redstone_block');
  const before = await h.wait(async () => {
    const state=await client('a');
    return playingSource(state, target) && state;
  }, 'Nether playback established on PlayerOne');
  const beforeMove=await server();
  assert(beforeMove.playing && beforeMove.remainingTicks > 200);
  h.record({dimensionPlayback:'before-move', control:before, server:beforeMove});

  await h.check('dimension-synchronizes-active-speaker', async () => {
    await move('PlayerTwo');
    const arrival = await h.wait(async () => {
      const state = await client('b');
      if(state.dimension !== target.dimension)return false;
      return (await h.b.call('block', {x:0,y:180,z:0,source:'client'})).id === 'abs:speaker' && state;
    }, 'PlayerTwo entered Nether and loaded the speaker chunk');
    await nether('execute if entity @a[name=PlayerTwo,x=1.5,y=180,z=2.5,distance=..3]');
    h.record({dimensionPlayback:'arrived', client:arrival});
    const arrivalTick=(await server()).gameTick;
    const after = await h.wait(async () => {
      const destination=await client('b'), active=await server();
      assert(active.playing && active.remainingTicks > 0, 'source must remain active during the observation window');
      if(playingSource(destination,target)||active.gameTick-arrivalTick>=100)return {destination,active};
      return false;
    }, 'destination playback or 100 server ticks');
    const control=await client('a');
    const controlSource=playingSource(control,target);
    assert.equal(controlSource?.playbackId, playingSource(before,target).playbackId, 'PlayerOne playback continued uninterrupted');
    h.record({dimensionPlayback:'observation', arrivalTick, ...after, control});
    const synchronized=playingSource(after.destination,target);
    assert(synchronized, 'PlayerTwo reached the active Nether speaker without starting playback');
    assert(synchronized.startOffsetSeconds > 0, 'synchronized playback should start partway into the track');
    assert.equal(after.destination.subtitle,subtitle);
    assert.notEqual(synchronized.playbackId,original.playbackId);
    assert.equal(after.destination.activeSources,1);
    assert.equal(after.destination.dynamicResources,1);
    assert.equal(await cachedHash(netherHash),netherHash);
    assert.equal(await cachedHash(overworldHash),overworldHash);
    h.record({dimensionPlayback:'separate cache entries',netherHash,overworldHash});
  });
  await h.check('dimension-round-trip-and-cleanup', async()=>{
    await moveBack();
    const returned=await h.wait(async()=>{
      const snapshot=await client('b');
      return snapshot.dimension===overworld.dimension && snapshot.subtitle===overworldSubtitle &&
        playingSource(snapshot,overworld) && snapshot;
    },'return to continuing Overworld session');
    const again=playingSource(returned,overworld);
    assert.notEqual(again.playbackId,original.playbackId);
    assert(again.startOffsetSeconds>original.startOffsetSeconds);
    assert.equal(returned.activeSources,1);
    await nether('setblock 1 180 0 minecraft:air');
    await h.wait(async()=>{
      const snapshot=await client('a');
      return snapshot.sources.length===0 && snapshot.subtitleTicks===0 && snapshot.dynamicResources===0;
    },'Nether source stopped and released');
    assert.equal(playingSource(await client('b'),overworld)?.playbackId,again.playbackId);
    await move('PlayerTwo');
    const cleared=await h.wait(async()=>{
      const snapshot=await client('b');
      return snapshot.dimension===target.dimension && snapshot.sources.length===0 &&
        snapshot.downloads===0 && snapshot.clientTransfers===0 && snapshot.dynamicResources===0 &&
        snapshot.streamingChannelsUsed===0 && snapshot.subtitleTicks===0 && snapshot;
    },'leaving the active Overworld source releases all playback state');
    h.record({dimensionPlayback:'round-trip',returned,cleared});
  });
  await h.check('revoked-cache-hit-after-dimension-change-and-reconnect', async () => {
    const web = await openWebUi(h, context.clientDirs.a);
    const source = () => observe(h.serverDir,h.wait,'audio',overworld);
    const response = await web.request('/api/library/phase5d/permissions', {
      method:'PATCH', headers:{'X-ABS-CSRF':'1','Content-Type':'application/json'},
      body:JSON.stringify({revision:0,organization:[],others:[]}),
    });
    assert.equal(response.status, 200);
    async function noResync() {
      await h.wait(async () => (await client('b')).dimension === overworld.dimension &&
        (await h.b.call('block',{x:0,y:180,z:0,source:'client'})).id === 'abs:speaker', 'loaded revoked speaker');
      const start = await source();
      assert(start.playing && start.remainingTicks > 60);
      await h.wait(async () => {
        const state = await client('b'), active = await source();
        assert(active.playing && active.remainingTicks <= start.remainingTicks);
        assert.equal(state.sources.length + state.downloads + state.clientTransfers + state.subtitleTicks, 0);
        return active.gameTick - start.gameTick >= 40;
      }, 'no new notification for a revoked but cached interval');
      assert.equal(await cachedHash(overworldHash),overworldHash);
    }
    await moveBack();
    await noResync();
    await h.b.call('key',{key:'escape'});
    await h.click(h.b,w=>w.text==='Disconnect','disconnect PlayerTwo');
    await h.wait(async()=>!(await h.server.call('players')).players.some(p=>p.name==='PlayerTwo'),'PlayerTwo disconnected');
    await h.b.call('connect',{address:'127.0.0.1:25665'},{timeoutMs:45000});
    await noResync();
    await surface('setblock 1 180 0 minecraft:air');
  });
}
