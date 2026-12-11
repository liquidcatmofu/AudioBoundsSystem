import assert from 'node:assert/strict';
import {access, copyFile, mkdir} from 'node:fs/promises';
import {join} from 'node:path';
import {fileHash, root, writeJson} from '../lib/util.mjs';
import {harness} from './support.mjs';
import {observe, playingSource} from './audio-observation.mjs';

const reference = 'lib:phase5a/audio/long';
const subtitle = '音声観測テスト';

export async function audioProbeScenario(context, captureWindow) {
  const {a, command, wait, check, record, serverDir} = harness(context);
  const clientDir = context.clientDirs.a;
  let baseline, playing, progressed, released;

  const target = {dimension: 'minecraft:overworld', x: 0, y: -60, z: 0};
  const clientSnapshot = () => observe(clientDir, wait, 'audio');
  const serverSnapshot = () => observe(serverDir, wait, 'audio', target);

  await check('audio-probe-engine-ready', async () => {
    await a.call('connect', {address: '127.0.0.1:25665'}, {timeoutMs: 45000});
    await command('tp PlayerOne 1.5 -60 2.5' + (captureWindow ? ' 0 0' : ''));
    baseline = await clientSnapshot();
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
    await captureWindow?.('before');
    await command('setblock -1 -60 0 minecraft:redstone_block');
    let latest;
    try {
      playing = await wait(async () => {
        latest = await clientSnapshot();
        return playingSource(latest, target)?.openAlBufferSeconds > 0 ? latest : false;
      }, 'OpenAL source enters AL_PLAYING and advances');
      progressed = await wait(async () => {
        latest = await clientSnapshot();
        return playingSource(latest, target)?.openAlBufferSeconds > playingSource(playing, target).openAlBufferSeconds ? latest : false;
      }, 'OpenAL source offset increases between observations');
    } finally {
      record({audioProbe: 'playing', first: playing, second: progressed, latest});
    }
    const server = await serverSnapshot();
    record({audioProbe: 'server playing', server, contentHash});
    assert.equal(server.playing, true);
    assert.equal(server.content, reference);
    assert(server.remainingTicks > 0 && server.remainingTicks <= 900);
    assert.equal(playing.activeSources, 1);
    assert.equal(playingSource(playing, target).soundManagerActive, true);
    assert.equal(playing.streamingChannelsUsed, 1);
    assert.equal(playing.dynamicResources, 1);
    assert.equal(playing.subtitle, subtitle);
    assert(playing.subtitleTicks > 0);
    assert.equal(await fileHash(downloaded), contentHash);
    await captureWindow?.('playing');
    if (captureWindow) assert(playingSource(await clientSnapshot(), target), 'Source stopped before the PCM window finished');
  });

  await check('audio-probe-stop-and-release', async () => {
    await command('setblock -1 -60 0 minecraft:air');
    let latest;
    try {
      released = await wait(async () => {
        latest = await clientSnapshot();
        return latest.channels === 0 && latest.streamingChannelsUsed === 0 && latest.activeSources === 0 &&
          latest.dynamicResources === 0 && latest.downloads === 0 &&
          latest.clientTransfers === 0 && latest.subtitleTicks === 0 &&
          latest.subtitle === '' && latest.sources.length === 0 ? latest : false;
      }, 'client audio resources and subtitle released');
    } finally {
      record({audioProbe: 'stopped', client: latest});
    }
    const server = await serverSnapshot();
    record({audioProbe: 'server stopped', server});
    assert.equal(server.playing, false);
    assert.equal(server.activeTransfers, 0);
    assert.equal(server.outstandingTokens, 0);
    await captureWindow?.('after');
  });
  return {baseline, playing, progressed, released, contentHash};
}
