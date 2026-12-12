import assert from 'node:assert/strict';
import {pcmPlayback,seedPlayback} from './acoustic-playback-support.mjs';
import {playingSource,setAudioVolume} from './audio-observation.mjs';

const dimension='minecraft:overworld';
const left={x:0,y:-58,z:0,dimension}, right={x:10,y:-58,z:0,dimension};
const controller={x:0,y:-58,z:5};
const coordinates=({x,y,z})=>`${x} ${y} ${z}`;
const publicOwner=id=>`WorldObjectId:[I;0,0,0,${id}],WorldObjectOwner:{Kind:"PUBLIC"},OwnershipRevision:0L`;
const power=({x,y,z},on)=>`setblock ${x-1} ${y} ${z} minecraft:${on?'redstone_block':'air'}`;
const relocate=(x=4.5,yaw=0)=>`tp PlayerOne ${x} -57.5 0.5 ${yaw} 0`;
const stopped=state=>state.channels===0&&state.activeSources===0;
const positioned=(state,x,yaw)=>state.playerPosition?.[0]===x&&state.playerPosition[1]===-57.5&&
  state.playerPosition[2]===0.5&&Math.abs(state.cameraYawPitch?.[0]%360)===yaw&&
  state.cameraYawPitch[1]===0&&state.cameraPosition.every((v,i)=>Math.abs(v-state.listenerPosition[i])<0.01)&&
  state.cameraOrientation.every((v,i)=>Math.abs(v-state.listenerOrientation[i])<0.01);

export async function acousticControlScenario(context) {
  const p=pcmPlayback(context), {h,frame,waitFor,sample}=p;
  const capture={stages:p.stages,windows:p.windows};
  context.controlProgress(capture);
  const speaker=(target,entry,radius=16,mode='LEVEL')=>`setblock ${coordinates(target)} abs:speaker{${publicOwner(target.x+1)},AudioFile:"${entry.reference}",Bounds:{Shape:"SPHERE",Radius:${radius}.0d,Width:16.0d,Depth:16.0d,Height:16.0d},FalloffCurve:"LINEAR",RedstoneMode:"${mode}"}`;
  const source=(state,target=left)=>playingSource(state,target);
  const same=(state,original,target=left)=>source(state,target)?.playbackId===original.playbackId;
  const active=(state,target,entry)=>source(state,target)?.dynamicBytes===entry.bytes;
  const gain=(state,target,expected)=>Math.abs((source(state,target)?.openAlGain??NaN)-expected)<1e-6;
  async function stage(name,tones,operations,predicate,group) {
    const before=await frame();
    for(const operation of operations)await (typeof operation==='string'?h.command(operation):operation());
    const state=await waitFor(predicate,name);
    await sample(name,tones,before,state,{continuing:predicate,group});
    return state;
  }

  await context.connectClient(h.a);
  await h.command('gamemode spectator PlayerOne');
  await h.command(relocate());
  const a=await seedPlayback(h,'long',900), b=await seedPlayback(h,'alternate-long',900);
  const short=await seedPlayback(h,'short',60), alternate=await seedPlayback(h,'alternate',60);
  await h.command(speaker(left,a));
  await h.command(speaker(right,b,7));

  if(process.env.ABS_E2E_TOAST_EXCERPT) {
    const reference=[];
    const play=(name,category='master')=>h.command(`execute at PlayerOne run playsound minecraft:ui.toast.${name} ${category} PlayerOne ~ ~ ~ 1 1`);
    async function collect(name,operations,seconds) {
      const start=await frame(), end=start+seconds*48000;
      for(const operation of operations)await operation();
      const otherSounds=[];
      await h.wait(async()=>{
        const cursor=await frame(), state=await p.snapshot();
        if(state.otherSounds?.length)otherSounds.push({cursor,sounds:state.otherSounds});
        return cursor>=end;
      },name);
      reference.push({name,start,end,otherSounds});
    }
    for(const name of ['in','out']) {
      await collect(name,[()=>play(name)],4);
      await h.command(`stopsound PlayerOne master minecraft:ui.toast.${name}`);
    }
    await collect('in-out',[
      ()=>play('in'),async()=>{
        const target=await frame()+24000;
        await h.wait(async()=>await frame()>=target,'toast interval');
        await play('out');
      }
    ],4);
    await h.command(power(left,true));
    const initial=await waitFor(state=>active(state,left,a),'440 Hz before toast controls');
    for(const category of ['record','master','record','master']) {
      await h.command(relocate());
      await waitFor(state=>positioned(state,4.5,0),'reset yaw');
      await collect(category,[()=>h.command(relocate(4.5,180)),()=>play('out',category)],3);
      const state=await waitFor(state=>same(state,source(initial))&&positioned(state,4.5,180),'same source after toast control');
      reference.at(-1).state={masterVolume:state.masterVolume,playbackId:source(state).playbackId};
    }
    await h.command(power(left,false));
    // Keep the longer challenge fanfare clear of the startup notification tail.
    await waitFor(state=>stopped(state)&&!state.otherSounds?.length,'quiet before challenge fanfare');
    await collect('challenge_complete',[()=>play('challenge_complete')],6);
    return {toastReference:reference,excerpt:process.env.ABS_E2E_TOAST_EXCERPT};
  }

  await h.check('acoustic-control-rotation-and-mix',async()=>{
    await stage('no-abs-fixed',[],[],state=>stopped(state)&&positioned(state,4.5,0),'no-abs');
    await stage('no-abs-rotate',[],[relocate(4.5,180)],state=>stopped(state)&&positioned(state,4.5,180),'no-abs-rotation');
    await stage('no-abs-return',[],[relocate()],state=>stopped(state)&&positioned(state,4.5,0),'no-abs-rotation');
    const initial=await stage('a-fixed',[440],[power(left,true)],state=>active(state,left,a)&&positioned(state,4.5,0),'start');
    const leftId=source(initial);
    await stage('a-rotate',[440],[relocate(4.5,180)],state=>same(state,leftId)&&positioned(state,4.5,180),'rotation');
    await stage('a-return',[440],[relocate()],state=>same(state,leftId)&&positioned(state,4.5,0),'rotation');
    const mixed=await stage('mix',[440,660],[power(right,true)],state=>same(state,leftId)&&active(state,right,b)&&
      gain(state,left,0.75)&&gain(state,right,1/7),'mix-start');
    const rightId=source(mixed,right);
    await stage('mix-outside',[440],[relocate(2.5)],asyncState=>same(asyncState,leftId)&&same(asyncState,rightId,right)&&
      positioned(asyncState,2.5,0)&&gain(asyncState,left,0.875)&&gain(asyncState,right,0),'mix-move');
    assert((await h.a.call('block',{...right,source:'client'})).loaded);
    assert((await p.serverAt(right)).playing);
    await stage('mix-return',[440,660],[relocate()],state=>same(state,leftId)&&same(state,rightId,right)&&
      positioned(state,4.5,0)&&gain(state,right,1/7),'mix-move');
    await stage('b-alone',[660],[power(left,false)],state=>same(state,rightId,right)&&state.activeSources===1,'stop-one');
    await stage('mix-stopped',[],[power(right,false)],stopped,'stop');
  });

  await h.check('acoustic-control-volume',async()=>{
    const set=(category,value)=>()=>setAudioVolume(p.cwd,h.wait,category,value);
    const initial=await stage('volume-reference',[440],[power(left,true)],state=>active(state,left,a),'start');
    const original=source(initial);
    await stage('master-half',[440],[set('MASTER',0.5)],state=>same(state,original)&&state.masterVolume===0.5&&state.listenerGain===0.5,'volume');
    await stage('master-muted',[],[set('MASTER',0)],state=>state.masterVolume===0&&state.listenerGain===0&&state.channels===0,'volume');
    const restored=await stage('master-restored',[440],[power(left,false),set('MASTER',1),power(left,true)],state=>
      active(state,left,a)&&!same(state,original)&&state.masterVolume===1&&state.listenerGain===1,'retrigger');
    await stage('blocks-half',[440],[set('BLOCKS',0.5)],state=>same(state,source(restored))&&state.blocksVolume===0.5&&gain(state,left,0.375),'volume');
    await stage('blocks-muted',[],[set('BLOCKS',0)],state=>state.blocksVolume===0&&state.channels===0,'volume');
    await stage('blocks-restored',[440],[power(left,false),set('BLOCKS',1),power(left,true)],state=>
      active(state,left,a)&&!same(state,source(restored))&&state.blocksVolume===1,'retrigger');
    await stage('volume-stopped',[],[power(left,false)],stopped,'stop');
  });

  await h.check('acoustic-control-natural-end-and-controller',async()=>{
    await h.command(`setblock ${coordinates(left)} minecraft:air`);
    await h.command(speaker(left,short,16,'PULSE'));
    await stage('natural-playing',[440],[power(left,true)],state=>active(state,left,short),'start');
    await stage('natural-ended',[],[],stopped,'natural-stop');
    assert.equal((await p.serverAt(left)).playing,false);
    await h.command(power(left,false));
    const configure=(mode,entries)=>`setblock ${coordinates(controller)} abs:audio_controller{${publicOwner(mode==='PULSE'?31:32)},TargetSpeakers:[{X:0,Y:0,Z:-5}],RedstoneMode:"${mode}",RetriggerMode:"RESTART",RedstoneQueues:{"15":[${entries.map(entry=>JSON.stringify(entry.reference)).join(',')}]}}`;
    await h.command(configure('PULSE',[short,alternate]));
    const first=await stage('controller-first',[440],[power(controller,true)],state=>active(state,left,short),'start');
    const next=await stage('controller-next',[660],[],state=>active(state,left,alternate)&&!same(state,source(first)),'switch');
    assert.equal((await p.serverAt(left)).content,alternate.reference);
    await stage('controller-retrigger',[440],[power(controller,false),power(controller,true)],
      state=>active(state,left,short)&&!same(state,source(first))&&!same(state,source(next)),'retrigger');
    await h.command(power(controller,false));
    await waitFor(state=>active(state,left,alternate),'retriggered queue reached its second track');
    await stage('controller-ended',[],[],stopped,'natural-stop');
    await h.command(`setblock ${coordinates(controller)} minecraft:air`);
    await h.command(configure('LEVEL',[alternate]));
    const loop=await stage('loop-first',[660],[power(controller,true)],state=>active(state,left,alternate),'start');
    await stage('loop-next',[660],[],state=>active(state,left,alternate)&&!same(state,source(loop)),'loop');
    await stage('loop-stopped',[],[power(controller,false)],stopped,'stop');
  });
  return capture;
}
