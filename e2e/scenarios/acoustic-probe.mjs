import assert from 'node:assert/strict';
import {copyFile,mkdir} from 'node:fs/promises';
import {join} from 'node:path';
import {setInterval} from 'node:timers/promises';
import {fileHash,root,writeJson} from '../lib/util.mjs';
import {waveFrame} from '../lib/wave-probe.mjs';
import {observe,playingSource} from './audio-observation.mjs';
import {harness} from './support.mjs';

export const acousticStates = ['silent','a','quiet','mirrored','both','b','stopped'];
const fixtures = [
  {id:'long',sha256:'43c05f765ef224d534af09de20e9a20d4df33067966ec18a758214d957a974f9'},
  {id:'alternate-long',sha256:'3c48c96f314ccc95b9ced616c25a132f69fbbfb01964ada5aba3e5d18aa1e9c1'}
];
const sources = [
  {x:0,z:0,fixture:fixtures[0]},
  {x:0,z:4,fixture:fixtures[1]},
  {x:16,z:0,fixture:fixtures[0]}
].map(source=>({...source,y:-60,reference:`lib:phase6b/audio/${source.fixture.id}`}));
const near = 4, far = 8;
const gainAt = (distance,z=0) => 1-Math.hypot(distance,0.5,z)/16;
export const gainRatio = gainAt(far)/gainAt(near);
export const settleFrames = 24000;
export const windowFrames = 24000;

export async function acousticProbeScenario(context) {
  const {a,command,wait,check,record,serverDir} = harness(context);
  const cwd = context.clientDirs.a, windows = [], transitions = {};
  const frame = () => waveFrame(cwd);
  const snapshot = () => observe(cwd,wait,'audio-calibration');
  await check('acoustic-probe-fixture',async()=>{
    await context.connectClient(a);
    await command('tp PlayerOne 4.5 -60 0.5 0 0');
    const library = join(serverDir,'world/abs_library/phase6b/audio');
    await mkdir(library,{recursive:true});
    for (const {id,sha256} of fixtures) {
      const fixture = join(root,`e2e/fixtures/audio/${id}.ogg`);
      assert.equal(await fileHash(fixture),sha256);
      const cacheFile = `phase6b-${id}.ogg`;
      await copyFile(fixture,join(serverDir,'world/abs_cache',cacheFile));
      await writeJson(join(library,`${id}.json`),{id,displayName:id,cacheFile,contentHash:sha256,durationTicks:900});
    }
    for (const source of sources) {
      await command(`setblock ${source.x} ${source.y} ${source.z} abs:speaker{AudioFile:"${source.reference}",Bounds:{Shape:"SPHERE",Radius:16.0d,Width:16.0d,Depth:16.0d,Height:16.0d},FalloffCurve:"LINEAR"}`);
      await wait(async()=>(await a.call('block',{x:source.x,y:source.y,z:source.z,source:'client'})).id==='abs:speaker','speaker loaded on client');
    }
  });

  async function observeSources(expected, distance) {
    const state = await wait(async()=>{
      const current = await snapshot();
      if (current.engineLoaded) assert.equal(current.audioDevice,'Wave File Writer','Unexpected Minecraft audio device');
      if (current.channels !== expected.length || current.playerPosition?.[0] !== distance+0.5 ||
        current.playerPosition[1] !== -60 || current.playerPosition[2] !== 0.5 ||
        current.playerYaw % 360 !== 0) return false;
      return sources.every((source,index)=>{
        const row = playingSource(current,source);
        if (!expected.includes(index)) return !row;
        return row && Math.abs(row.openAlGain-gainAt(distance-source.x,source.z))<0.002;
      }) ? current : false;
    },'expected OpenAL sources');
    assert.equal(state.masterVolume,1);
    assert.equal(state.blocksVolume,1);
    record({acousticSources:expected,client:state});
    return state;
  }
  async function sample(name, expected, distance, operations=[]) {
    const before = await frame();
    const began = performance.now(), written = [{frame:before,ms:0}], sampler = new AbortController();
    let samplingError;
    const sampling = (async()=>{
      try {
        for await (const _ of setInterval(20,null,{signal:sampler.signal})) {
          written.push({frame:await frame(),ms:performance.now()-began});
        }
      } catch(error) { if(error.name!=='AbortError') samplingError=error; }
    })();
    let start,end;
    try {
      for (const operation of operations) await command(operation);
      const acknowledged = await frame();
      const state = await observeSources(expected,distance);
      const observed = await frame();
      transitions[name] = {before,acknowledged,observed,operations,written,
        observedMs:performance.now()-began,openAlGains:expected.map(index=>playingSource(state,sources[index]).openAlGain)};
      start = observed+settleFrames;
      end = start+2*windowFrames;
      await wait(async()=>(await frame()) >= end,`Wave Writer fills ${name} windows`);
      for (let index=0; index<2; index++) {
        windows.push({name:`${name}/${index+1}`,start:start+index*windowFrames,end:start+(index+1)*windowFrames});
      }
    } finally {
      sampler.abort();
      await sampling;
    }
    if (samplingError) throw samplingError;
    const {acknowledged,observed} = transitions[name];
    record({acousticState:name,before,acknowledged,observed,operations,start,end});
  }
  const signal = ({x,y,z},on)=>`setblock ${x-1} ${y} ${z} minecraft:${on?'redstone_block':'air'}`;
  const [primary,alternate,mirrored]=sources;
  await check('acoustic-probe-frame-windows',async()=>{
    await sample('silent',[],near);
    await sample('a',[0],near,[signal(primary,true)]);
    await sample('quiet',[0],far,['tp PlayerOne 8.5 -60 0.5 0 0']);
    await sample('mirrored',[2],far,[signal(primary,false),signal(mirrored,true)]);
    await sample('both',[1,2],far,[signal(alternate,true)]);
    await sample('b',[1],far,[signal(mirrored,false)]);
    await sample('stopped',[],far,[signal(alternate,false)]);
  });
  return {sources,windows,transitions};
}
