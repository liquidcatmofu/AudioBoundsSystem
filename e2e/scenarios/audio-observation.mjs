import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {readFile, rename, unlink, writeFile} from 'node:fs/promises';
import {join} from 'node:path';

export async function observe(dir, wait, kind, target) {
  const nonce = randomUUID();
  const request = join(dir, 'runtime-probe.request');
  const temporary = request + '.audio-tmp';
  const privateResponse = kind === 'web-session';
  const response = join(dir, `runtime-probe-${nonce}.${privateResponse ? 'private' : 'json'}`);
  const parameters = target ? ` ${target.dimension} ${target.x} ${target.y} ${target.z}` : '';
  await writeFile(temporary, `${nonce} ${kind}${parameters}`, {mode: 0o600});
  try {
    await wait(async () => {
      try {
        await rename(temporary, request);
        return true;
      } catch (error) {
        if (process.platform === 'win32' && ['EPERM','EACCES','EBUSY'].includes(error.code)) return false;
        throw error;
      }
    }, 'publish RuntimeProbe request');
    return await wait(async () => {
      try {
        const snapshot = JSON.parse(await readFile(response, 'utf8'));
        if (snapshot.nonce !== nonce) return false;
        assert(!snapshot.error, privateResponse ? 'Web session observation failed' : JSON.stringify(snapshot));
        return snapshot;
      } catch (error) {
        if (error.code === 'ENOENT' || error instanceof SyntaxError) return false;
        throw error;
      }
    }, `${kind} RuntimeProbe response`);
  } finally {
    await unlink(response).catch(error => { if (error.code !== 'ENOENT') throw error; });
  }
}

export function playingSource(snapshot, {x,y,z}) {
  assert.equal(snapshot.engineLoaded, true, 'Minecraft SoundEngine failed to start');
  assert.equal(snapshot.omittedSources, 0, 'audio observation is incomplete');
  return snapshot.sources.find(source => source.position.join(',') === `${x},${y},${z}` &&
    source.managed && source.soundManagerActive && source.openAlSample === 'sampled' &&
    source.openAlState === 0x1012);
}
