import assert from 'node:assert/strict';
import {open} from 'node:fs/promises';
import {limits,measureCalibrationWindow,sustainedLine} from './acoustic-calibration.mjs';
import {validateWindows,waveLayout} from './pcm.mjs';
import {windowFrames} from './wave-probe.mjs';

const size = {radius:16,width:24,depth:16,height:12};
export const referenceBounds = {...size,shape:'SPHERE',radius:1024,curve:'LINEAR'};
export const offsets = {
  near:[2,0,0], quarter:[4,0,0], mid:[8,0,0], far:[12,0,0],
  edge:[15.75,0,0], tiny:[15.984375,0,0], boundary:[16,0,0], outside:[17,0,0],
  corner:[8,4,8], boxFace:[4,0,7], below:[6,-2,0], top:[4,8,0],
  upperRim:[12,5,0], cylinderCap:[4,6,0], cap:[4,12,0], aboveCap:[4,13,0], vertical:[0,8,0]
};
const profile=(shape,curve,points)=>({name:`${shape}/${curve}`,bounds:{...size,shape,curve},points});
export const profiles = [
  profile('SPHERE','LINEAR',['quarter','mid','far','edge','corner','top','vertical','below','outside']),
  profile('SPHERE','LOGARITHMIC',['quarter','far','edge','outside']),
  profile('SPHERE','SMOOTH_STEP',['quarter','far','edge','tiny','outside']),
  profile('SPHERE','INVERSE_SQUARE',['near','quarter','far','edge','boundary','outside','return']),
  profile('BOX','LINEAR',['near','boxFace','corner','top','below']),
  profile('CYLINDER','LINEAR',['near','corner','upperRim','cylinderCap','top','below']),
  profile('HEMISPHERE','LINEAR',['near','corner','upperRim','top','below','cap','aboveCap'])
];

export function expectedDistance({shape,radius,width,depth,height},[x,y,z]) {
  switch(shape) {
    case 'SPHERE': return Math.hypot(x,y,z)/radius;
    case 'BOX': return 2*Math.max(Math.abs(x/width),Math.abs(y/height),Math.abs(z/depth));
    case 'CYLINDER': return Math.max(Math.hypot(x,z)/radius,2*Math.abs(y/height));
    case 'HEMISPHERE': return Math.max(Math.hypot(x,z)/radius,y<0?1:y/height);
    default: throw Error(`Unknown shape: ${shape}`);
  }
}

export function expectedGain(curve,t) {
  if(t>=1)return 0;
  const inward=1-t;
  switch(curve) {
    case 'LINEAR': return inward;
    case 'LOGARITHMIC': return Math.log(Math.E/(inward+t*Math.E));
    case 'SMOOTH_STEP': return inward**2*(1+2*t);
    case 'INVERSE_SQUARE': return 1/(1+(3*t)**2);
    default: throw Error(`Unknown curve: ${curve}`);
  }
}

const tone = 440;
const noise = limits.silentToneMax;
const average = values=>values.reduce((sum,value)=>sum+value,0)/values.length;

export function compareBoundsPoint(expected,windows) {
  const raw = windows.map(window=>window.stereo[tone]);
  if(expected===0) {
    assert(raw.every(value=>value<=noise),'440 Hz outside the acoustic region');
    return {class:'silent',expected,measured:Math.max(...raw),tolerance:noise};
  }
  if(expected<=2*noise) {
    const measured=Math.max(...raw), tolerance=noise;
    assert(measured<=expected+tolerance,'440 Hz exceeds the below-resolution bound');
    return {class:'below-resolution',expected,measured,tolerance};
  }
  if(expected<limits.toneMin) {
    const floor=Math.max(...windows.map(window=>window.localFloor[tone]));
    assert(floor<=noise,'Local broadband floor exceeds the calibrated low-level limit');
    const measured=sustainedLine(...windows,tone);
    const tolerance=Math.max(expected*limits.gainRelative,noise);
    assert(Math.abs(measured-expected)<=tolerance,'Low-level 440 Hz differs from the expected amplitude');
    return {class:'low-level',expected,measured,tolerance,floor};
  }
  const tolerance=expected*limits.gainRelative;
  assert(raw.every(value=>Math.abs(value-expected)<=tolerance),'440 Hz differs from the expected amplitude');
  const measured=average(raw);
  assert(raw.every(value=>Math.abs(value/measured-1)<=limits.repeatRelative),'440 Hz is unstable between windows');
  return {class:'measurable',expected,measured,tolerance};
}

export async function inspectBounds(path,{points,windows,device}) {
  const file=await open(path,'r');
  const start=performance.now(), cpu=process.cpuUsage();
  try {
    const layout=await waveLayout(file);
    assert.equal(layout.rate,48000);
    const plan=['silent',...Object.keys(offsets).map(location=>`reference/${location}`),
      ...profiles.flatMap(({name,points})=>points.map(location=>`${name}/${location}`))];
    assert.deepEqual(points.map(point=>point.name),plan,'Incomplete or reordered acoustic measurement plan');
    validateWindows(windows,plan.flatMap(name=>[`${name}/1`,`${name}/2`]),layout.frames);
    const reference=new Map(), measured=[];
    for(const [index,point] of points.entries()) {
      const pcm=[];
      for(const {start,end} of windows.slice(index*2,index*2+2)) {
        assert.equal(end-start,windowFrames);
        pcm.push(await measureCalibrationWindow(file,layout,start,end));
      }
      const row={...point,pcm};
      measured.push(row);
      try {
        assert(pcm.every(window=>window.channels.every(channel=>channel.clipped===0)),'Clipped PCM');
        if(point.bounds===null) {
          row.comparison=compareBoundsPoint(0,pcm);
          assert(pcm.every(window=>window.channels.every(channel=>channel.acRms<=limits.silentAcRms)),'Excessive broadband baseline');
          continue;
        }
        row.distance=expectedDistance(point.bounds,point.offset);
        row.gain=expectedGain(point.bounds.curve,row.distance);
        for(const source of [point.client.source,point.client.windowEndSource]) {
          assert(Math.abs(source.gain-row.gain)<=5e-7,'ABS gain differs from theory');
          assert(Math.abs(source.openAlGain-row.gain)<=5e-7,'OpenAL gain differs from theory');
        }
        if(point.reference) {
          const avg=average(pcm.map(window=>window.stereo[tone]));
          assert(avg>limits.toneMin,'Reference lacks an audible 440 Hz source');
          assert(pcm.every(window=>Math.abs(window.stereo[tone]/avg-1)<=limits.repeatRelative),'Reference is unstable');
          reference.set(point.location,{amplitude:avg/row.gain,pose:point.client.pose,name:point.name});
        } else {
          const base=reference.get(point.location);
          assert(base,'Missing position-matched PCM reference');
          for(const field of ['camera','cameraOrientation','listener','listenerOrientation']) {
            assert(point.client.pose[field].every((value,i)=>Math.abs(value-base.pose[field][i])<0.01),`Reference ${field} differs`);
          }
          row.referenceName=base.name;
          row.referenceAmplitude=base.amplitude;
          row.expectedAmplitude=base.amplitude*row.gain;
          row.comparison=compareBoundsPoint(row.expectedAmplitude,pcm);
          if(point.name==='SPHERE/INVERSE_SQUARE/return') {
            const before=measured.find(entry=>entry.name==='SPHERE/INVERSE_SQUARE/near');
            assert(before.comparison,'Missing successful pre-exit baseline');
            assert.equal(point.client.source.playbackId,before.client.source.playbackId);
            row.returnRatio=row.comparison.measured/before.comparison.measured;
            assert(Math.abs(row.returnRatio-1)<=limits.repeatRelative,'Re-entry amplitude differs from the original in-range amplitude');
          }
        }
      } catch(error) {
        row.error=error.message;
      }
    }
    return {device,...layout,limits,points:measured,analysisMs:performance.now()-start,analysisCpuUs:process.cpuUsage(cpu)};
  } finally {
    await file.close();
  }
}
