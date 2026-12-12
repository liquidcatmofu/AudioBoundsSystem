import assert from 'node:assert/strict';
import test from 'node:test';
import {compareBoundsPoint,expectedDistance,expectedGain,offsets,profiles} from '../lib/acoustic-bounds.mjs';
import {measureCalibrationWindow} from '../lib/acoustic-calibration.mjs';

test('all shape and curve combinations match independent numerical examples and boundary cases',()=>{
  const curves=['LINEAR','LOGARITHMIC','SMOOTH_STEP','INVERSE_SQUARE'];
  const examples={
    SPHERE:[0.5625,0.4375,0.323727637417,0.40673828125,0.259898477157],
    BOX:[0.8,0.2,0.135160274837,0.104,0.147928994083],
    CYLINDER:[2/3,1/3,0.236617484610,0.259259259259,0.2],
    HEMISPHERE:[0.503891109269,0.496108890731,0.376295647547,0.494163453925,0.304399524376]
  };
  for(const [shape,[distance,...gains]] of Object.entries(examples)){
    const bounds={shape,radius:16,width:20,depth:16,height:12};
    const t=expectedDistance(bounds,[8,4,1]);
    assert(Math.abs(t-distance)<1e-10);
    for(const [index,curve] of curves.entries()){
      assert(Math.abs(expectedGain(curve,t)-gains[index])<1e-10,`${shape}/${curve}`);
      assert.equal(expectedGain(curve,expectedDistance(bounds,[0,0,0])),1);
      const edge=shape==='BOX'?10:16;
      assert.equal(expectedGain(curve,expectedDistance(bounds,[edge,0,0])),0);
      assert.equal(expectedGain(curve,expectedDistance(bounds,[edge+1,0,0])),0);
    }
  }
  assert.equal(expectedDistance({shape:'HEMISPHERE',radius:16,height:12},[6,-2,0]),1);
  assert(expectedGain('INVERSE_SQUARE',1-2**-20)>0.1);
  assert.equal(expectedGain('INVERSE_SQUARE',1),0);
});

async function capture(amplitude) {
  const frames=48000, buffer=Buffer.alloc(frames*4);
  for(let i=0;i<frames;i++) {
    const sample=amplitude*Math.sin(2*Math.PI*440*i/48000);
    buffer.writeInt16LE(Math.round(sample*32768*0.6),i*4);
    buffer.writeInt16LE(Math.round(sample*32768*0.8),i*4+2);
  }
  const file={async read(target,offset,length,position){
    return {bytesRead:buffer.copy(target,offset,position,position+length)};
  }};
  const layout={frames,rate:48000,offset:0};
  return [
    await measureCalibrationWindow(file,layout,0,24000),
    await measureCalibrationWindow(file,layout,24000,48000)
  ];
}

test('measured PCM rejects wrong shapes, wrong curves, and leaks beyond the boundary',async()=>{
  const sphere=profiles[0].bounds, box=profiles.find(profile=>profile.bounds.shape==='BOX').bounds;
  const amplitude=0.12;
  const gain=(bounds,point)=>expectedGain(bounds.curve,expectedDistance(bounds,offsets[point]));
  const expected=amplitude*gain(sphere,'quarter');
  assert.equal(compareBoundsPoint(expected,await capture(expected)).class,'measurable');
  const wrongCurve=await capture(amplitude*gain({...sphere,curve:'SMOOTH_STEP'},'quarter'));
  assert.throws(()=>compareBoundsPoint(expected,wrongCurve),/differs/);
  const wrongShape=await capture(amplitude*gain(sphere,'corner'));
  assert.throws(()=>compareBoundsPoint(amplitude*gain(box,'corner'),wrongShape),/outside/);
  const leaked=await capture(0.0002);
  assert.throws(()=>compareBoundsPoint(0,leaked),/outside/);
  assert.equal(compareBoundsPoint(0,await capture(0)).class,'silent');
  assert.equal(compareBoundsPoint(0.000002,await capture(0)).class,'below-resolution');
  assert.equal(compareBoundsPoint(0.0002,leaked).class,'low-level');
});
