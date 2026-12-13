import assert from 'node:assert/strict';
import {join} from 'node:path';
import {fileHash,until} from '../lib/util.mjs';
import {markAudioBoundary,observe,playingSource} from './audio-observation.mjs';
import {pcmPlayback,seedPlayback} from './acoustic-playback-support.mjs';

const surface={x:0,y:180,z:0,dimension:'minecraft:overworld'};
const nether={...surface,dimension:'minecraft:the_nether'};
const title={ [surface.dimension]:'Overworld PCM pattern', [nether.dimension]:'Nether PCM pattern' };
export const patternSegments=Object.freeze([
  {start:0,end:7,hz:440},{start:7,end:23,hz:880},{start:23,end:52,hz:1320}
]);
const hash='01dc9492347bf483b473fce2e273096272859c0da9548b6f40ba5c7632b39ebb';

export async function acousticSyncScenario(context) {
  const p=pcmPlayback(context,'b'), {h,frame,sample,serverAt,waitFor}=p, transferWindows=[];
  const run=(target,command)=>h.command(`execute in ${target.dimension} run ${command}`);
  const signal=(target,on)=>run(target,`setblock -1 180 0 minecraft:${on?'redstone_block':'air'}`);
  const move=(target,player)=>run(target,`tp ${player} 4.5 180 0.5 0 0`);
  const control=()=>observe(context.clientDirs.a,h.wait,'audio');
  const pattern=await seedPlayback(h,'time-pattern',1040,hash);
  const cached=dir=>fileHash(join(dir,'abs_client_cache/audio',`${hash}.ogg`));
  const expected=(state,target)=>state.dimension===target.dimension&&state.subtitle===title[target.dimension]&&
    state.activeSources===1&&state.channels===1&&state.dynamicResources===1&&state.clientTransfers===0&&state.downloads===0&&
    playingSource(state,target)?.dynamicBytes===pattern.bytes;
  const elapsed=state=>(pattern.durationTicks-state.remainingTicks)*0.05;
  const progress=(target,atLeast)=>until(async()=>{
    context.assertRunning();
    const state=await serverAt(target);
    assert(state.playing&&state.speakerPresent&&state.chunkLoaded,'Active pattern or source chunk lost');
    return elapsed(state)>=atLeast&&state;
  },{timeoutMs:30000,intervalMs:200,signal:context.signal,label:`Pattern reaches ${atLeast}s`});
  async function transferred(id,bytes,operation) {
    await markAudioBoundary(h.serverDir,h.wait,'begin',id);
    const value=await operation();
    await markAudioBoundary(h.serverDir,h.wait,'end',id);
    transferWindows.push({id,files:[{file:pattern.cacheFile,expected:bytes}]});
    return value;
  }
  async function measureArrival(name,target,segment,operation) {
    const before=await frame(), dispatch=await serverAt(target);
    await operation();
    const arrived=await waitFor(state=>expected(state,target),name);
    const observed=await serverAt(target);
    const channel=playingSource(arrived,target), offset=channel.startOffsetSeconds;
    assert(observed.playing&&observed.startedAtNanos===dispatch.startedAtNanos,'Destination session changed');
    assert(offset>=elapsed(dispatch)-0.25&&offset<=elapsed(observed)+0.75,`Start offset ${offset} outside server tick observations`);
    assert(offset>=segment.start+0.5&&offset<segment.end-2,'Start offset outside the predeclared frequency segment');
    assert.equal((await h.b.call('block',{x:0,y:180,z:0,source:'client'})).loaded,true);
    const observation=await sample(name,[segment.hz],before,arrived,{group:'seek',continuing:tail=>
      expected(tail,target)&&playingSource(tail,target).playbackId===channel.playbackId});
    const end=await serverAt(target);
    assert(elapsed(end)<segment.end-0.5,'PCM window may cross a frequency boundary');
    assert.equal(await cached(p.cwd),hash);
    observation.seek={segment,offset,earliest:elapsed(dispatch)-0.25,latest:elapsed(observed)+0.75,
      dispatch,observed,end};
    return channel;
  }

  await h.check('acoustic-sync-prime-cache',async()=>{
    await context.connectClient(h.a);
    await context.connectClient(h.b);
    for(const target of [surface,nether]) {
      await run(target,'forceload add 0 0');
      await run(target,'fill 0 179 0 5 179 2 minecraft:stone');
      await run(target,`setblock 0 180 0 abs:speaker{WorldObjectId:[I;0,0,0,${target===surface?91:92}],WorldObjectOwner:{Kind:"PUBLIC"},OwnershipRevision:0L,AudioFile:"${pattern.reference}",SubtitleEnabled:1b,Subtitle:"${title[target.dimension]}",FalloffCurve:"LINEAR"}`);
    }
    await move(surface,'PlayerOne');
    await move(surface,'PlayerTwo');
    await h.wait(async()=>(await h.b.call('block',{x:0,y:180,z:0,source:'client'})).id==='abs:speaker','Overworld speaker loaded');
    await assert.rejects(cached(p.cwd),{code:'ENOENT'});
    await transferred('cold-pattern',pattern.bytes*2,async()=>{
      const before=await frame();
      await signal(surface,true);
      const initial=await waitFor(state=>expected(state,surface),'cold pattern on PlayerTwo');
      await h.wait(async()=>expected(await control(),surface),'cold pattern on PlayerOne');
      await sample('pattern-start',[440],before,initial,{group:'start',continuing:state=>expected(state,surface)});
      assert.equal(await cached(p.cwd),hash);
      assert.equal(await cached(context.clientDirs.a),hash);
    });
    await signal(surface,false);
    await waitFor(state=>state.channels===0&&state.activeSources===0,'warmup released');
    await h.b.call('key',{key:'escape'});
    await h.click(h.b,widget=>widget.text==='Disconnect','disconnect warmed PlayerTwo');
    await h.wait(async()=>!(await h.server.call('players')).players.some(player=>player.name==='PlayerTwo'),'PlayerTwo disconnected');
  });

  let lateJoin;
  await h.check('acoustic-sync-cached-late-join',async()=>{
    await signal(nether,true);
    await progress(nether,16);
    await signal(surface,true);
    const active=await h.wait(async()=>{
      const snapshot=await control();
      return expected(snapshot,surface)&&playingSource(snapshot,surface);
    },'PlayerOne plays the second Overworld session');
    await progress(surface,9);
    lateJoin=await transferred('warm-late-join',0,()=>measureArrival('cached-late-join',surface,patternSegments[1],
      ()=>context.connectClient(h.b)));
    assert.equal(playingSource(await control(),surface).playbackId,active.playbackId);
  });
  await h.check('acoustic-sync-dimension',async()=>{
    const entered=await transferred('warm-dimension',0,()=>measureArrival('dimension-arrival',nether,patternSegments[2],()=>move(nether,'PlayerTwo')));
    assert.notEqual(entered.playbackId,lateJoin.playbackId);
    const before=await frame();
    await signal(nether,false);
    const ended=await waitFor(state=>state.dimension===nether.dimension&&state.channels===0&&
      state.activeSources===0&&state.subtitleTicks===0&&state.dynamicResources===0,'Nether playback stopped');
    await sample('dimension-stopped',[],before,ended,{group:'stop',continuing:state=>state.activeSources===0});
    assert((await serverAt(surface)).playing,'Original Overworld source still runs');
    await signal(surface,false);
  });
  return {stages:p.stages,windows:p.windows,pattern,patternSegments,transferWindows};
}
