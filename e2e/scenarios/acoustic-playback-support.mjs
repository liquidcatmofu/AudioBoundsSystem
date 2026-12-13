import assert from 'node:assert/strict';
import {copyFile,mkdir,stat} from 'node:fs/promises';
import {join} from 'node:path';
import {createAudioFixtureDirectory, fileHash,root,writeAudioFixture} from '../lib/util.mjs';
import {collectWaveWindows,waveFrame,windowFrames} from '../lib/wave-probe.mjs';
import {observe} from './audio-observation.mjs';
import {harness} from './support.mjs';

export async function seedPlayback(h,id,durationTicks,expectedHash) {
  const file=join(root,'e2e/fixtures/audio',id+'.ogg');
  const contentHash=await fileHash(file), bytes=(await stat(file)).size;
  if(expectedHash)assert.equal(contentHash,expectedHash);
  const library=join(h.serverDir,'world/abs_library/phase6d/audio'), cacheFile=`phase6d-${id}.ogg`;
  await createAudioFixtureDirectory(library);
  await mkdir(join(h.serverDir,'world/abs_cache'),{recursive:true});
  await copyFile(file,join(h.serverDir,'world/abs_cache',cacheFile));
  await writeAudioFixture(join(library,id+'.json'),{id,displayName:id,cacheFile,contentHash,durationTicks});
  return {reference:`lib:phase6d/audio/${id}`,bytes,contentHash,cacheFile,durationTicks};
}

export function pcmPlayback(context,side='a') {
  const h=harness(context), cwd=context.clientDirs[side], stages=[], windows=[];
  const frame=()=>waveFrame(cwd);
  const snapshot=()=>observe(cwd,h.wait,'audio-bounds');
  const serverAt=target=>observe(h.serverDir,h.wait,'audio',target);
  async function waitFor(predicate,label) {
    let latest;
    try {
      return await h.wait(async()=>{
        latest=await snapshot();
        if(latest.engineLoaded)assert.equal(latest.audioDevice,'Wave File Writer');
        return predicate(latest)&&latest;
      },label);
    } catch(error) { h.record({playbackObservationFailure:label,latest}); throw error; }
  }
  async function sample(name,tones,before,state,{continuing,group}={}) {
    const observed=await frame();
    const bufferObservations=[];
    const trace=(cursor,snapshot)=>bufferObservations.push({cursor,otherSounds:snapshot.otherSounds,
      omittedOtherSounds:snapshot.omittedOtherSounds,sources:snapshot.sources.map(source=>({
        id:source.playbackId,seconds:source.openAlBufferSeconds,queued:source.buffersQueued,processed:source.buffersProcessed
      }))});
    const pair=await collectWaveWindows(async()=>{
      const cursor=await frame();
      if(group!=='seek')trace(cursor,await snapshot());
      return cursor;
    },h.wait,name,observed);
    const tail=await snapshot();
    if(continuing)assert(continuing(tail),`Playback changed within ${name}`);
    assert(pair[1].end-pair[0].start===2*windowFrames);
    windows.push(...pair);
    trace(observed,state);
    trace(await frame(),tail);
    bufferObservations.sort((a,b)=>a.cursor-b.cursor);
    const sample={name,tones,before,observed,state,tail,group,bufferObservations};
    stages.push(sample);
    h.record({pcmPlayback:name,tones,before,observed,group,firstFrame:pair[0].start,endFrame:pair[1].end,
      playbackIds:state.sources.map(source=>source.playbackId)});
    return sample;
  }
  return {h,cwd,frame,snapshot,serverAt,waitFor,sample,stages,windows};
}
