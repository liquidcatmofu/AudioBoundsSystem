import assert from 'node:assert/strict';
import test from 'node:test';
import {assertTones} from '../lib/acoustic-playback.mjs';
import {measureCalibrationWindow} from '../lib/acoustic-calibration.mjs';
import {patternSegments} from '../scenarios/acoustic-sync.mjs';

async function analyze(frequencies) {
  const samples=Buffer.alloc(48000*4);
  for(let frame=0;frame<48000;frame++){
    for(let channel=0;channel<2;channel++){
      const amplitude=frequencies.reduce((sum,hz)=>sum+0.03*Math.sin(2*Math.PI*hz*frame/48000),0);
      samples.writeInt16LE(Math.round(amplitude*32768),frame*4+channel*2);
    }
  }
  const file={async read(buffer,offset,length,position){
    return {bytesRead:samples.copy(buffer,offset,position,position+length)};
  }};
  const layout={frames:48000,rate:48000,offset:0}, hz=[440,660,880,1320];
  return [
    await measureCalibrationWindow(file,layout,0,24000,hz,hz),
    await measureCalibrationWindow(file,layout,24000,48000,hz,hz)
  ];
}

test('PCM detects a restart from the beginning and a stale source after a dimension change',async()=>{
  const hz=[440,660,880,1320];
  assert.deepEqual(patternSegments.map(segment=>segment.hz),[440,880,1320]);
  assertTones(await analyze([880]),[880],hz);
  const beginning=await analyze([440]);
  assert.throws(()=>assertTones(beginning,[880],hz),/Unexpected persistent 440/);
  const mixed=await analyze([880,1320]);
  assert.throws(()=>assertTones(mixed,[1320],hz),/Unexpected persistent 880/);
  assertTones(await analyze([1320]),[1320],hz);
});
