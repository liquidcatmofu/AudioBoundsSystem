import assert from 'node:assert/strict';
import {open} from 'node:fs/promises';
import {measurePcm,validateWindows,waveLayout} from './pcm.mjs';
import {acousticStates,gainRatio,windowFrames} from '../scenarios/acoustic-probe.mjs';

const frequencies = [380,440,500,600,660,720];
const targetFrequencies = [440,660];
const sideBins = hz=>[hz-20,hz-10,hz+10,hz+20];
export const limits = Object.freeze({toneMin:0.005, silentToneMax:0.000003, activeAbsentToneMax:0.0001,
  silentAcRms:0.00006, dcMax:0.00002,
  repeatRelative:0.01, gainRelative:0.03, mixRelative:0.02, mirrorRelative:0.12,
  panRatio:1.5, transitionRelative:0.08, transitionAbsentToneMax:0.00025});
const states = {
  silent:[], a:[440], quiet:[440], mirrored:[440], both:[440,660], b:[660], stopped:[]
};

const relativeError=(actual,expected)=>Math.abs(actual/expected-1);
const first=(windows,state)=>windows[`${state}/1`];

export async function measureCalibrationWindow(file,layout,start,end,targets=targetFrequencies,fullBand=frequencies) {
  const window=await measurePcm(file,layout,start,end,fullBand);
  // An isolated broadband transient can project onto a fixture frequency.
  // Five fixed subwindows estimate the sustained component without selecting
  // a quieter span of PCM or altering the original full-window measurement.
  const count=(end-start)/5;
  const narrowbandFrequencies=targets.flatMap(hz=>[hz,...sideBins(hz)]);
  assert(Number.isInteger(count)&&narrowbandFrequencies.every(hz=>count*hz%layout.rate===0),
    'Calibration subwindows must contain whole fixture cycles');
  const segments=[];
  for(let offset=start;offset<end;offset+=count) {
    segments.push((await measurePcm(file,layout,offset,offset+count,narrowbandFrequencies)).stereo);
  }
  const sustained={}, localFloor={}, lineSegments={};
  for(const hz of targets) {
    const floors=segments.map(segment=>median(sideBins(hz).map(bin=>segment[bin])));
    sustained[hz]=median(segments.map(segment=>segment[hz]));
    localFloor[hz]=median(floors);
    lineSegments[hz]=segments.map((segment,index)=>Math.max(0,segment[hz]-floors[index]));
  }
  return {...window,sustained,localFloor,lineSegments};
}

function median(values) {
  const sorted=values.sort((a,b)=>a-b);
  return (sorted[Math.floor((sorted.length-1)/2)]+sorted[Math.floor(sorted.length/2)])/2;
}

export function sustainedLine(firstWindow,secondWindow,hz) {
  return median([...firstWindow.lineSegments[hz],...secondWindow.lineSegments[hz]]);
}

export async function inspectCalibration(path, {windows,transitions,device,sources}) {
  const started=performance.now(), cpu=process.cpuUsage();
  const file=await open(path,'r');
  try {
    const layout=await waveLayout(file);
    assert.equal(layout.rate,48000);
    const names=acousticStates.flatMap(state=>[`${state}/1`,`${state}/2`]);
    validateWindows(windows,names,layout.frames);
    const measured={};
    for (const {name,start,end} of windows) {
      assert.equal(end-start,windowFrames);
      measured[name]=await measureCalibrationWindow(file,layout,start,end);
    }
    const delays={};
    // 50 ms contains whole cycles at both fixture frequencies. Require two
    // successive matching bins to reject one coincidentally matching transient.
    const bin=layout.rate/20;
    for (const name of acousticStates.slice(1)) {
      const {before,acknowledged,observed,written,operations,observedMs,openAlGains}=transitions[name];
      const reference=first(measured,name);
      assert(before<=acknowledged&&acknowledged<=observed&&observed<reference.start&&
        written.every((sample,index)=>sample.frame<=layout.frames&&(!index||(
          sample.frame>=written[index-1].frame&&sample.ms>written[index-1].ms))),
        `${name}: invalid Wave Writer cursor sequence`);
      const stereoMatches=(result,hz)=>states[name].includes(hz)
        ? relativeError(result.stereo[hz],reference.stereo[hz])<=limits.transitionRelative
        : result.stereo[hz]<=limits.transitionAbsentToneMax;
      let prior=null, settled=null;
      for (let start=before; start+bin<=reference.start+2*bin; start+=bin) {
        const result=await measurePcm(file,layout,start,start+bin,targetFrequencies);
        const channelsMatch=name!=='mirrored'||dominant(result,440)===dominant(reference,440);
        if(channelsMatch&&targetFrequencies.every(hz=>stereoMatches(result,hz))) {
          if(prior!==null){settled=prior;break;}
          prior=start;
        }else prior=null;
      }
      const visible=settled===null?undefined:written.find(sample=>sample.frame>=settled+bin);
      delays[name]={operations,before,acknowledged,observed,observedMs,openAlGains,settled,binFrames:bin,
        fromDispatchFrames:settled===null?null:settled-before,
        fromAcknowledgedFrames:settled===null?null:settled-acknowledged,
        fromOpenAlObservationFrames:settled===null?null:settled-observed,
        settleMarginFrames:settled===null?null:reference.start-(settled+bin),
        firstVisibleMs:visible?.ms??null,
        maxObservedWriteBatchFrames:Math.max(0,...written.slice(1).map((sample,index)=>sample.frame-written[index].frame))};
    }
    return {device,sources,...layout,frequencies,windowFunction:'rectangular',limits,gainRatio,
      windows:measured,delays,analysisMs:performance.now()-started,analysisCpuUs:process.cpuUsage(cpu)};
  } finally { await file.close(); }
}

function dominant(window,hz) {
  return window.channels[0].tones[hz]>window.channels[1].tones[hz]?0:1;
}

export function assertCalibration({windows,delays}) {
  for (const name of acousticStates) {
    const reference=first(windows,name);
    const repeat=windows[`${name}/2`];
    if(states[name].length)for(const [index,channel] of reference.channels.entries()) {
      const dc=(channel.dc+repeat.channels[index].dc)/2;
      assert(Math.abs(dc)<=limits.dcMax,`${name}: excessive sustained DC`);
    }
    if(states[name].length)for(const hz of targetFrequencies.filter(hz=>!states[name].includes(hz))) {
      assert(sustainedLine(reference,repeat,hz)<=limits.activeAbsentToneMax,`${name}: unexpected ${hz} Hz`);
    }
    for (const index of [1,2]) {
      const window=windows[`${name}/${index}`];
      for (const hz of frequencies) {
        const amplitude=window.stereo[hz];
        if (states[name].includes(hz)) {
          assert(amplitude>limits.toneMin,`${name}: missing ${hz} Hz`);
          assert(relativeError(amplitude,reference.stereo[hz])<=limits.repeatRelative,`${name}: inconsistent ${hz} Hz windows`);
        } else if (targetFrequencies.includes(hz)) {
          if(states[name].length)assert(window.sustained[hz]<limits.toneMin,`${name}: interference prevents resolving ${hz} Hz`);
          else assert(amplitude<=limits.silentToneMax,`${name}: unexpected ${hz} Hz`);
        }
      }
      for (const channel of window.channels) {
        assert.equal(channel.clipped,0,`${name}: clipped PCM`);
        if (!states[name].length) {
          assert(Math.abs(channel.dc)<=limits.dcMax,`${name}: excessive DC`);
          assert(channel.acRms<=limits.silentAcRms,`${name}: excessive broadband floor`);
        }
      }
    }
  }
  const amplitude=(name,hz)=>first(windows,name).stereo[hz];
  assert(relativeError(amplitude('quiet',440)/amplitude('a',440),gainRatio)<=limits.gainRelative,'Gain step differs from calibration ratio');
  const quiet=first(windows,'quiet'), mirrored=first(windows,'mirrored');
  assert.equal(dominant(quiet,440),1,'Expected right channel at the first speaker');
  assert.equal(dominant(mirrored,440),0,'Expected left channel at the mirrored speaker');
  for(const window of [quiet,mirrored]) {
    const primary=dominant(window,440);
    assert(window.channels[primary].tones[440]>limits.panRatio*window.channels[1-primary].tones[440],'Insufficient channel contrast');
  }
  assert(relativeError(amplitude('mirrored',440),amplitude('quiet',440))<=limits.mirrorRelative,'Mirrored stereo amplitude differs');
  assert(relativeError(amplitude('both',440),amplitude('mirrored',440))<=limits.mixRelative,'440 Hz changed in the mix');
  assert(relativeError(amplitude('both',660),amplitude('b',660))<=limits.mixRelative,'660 Hz changed in the mix');
  for(const name of acousticStates.slice(1)) {
    const delay=delays[name];
    assert(delay,`${name}: missing PCM transition`);
    assert(delay.settleMarginFrames>=0&&delay.settled!==null&&delay.firstVisibleMs!==null,`${name}: PCM did not settle before the measurement window`);
  }
}
