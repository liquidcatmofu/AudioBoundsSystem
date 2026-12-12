import assert from 'node:assert/strict';
import {execFile} from 'node:child_process';
import {open,writeFile} from 'node:fs/promises';
import {join} from 'node:path';
import {promisify} from 'node:util';
import {limits,measureCalibrationWindow,sustainedLine} from './acoustic-calibration.mjs';
import {measurePcm,validateWindows,waveLayout} from './pcm.mjs';
import {root} from './util.mjs';

const exec=promisify(execFile);
const controlTones=[440,660], syncTones=[440,660,880,1320];
const diagnosticFloor=0.001; // Investigative marker, never an acceptance tolerance.

export function assertTones(pair,expected,targets) {
  for(const hz of targets) {
    if(expected.includes(hz)){
      assert(pair.every(window=>window.stereo[hz]>limits.toneMin),`Missing ${hz} Hz`);
      assert(Math.abs(pair[0].stereo[hz]/pair[1].stereo[hz]-1)<=limits.repeatRelative,`Unstable ${hz} Hz`);
    } else if(expected.length===0) {
      assert(pair.every(window=>window.stereo[hz]<=limits.silentToneMax),`Unexpected ${hz} Hz in silence`);
    } else {
      assert(sustainedLine(...pair,hz)<=limits.activeAbsentToneMax,`Unexpected persistent ${hz} Hz`);
      assert(pair.every(window=>window.sustained[hz]<limits.toneMin),`Interference masks ${hz} Hz`);
    }
  }
  assert(pair.every(window=>window.channels.every(channel=>channel.clipped===0)),'Clipped PCM');
}

function amplitude(stage,hz) {
  return (stage.pcm[0].stereo[hz]+stage.pcm[1].stereo[hz])/2;
}

export function comparePlayback(rows) {
  const byName=Object.fromEntries(rows.map(row=>[row.name,row]));
  const compare=(name,baseline,hz,ratio,limit)=>{
    const expected=amplitude(byName[baseline],hz)*ratio;
    const measured=amplitude(byName[name],hz);
    assert(Math.abs(measured/expected-1)<=limit,`${name}: ${hz} Hz amplitude differs from ${baseline}`);
    return {name,baseline,hz,expected,measured,limit};
  };
  const yawStages=['a-fixed','a-rotate','a-return'];
  for(const [index,name] of yawStages.entries()) {
    const stage=byName[name], reference=byName['a-fixed'];
    assert.deepEqual(stage.state.playerPosition,reference.state.playerPosition);
    assert(stage.state.listenerPosition.every((value,i)=>Math.abs(value-reference.state.listenerPosition[i])<0.01));
    assert.equal(stage.state.sources[0].playbackId,reference.state.sources[0].playbackId);
    for(const window of stage.pcm) {
      const favored=index===1?0:1;
      assert(window.channels[favored].tones[440]>limits.panRatio*window.channels[1-favored].tones[440],
        `${name}: dominant channel did not follow the camera`);
    }
  }
  return [
    compare('a-rotate','a-fixed',440,1,limits.mirrorRelative),
    compare('a-return','a-fixed',440,1,limits.gainRelative),
    compare('mix','a-return',440,1,limits.mixRelative),
    compare('mix','b-alone',660,1,limits.mixRelative),
    compare('mix-return','mix',440,1,limits.mixRelative),
    compare('mix-return','mix',660,1,limits.mixRelative),
    compare('master-half','volume-reference',440,0.5,limits.gainRelative),
    compare('master-restored','volume-reference',440,1,limits.gainRelative),
    compare('blocks-half','volume-reference',440,0.5,limits.gainRelative),
    compare('blocks-restored','volume-reference',440,1,limits.gainRelative)
  ];
}

async function broadband(file,layout,start,end,targets,bufferObservations=[]) {
  const bin=layout.rate/20, events=[];
  const offsets=[];
  for(let i=1;i<bufferObservations.length;i++){
    const previous=bufferObservations[i-1], next=bufferObservations[i];
    if(previous.sources.some(source=>next.sources.some(other=>other.id===source.id&&
      Number.isFinite(other.seconds)&&other.seconds<source.seconds)))offsets.push([previous.cursor,next.cursor]);
  }
  let peak=0, bins=0, exceededBins=0;
  for(let i=start;i+bin<=end;i+=bin){
    const result=await measurePcm(file,layout,i,i+bin,targets);
    const residual=Math.max(...result.channels.map(channel=>Math.sqrt(Math.max(0,
      channel.acRms**2-targets.reduce((sum,hz)=>sum+channel.tones[hz]**2/2,0)))));
    peak=Math.max(peak,residual);
    bins++;
    if(residual<diagnosticFloor)continue;
    exceededBins++;
    const wrap=offsets.some(([from,to])=>i<to&&i+bin>from);
    const previous=events.at(-1);
    if(previous?.end===i){
      previous.end=i+bin;
      previous.peak=Math.max(previous.peak,residual);
      previous.offsetWrapOverlap||=wrap;
    }else events.push({start:i,end:i+bin,peak:residual,offsetWrapOverlap:wrap});
  }
  return {start,end,peak,bins,exceededBins,offsetWrapIntervals:offsets,events};
}

async function decodeComparison() {
  const results=[];
  for(const id of ['long','alternate-long','short','alternate']) {
    const {stdout}=await exec('ffmpeg',['-hide_banner','-loglevel','error','-i',join(root,'e2e/fixtures/audio',id+'.ogg'),
      '-t','8','-f','s16le','-ac','2','-ar','48000','pipe:1'],{encoding:'buffer',maxBuffer:2*1024*1024,timeout:15000,windowsHide:true});
    const file={async read(target,offset,length,position){
      return {bytesRead:stdout.copy(target,offset,position,position+length)};
    }};
    const frames=stdout.length/4, layout={rate:48000,frames,offset:0};
    results.push({id,frames,...await broadband(file,layout,0,frames,controlTones)});
  }
  return results;
}

async function saveExcerpt(file,layout,event,path){
  const start=Math.max(0,event.start-4800), frames=Math.min(layout.frames-start,14400), bytes=frames*4;
  const data=Buffer.alloc(bytes);
  assert.equal((await file.read(data,0,bytes,layout.offset+start*4)).bytesRead,bytes);
  const header=Buffer.alloc(44);
  header.write('RIFF',0); header.writeUInt32LE(36+bytes,4); header.write('WAVEfmt ',8);
  header.writeUInt32LE(16,16); header.writeUInt16LE(1,20); header.writeUInt16LE(2,22);
  header.writeUInt32LE(layout.rate,24); header.writeUInt32LE(layout.rate*4,28);
  header.writeUInt16LE(4,32); header.writeUInt16LE(16,34); header.write('data',36);
  header.writeUInt32LE(bytes,40);
  await writeFile(path,Buffer.concat([header,data]));
  return {start,end:start+frames,bytes:44+bytes};
}

export async function inspectPlayback(path,{stages,windows,device,pattern,patternSegments,partial=false},session) {
  const start=performance.now(), cpu=process.cpuUsage();
  const file=await open(path,'r');
  try {
    const layout=await waveLayout(file), targets=pattern?syncTones:controlTones;
    validateWindows(windows,stages.flatMap(stage=>[`${stage.name}/1`,`${stage.name}/2`]),layout.frames);
    assert.equal(layout.rate,48000);
    const measured=[], errors=[];
    let strongest, strongestSteady;
    for (const [i,stage] of stages.entries()) {
      const pcm=[];
      for(const window of windows.slice(i*2,i*2+2)){
        assert.equal(window.end-window.start,24000);
        pcm.push(await measureCalibrationWindow(file,layout,window.start,window.end,targets,targets));
      }
      const row={...stage,pcm};
      measured.push(row);
      try{assertTones(pcm,stage.tones,targets);}
      catch(error){errors.push(`${stage.name}: ${error.message}`);}
      if(!pattern){
        row.broadband={
          transient:await broadband(file,layout,stage.before,pcm[0].start,targets,stage.bufferObservations),
          steady:await broadband(file,layout,pcm[0].start,pcm[1].end,targets,stage.bufferObservations)
        };
        for(const [phase,interval] of Object.entries(row.broadband))for(const event of interval.events) {
          if(!strongest||event.peak>strongest.peak)strongest={...event,stage:stage.name,phase};
          if(phase==='steady'&&(!strongestSteady||event.peak>strongestSteady.peak))strongestSteady={...event,stage:stage.name,phase};
        }
      }
    }
    let comparisons, decoded, excerpt;
    if(!pattern){
      if(!partial)try{comparisons=comparePlayback(measured);}catch(error){errors.push(error.message);}
      decoded=await decodeComparison();
      const event=strongestSteady??strongest;
      if(event)excerpt={event,...await saveExcerpt(file,layout,event,join(session,'acoustic-excerpt.wav'))};
    }
    return {device,...layout,limits,pattern,patternSegments,diagnosticFloor,decoded,excerpt,comparisons,partial,
      stages:measured,errors,analysisMs:performance.now()-start,analysisCpuUs:process.cpuUsage(cpu)};
  } finally { await file.close(); }
}
