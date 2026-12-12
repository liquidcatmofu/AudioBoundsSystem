import assert from 'node:assert/strict';
import {mkdtemp,writeFile,open,rm} from 'node:fs/promises';
import {dirname,join} from 'node:path';
import {tmpdir} from 'node:os';
import {test} from 'node:test';
import {measurePcm,validateWindows,waveLayout} from '../lib/pcm.mjs';
import {assertCalibration,limits,measureCalibrationWindow,sustainedLine} from '../lib/acoustic-calibration.mjs';
import {acousticStates,gainRatio} from '../scenarios/acoustic-probe.mjs';
import {captureMonitor} from '../lib/wave-probe.mjs';
import {ProcessScope} from '../lib/process.mjs';
import {executeSession} from '../lib/lifecycle.mjs';

function chunk(type,bytes) {
  const header=Buffer.alloc(8);
  header.write(type,0);
  header.writeUInt32LE(bytes.length,4);
  return Buffer.concat([header,bytes,Buffer.alloc(bytes.length%2)]);
}

function wav(samples,{extensible=true,live=false,duplicate=false}={}) {
  const fmt=Buffer.alloc(extensible?40:16);
  fmt.writeUInt16LE(extensible?0xfffe:1,0);
  fmt.writeUInt16LE(2,2);
  fmt.writeUInt32LE(48000,4);
  fmt.writeUInt32LE(192000,8);
  fmt.writeUInt16LE(4,12);
  fmt.writeUInt16LE(16,14);
  if(extensible) {
    fmt.writeUInt16LE(22,16);
    fmt.writeUInt16LE(16,18);
    fmt.writeUInt32LE(3,20);
    Buffer.from('0100000000001000800000aa00389b71','hex').copy(fmt,24);
  }
  const data=chunk('data',samples);
  if(live)data.writeUInt32LE(0xffffffff,4);
  const riff=Buffer.concat([Buffer.from('RIFF0000WAVE'),chunk('JUNK',Buffer.from([7])),
    chunk('fmt ',fmt),chunk('LIST',Buffer.alloc(8)),data,
    ...(live?[]:[chunk('JUNK',Buffer.from([5,6,7])),...(duplicate?[data]:[])])]);
  riff.writeUInt32LE(live?0xffffffff:riff.length-8,4);
  return riff;
}

async function withWave(bytes,run) {
  const directory=await mkdtemp(join(tmpdir(),'abs-pcm-'));
  try {
    const path=join(directory,'audio.wav');
    await writeFile(path,bytes);
    const file=await open(path,'r');
    try{await run(file,path);}finally{await file.close();}
  } finally {await rm(directory,{recursive:true,force:true});}
}

function samples(frames,fn) {
  const pcm=Buffer.alloc(frames*4);
  for(let frame=0;frame<frames;frame++)for(let channel=0;channel<2;channel++) {
    pcm.writeInt16LE(Math.max(-32768,Math.min(32767,Math.round(fn(frame,channel)*32768))),frame*4+channel*2);
  }
  return pcm;
}
const sin=(frame,hz)=>Math.sin(2*Math.PI*hz*frame/48000);
const close=(actual,expected,tolerance=2/32768)=>assert(Math.abs(actual-expected)<=tolerance,`${actual} vs ${expected}`);

test('reads padded and unknown chunks around PCM16, including an extensible format and a plain format',async()=>{
  const wave=samples(48000,(frame,channel)=>channel?0.25*sin(frame,660):0.1+0.5*sin(frame,440)+0.125*sin(frame,660));
  for(const extensible of [true,false])await withWave(wav(wave,{extensible}),async file=>{
    const layout=await waveLayout(file);
    assert.equal(layout.frames,48000);
    assert.equal(layout.finalized,true);
    assert.notEqual(layout.offset,68);
    // Skip a full 50 ms of data and measure a separate 50 ms.
    const result=await measurePcm(file,layout,2400,4800,[440,660]);
    const [left,right]=result.channels;
    close(left.dc,0.1);
    close(left.rms,Math.sqrt(0.1**2+(0.5**2+0.125**2)/2));
    close(right.rms,0.25/Math.SQRT2);
    close(left.peak,0.700677);
    close(right.peak,0.25);
    close(left.tones[440],0.5);
    close(right.tones[440],0);
    close(result.stereo[660],Math.hypot(0.125,0.25));
  });
});

test('live append position excludes partial frames and never validates as finalized PCM',async()=>{
  const bytes=wav(Buffer.alloc(40),{live:true});
  await withWave(bytes.subarray(0,bytes.length-1),async file=>{
    const live=await waveLayout(file,{live:true});
    assert.equal(live.frames,9);
    assert.equal(live.finalized,false);
    await assert.rejects(waveLayout(file),/Unfinalized/);
  });
});

test('rejects partial RIFF, corrupt data size, duplicate data and non-PCM encoding',async()=>{
  const bytes=wav(Buffer.alloc(40));
  await withWave(bytes.subarray(0,bytes.length-1),file=>assert.rejects(waveLayout(file),/truncated RIFF/));
  let offset;
  await withWave(bytes,async file=>{({offset}=await waveLayout(file));});
  const badSize=Buffer.from(bytes);
  badSize.writeUInt32LE(100000,offset-4);
  await withWave(badSize,file=>assert.rejects(waveLayout(file),/Truncated data/));
  const misaligned=Buffer.from(bytes);
  misaligned.writeUInt32LE(39,offset-4);
  await withWave(misaligned,file=>assert.rejects(waveLayout(file),/Incomplete PCM frame/));
  const badEncoding=Buffer.from(bytes);
  badEncoding.writeUInt16LE(3,30);
  await withWave(badEncoding,file=>assert.rejects(waveLayout(file),/Unsupported WAV encoding/));
  await withWave(wav(Buffer.alloc(40),{duplicate:true}),file=>assert.rejects(waveLayout(file),/repeated data/));
});

test('rejects missing, duplicate, overlapping, nonintegral and out-of-range windows',()=>{
  const a={name:'a',start:5,end:10},b={name:'b',start:10,end:20};
  validateWindows([a,b],['a','b'],20);
  for(const windows of [[a],[a,a],[a,{...b,start:9}],[a,{...b,end:21}],[a,{...b,start:10.5}],[a,{...b,end:10}]]) {
    assert.throws(()=>validateWindows(windows,['a','b'],20));
  }
});

test('a process sample over the WAV budget fails the run and still requests normal cleanup',async()=>{
  await withWave(Buffer.alloc(8),async(_,path)=>{
    const capture=captureMonitor(dirname(path),16);
    const scope=new ProcessScope({snapshot:async()=>[],onSample:()=>capture.sample(path)});
    let stopRequested=false;
    const run=await executeSession({
      scope,signal:capture.signal,
      body:async()=>{
        await scope.sample();
        assert.equal(capture.signal.aborted,false);
        await writeFile(path,Buffer.alloc(20));
        await scope.sample();
      },
      stop:async()=>{stopRequested=true;}
    });
    assert.equal(run.ok,false);
    assert.match(run.errors[0].message,/exceeded 16 bytes: 20/);
    assert.equal(stopRequested,true);
    assert.equal(run.cleanup.forced,false);
    assert.deepEqual(capture.summary(scope.sampleMs),{
      peakDiskBytes:20,peakWaveBytes:20,maxWaveBytes:16,samplePeriodMs:2000
    });
  });
});

test('sustained tone measurement separates a broadband impulse from a continuous fixture tone',async()=>{
  for(const persistent of [false,true]) {
    const bytes=wav(samples(48000,(frame,channel)=>{
      if(channel)return 0;
      const pulse=frame<14400&&frame%4800>=250&&frame%4800<265?0.5:0;
      return 0.08*sin(frame,440)+pulse+(persistent?0.0005*sin(frame,660):0);
    }));
    await withWave(bytes,async file=>{
      const layout=await waveLayout(file);
      const window=await measureCalibrationWindow(file,layout,0,24000);
      const repeat=await measureCalibrationWindow(file,layout,24000,48000);
      assert(window.stereo[660]>limits.activeAbsentToneMax,'pulse must register in the raw 660 Hz bin');
      assert(window.sustained[660]>limits.activeAbsentToneMax,'repeated pulses must also contaminate the median');
      if(persistent) {
        assert(sustainedLine(window,repeat,660)>limits.activeAbsentToneMax);
      } else assert(sustainedLine(window,repeat,660)<limits.activeAbsentToneMax);
    });
  }
});

test('artificial calibration rejects missing tones, wrong gain, channel reversal, residual tones and clipping',async()=>{
  const levels={
    silent:[[0,0],[0,0]],a:[[0.02,0.04],[0,0]],
    quiet:[[0.02*gainRatio,0.04*gainRatio],[0,0]],
    mirrored:[[0.04*gainRatio,0.02*gainRatio],[0,0]],
    both:[[0.04*gainRatio,0.02*gainRatio],[0.02,0.02]],
    b:[[0,0],[0.02,0.02]],stopped:[[0,0],[0,0]]
  };
  const count=24000, order=acousticStates.flatMap(name=>[`${name}/1`,`${name}/2`]);
  const bytes=wav(samples(count*order.length,(frame,channel)=>{
    const [a,b]=levels[order[Math.floor(frame/count)].split('/')[0]];
    return a[channel]*sin(frame,440)+b[channel]*sin(frame,660);
  }));
  await withWave(bytes,async file=>{
    const layout=await waveLayout(file), windows={};
    for(const [index,name] of order.entries())windows[name]=await measureCalibrationWindow(file,layout,index*count,(index+1)*count);
    const calibration={windows,delays:Object.fromEntries(acousticStates.slice(1).map(name=>[name,{settled:0,settleMarginFrames:100,firstVisibleMs:20}]))};
    assertCalibration(calibration);
    for(const [change,reason] of [
      [result=>{for(const i of [1,2])result.windows[`a/${i}`].stereo[440]=0;},/missing 440/],
      [result=>{for(const i of [1,2])result.windows[`a/${i}`].lineSegments[660].fill(0.03);},/unexpected 660/],
      [result=>{for(const i of [1,2])result.windows[`both/${i}`].stereo[660]=0;},/missing 660/],
      [result=>{for(const i of [1,2])result.windows[`quiet/${i}`].stereo[440]*=0.5;},/Gain step/],
      [result=>{result.windows['quiet/1'].channels.reverse();},/Expected right/],
      [result=>{result.windows['stopped/1'].stereo[440]=0.002;},/unexpected 440/],
      [result=>{result.windows['silent/1'].channels[0].dc=0.001;},/excessive DC/],
      [result=>{for(const i of [1,2])result.windows[`b/${i}`].channels[0].dc=0.001;},/excessive sustained DC/],
      [result=>{result.windows['a/1'].channels[0].clipped=1;},/clipped PCM/],
      [result=>{result.delays.a.settled=null;},/did not settle/]
    ]) {
      const altered=structuredClone(calibration);
      change(altered);
      assert.throws(()=>assertCalibration(altered),reason);
    }
  });
  await withWave(wav(samples(20,()=>2)),async file=>{
    const result=await measurePcm(file,await waveLayout(file),0,20,[440]);
    assert(result.channels.every(channel=>channel.clipped===20));
  });
});
