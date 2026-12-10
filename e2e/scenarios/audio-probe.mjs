import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {access, copyFile, mkdir, readFile, rename, writeFile} from 'node:fs/promises';
import {join} from 'node:path';
import {fileHash, root, writeJson} from '../lib/util.mjs';
import {harness} from './support.mjs';

const reference = 'lib:phase5a/audio/long';
const subtitle = '音声観測テスト';

export async function audioProbeScenario(context) {
  const {a, command, wait, check, record, serverDir} = harness(context);
  const clientDir = context.clientDirs.a;
  let baseline, playing, progressed, released;

  async function observe(dir) {
    const nonce = randomUUID();
    const request = join(dir, 'runtime-probe.request');
    const temporary = request + '.audio-tmp';
    await writeFile(temporary, nonce + ' audio');
    await rename(temporary, request);
    return wait(async () => {
      let raw;
      try { raw = await readFile(join(dir, 'runtime-probe.json'), 'utf8'); }
      catch (error) { if (error.code === 'ENOENT') return false; throw error; }
      let snapshot;
      try { snapshot = JSON.parse(raw); }
      catch (error) { if (error instanceof SyntaxError) return false; throw error; }
      if (snapshot.nonce !== nonce) return false;
      assert(!snapshot.error, JSON.stringify(snapshot));
      return snapshot;
    }, 'audio RuntimeProbe response');
  }

  await check('audio-probe-engine-ready', async () => {
    await a.call('connect', {address: '127.0.0.1:25665'}, {timeoutMs: 45000});
    await command('tp PlayerOne 1.5 -60 2.5');
    baseline = await observe(clientDir);
    record({audioProbe: 'baseline', client: baseline});
    assert.equal(baseline.engineLoaded, true);
    assert.equal(baseline.dimension, 'minecraft:overworld');
    assert.equal(baseline.channels, 0);
    assert.equal(baseline.streamingChannelsUsed, 0);
    assert(baseline.masterVolume > 0 && baseline.blocksVolume > 0, 'audio categories enabled');
  });

  const fixture = join(root, 'e2e/fixtures/audio/long.ogg');
  const contentHash = await fileHash(fixture);
  assert.equal(contentHash, '43c05f765ef224d534af09de20e9a20d4df33067966ec18a758214d957a974f9');
  // Seed only the server world for the observation PoC.
  const audioDir = join(serverDir, 'world/abs_library/phase5a/audio');
  const cacheFile = 'phase5a-long.ogg';
  await mkdir(audioDir, {recursive: true});
  await copyFile(fixture, join(serverDir, 'world/abs_cache', cacheFile));
  await writeJson(join(audioDir, 'long.json'), {id: 'long', displayName: 'Phase 5A', cacheFile, contentHash, durationTicks: 900});
  const downloaded = join(clientDir, 'abs_client_cache/audio', contentHash + '.ogg');
  await assert.rejects(access(downloaded), {code: 'ENOENT'});

  await check('audio-probe-play-and-progress', async () => {
    await command(`setblock 0 -60 0 abs:speaker{AudioFile:"${reference}",SubtitleEnabled:1b,Subtitle:"${subtitle}"}`);
    await wait(async () => (await a.call('block', {x: 0, y: -60, z: 0, source: 'client'})).id === 'abs:speaker', 'speaker chunk on client');
    await command('setblock -1 -60 0 minecraft:redstone_block');
    let latest;
    try {
      playing = await wait(async () => {
        latest = await observe(clientDir);
        return latest.openAlState === 0x1012 && latest.openAlSeconds > 0 ? latest : false; // AL_PLAYING
      }, 'OpenAL source enters AL_PLAYING and advances');
      progressed = await wait(async () => {
        latest = await observe(clientDir);
        return latest.openAlState === 0x1012 && latest.openAlSeconds > playing.openAlSeconds ? latest : false;
      }, 'OpenAL source offset increases between observations');
    } finally {
      record({audioProbe: 'playing', first: playing, second: progressed, latest});
    }
    const server = await observe(serverDir);
    record({audioProbe: 'server playing', server, contentHash});
    assert.equal(server.playing, true);
    assert.equal(server.content, reference);
    assert(server.remainingTicks > 0 && server.remainingTicks <= 900);
    assert.equal(playing.activeSources, 1);
    assert.equal(playing.soundManagerActive, true);
    assert.equal(playing.streamingChannelsUsed, 1);
    assert.equal(playing.dynamicResources, 1);
    assert.equal(playing.subtitle, subtitle);
    assert(playing.subtitleTicks > 0);
    assert.equal(await fileHash(downloaded), contentHash);
  });

  await check('audio-probe-stop-and-release', async () => {
    await command('setblock -1 -60 0 minecraft:air');
    let latest;
    try {
      released = await wait(async () => {
        latest = await observe(clientDir);
        return latest.channels === 0 && latest.streamingChannelsUsed === 0 && latest.activeSources === 0 &&
          latest.dynamicResources === 0 && latest.downloads === 0 &&
          latest.clientTransfers === 0 && latest.subtitleTicks === 0 &&
          latest.subtitle === '' && !latest.soundManagerActive ? latest : false;
      }, 'client audio resources and subtitle released');
    } finally {
      record({audioProbe: 'stopped', client: latest});
    }
    const server = await observe(serverDir);
    record({audioProbe: 'server stopped', server});
    assert.equal(server.playing, false);
    assert.equal(server.activeTransfers, 0);
    assert.equal(server.outstandingTokens, 0);
  });
  return {baseline, playing, progressed, released, contentHash};
}
