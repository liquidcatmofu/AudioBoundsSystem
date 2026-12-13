import assert from 'node:assert/strict';
import {copyFile,mkdir,stat} from 'node:fs/promises';
import {join} from 'node:path';
import {createAudioFixtureDirectory, fileHash,root,writeAudioFixture} from '../lib/util.mjs';
import {collectWaveWindows,waveFrame} from '../lib/wave-probe.mjs';
import {offsets,profiles,referenceBounds} from '../lib/acoustic-bounds.mjs';
import {observe,playingSource} from './audio-observation.mjs';
import {harness} from './support.mjs';

const speaker={x:0,y:-58,z:0,dimension:'minecraft:overworld'};
const block={x:speaker.x,y:speaker.y,z:speaker.z};
const center=[speaker.x+0.5,speaker.y+0.5,speaker.z+0.5];
const reference='lib:phase6c/audio/long';
const sha256='43c05f765ef224d534af09de20e9a20d4df33067966ec18a758214d957a974f9';
const close=(left,right)=>Array.isArray(left)&&left.length===right?.length&&
  left.every((value,index)=>Math.abs(value-right[index])<0.01);

export async function acousticBoundsScenario(context) {
  const {a,command,wait,check,record,serverDir}=harness(context);
  const cwd=context.clientDirs.a, points=[], windows=[];
  const frame=()=>waveFrame(cwd);
  const snapshot=()=>observe(cwd,wait,'audio-bounds');
  const cached=join(cwd,'abs_client_cache/audio',`${sha256}.ogg`);
  const serverState=()=>observe(serverDir,wait,'audio',speaker);
  let playbackId, durationBytes;

  async function position(location) {
    const offset=offsets[location];
    const feet=center.map((coordinate,index)=>coordinate+offset[index]);
    await command(`tp PlayerOne ${feet.join(' ')} 0 0`);
    return {offset,feet};
  }

  async function sample(name,location,bounds,baseline=false) {
    const {offset,feet}=await position(location);
    const clientBlock=bounds?await a.call('block',{...block,source:'client'}):null;
    if(clientBlock)assert(clientBlock.loaded&&clientBlock.id==='abs:speaker','Speaker missing from the loaded client chunk');
    let latest;
    try {
      const state=await wait(async()=>{
        latest=await snapshot();
        if(!latest.engineLoaded||!latest.playerPosition?.every((value,i)=>Math.abs(value-feet[i])<5e-5)||!close(latest.cameraYawPitch,[0,0])||
          !close(latest.cameraPosition,latest.listenerPosition)||
          !close(latest.cameraOrientation,latest.listenerOrientation))return false;
        assert.equal(latest.audioDevice,'Wave File Writer');
        assert.equal(latest.masterVolume,1);
        assert.equal(latest.blocksVolume,1);
        if(!bounds)return latest.activeSources===0&&latest.channels===0?latest:false;
        const source=playingSource(latest,speaker);
        if(!source||latest.activeSources!==1||latest.channels!==1||latest.downloads!==0||
          Math.abs(source.gain-source.openAlGain)>1e-7)return false;
        return latest;
      },`settled client position and audio state at ${name}`);
      const observed=await frame();
      const source=bounds?playingSource(state,speaker):null;
      const server=bounds?await serverState():null;
      if(source) {
        playbackId??=source.playbackId;
        assert.equal(source.playbackId,playbackId,'Client restarted the active source');
        assert.deepEqual(source.sourceCenter,center);
        assert.equal(source.dynamicBytes,durationBytes);
        assert(server.chunkLoaded&&server.speakerPresent&&server.playing&&server.remainingTicks>0,'Server playback or source chunk lost');
        assert.equal(server.content,reference);
      }
      const pose={feet:state.playerPosition,camera:state.cameraPosition,cameraYawPitch:state.cameraYawPitch,
        cameraOrientation:state.cameraOrientation,listener:state.listenerPosition,listenerOrientation:state.listenerOrientation};
      points.push({name,location,offset,center,bounds,reference:baseline,observed,server,
        client:{pose,engineLoaded:state.engineLoaded,chunkLoaded:clientBlock?.loaded,speaker:clientBlock?.id,source}});
      windows.push(...await collectWaveWindows(frame,wait,name,observed));
      if(source) {
        const tail=playingSource(await snapshot(),speaker);
        assert.equal(tail?.playbackId,playbackId,'Playback did not survive the measurement window');
        points.at(-1).client.windowEndSource=tail;
      }
      record({acousticPoint:name,location,offset,observed,gain:source?.gain,openAlGain:source?.openAlGain});
    } catch(error) {
      record({acousticPointFailure:name,latest});
      throw error;
    }
  }

  async function runProfile(name,bounds,locations) {
    await position('near');
    await command(`setblock ${speaker.x} ${speaker.y} ${speaker.z} abs:speaker{WorldObjectId:[I;0,0,0,96],WorldObjectOwner:{Kind:"PUBLIC"},OwnershipRevision:0L,AudioFile:"${reference}",Bounds:{Shape:"${bounds.shape}",Radius:${bounds.radius}.0d,Width:${bounds.width}.0d,Depth:${bounds.depth}.0d,Height:${bounds.height}.0d},FalloffCurve:"${bounds.curve}"}`);
    await wait(async()=>(await a.call('block',{...block,source:'client'})).id==='abs:speaker','speaker placed in client chunk');
    await command(`setblock -1 ${speaker.y} 0 minecraft:redstone_block`);
    playbackId=null;
    for(const location of locations) {
      await sample(`${name}/${location}`,location==='return'?'near':location,bounds,name==='reference');
    }
    await command(`setblock -1 ${speaker.y} 0 minecraft:air`);
    await wait(async()=>{const state=await snapshot();return state.activeSources===0&&state.channels===0;},'source and channel released');
    if(name==='reference')assert.equal(await fileHash(cached),sha256);
    await command(`setblock ${speaker.x} ${speaker.y} ${speaker.z} minecraft:air`);
  }

  await check('acoustic-bounds-fixture',async()=>{
    await context.connectClient(a);
    await command('gamemode spectator PlayerOne');
    const fixture=join(root,'e2e/fixtures/audio/long.ogg');
    assert.equal(await fileHash(fixture),sha256);
    durationBytes=(await stat(fixture)).size;
    const library=join(serverDir,'world/abs_library/phase6c/audio');
    await createAudioFixtureDirectory(library);
    await mkdir(join(serverDir,'world/abs_cache'),{recursive:true});
    await copyFile(fixture,join(serverDir,'world/abs_cache/phase6c-long.ogg'));
    await writeAudioFixture(join(library,'long.json'),{id:'long',displayName:'Phase 6C',cacheFile:'phase6c-long.ogg',contentHash:sha256,durationTicks:900});
    await assert.rejects(stat(cached),{code:'ENOENT'});
    await sample('silent','near',null);
  });
  await check('acoustic-bounds-reference',()=>runProfile('reference',referenceBounds,Object.keys(offsets)));
  for(const profile of profiles)await check(`acoustic-bounds-${profile.name}`,()=>runProfile(profile.name,profile.bounds,profile.points));
  return {points,windows};
}
