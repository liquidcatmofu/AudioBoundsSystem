import {open} from 'node:fs/promises';
import {waveLayout} from './pcm.mjs';

async function residual(file,layout,start,end,removeTone) {
  const bytes=Buffer.alloc((end-start)*4);
  const {bytesRead}=await file.read(bytes,0,bytes.length,layout.offset+start*4);
  if(bytesRead!==bytes.length)throw Error('Incomplete toast comparison interval');
  const data=Float64Array.from({length:end-start},(_,i)=>
    (bytes.readInt16LE(i*4)+bytes.readInt16LE(i*4+2))/65536);
  if(!removeTone)return data;
  // Whole 440 Hz cycles per fit. The final saved excerpt is exactly 0.3 s.
  for(let start=0;start<data.length;start+=2400) {
    const end=Math.min(start+2400,data.length), n=end-start;
    let sine=0,cosine=0,dc=0;
    for(let i=start;i<end;i++) {
      const phase=2*Math.PI*440*i/layout.rate;
      sine+=data[i]*Math.sin(phase);cosine+=data[i]*Math.cos(phase);dc+=data[i];
    }
    for(let i=start;i<end;i++) {
      const phase=2*Math.PI*440*i/layout.rate;
      data[i]-=(dc+2*sine*Math.sin(phase)+2*cosine*Math.cos(phase))/n;
    }
  }
  return data;
}

function similarity(a,b) {
  let dot=0,energyA=0,energyB=0;
  for(let i=0;i<a.length;i++){dot+=a[i]*b[i];energyA+=a[i]**2;energyB+=b[i]**2;}
  return {score:dot/(Math.sqrt(energyA*energyB)||1),scale:dot/(energyB||1)};
}

function align(query,reference) {
  const stride=61, shortlist=[];
  let queryEnergy=0;
  for(let i=0;i<query.length;i+=stride)queryEnergy+=query[i]**2;
  // Screen every integer lag, then score the best candidates at full sample rate.
  for(let lag=0;lag<=reference.length-query.length;lag++){
    let dot=0,energy=0;
    for(let i=0;i<query.length;i+=stride){
      const sample=reference[lag+i];
      dot+=query[i]*sample;
      energy+=sample*sample;
    }
    const score=dot/(Math.sqrt(queryEnergy*energy)||1);
    if(shortlist.length===32&&score<=shortlist.at(-1).score)continue;
    shortlist.push({score,lag});
    shortlist.sort((a,b)=>b.score-a.score);
    if(shortlist.length>32)shortlist.pop();
  }
  let best={score:-1,lag:0};
  for(const {lag} of shortlist) {
    const result=similarity(query,reference.subarray(lag,lag+query.length));
    if(result.score>best.score)best={...result,lag};
  }
  return best;
}

function features(data) {
  const envelope=[], spectrogram=[];
  const n=960;
  for(let start=0;start+n<=data.length;start+=480){
    const samples=data.subarray(start,start+n);
    envelope.push(Math.sqrt(samples.reduce((sum,x)=>sum+x*x,0)/n));
    const window=samples.map((x,i)=>x*(0.5-0.5*Math.cos(2*Math.PI*i/(n-1))));
    spectrogram.push(Array.from({length:160},(_,k)=>{
      const w=2*Math.PI*(k+1)/n;
      let re=0,im=0;
      for(let i=0;i<n;i++){re+=window[i]*Math.cos(w*i);im+=window[i]*Math.sin(w*i);}
      return Math.hypot(re,im)/n;
    }));
  }
  return {envelope,spectrogram};
}

export async function inspectToast(capture,{toastReference,excerpt,device}) {
  const excerptFile=await open(excerpt,'r');
  let query;
  try {
    const layout=await waveLayout(excerptFile);
    if(layout.rate!==48000||layout.frames!==14400)throw Error('Expected 0.3 s excerpt at 48 kHz');
    query=await residual(excerptFile,layout,0,layout.frames,true);
  } finally { await excerptFile.close(); }
  const queryFeatures=features(query), rows=[];
  const file=await open(capture,'r');
  try {
    const layout=await waveLayout(file);
    for(const interval of toastReference){
      const control=!!interval.state;
      const data=await residual(file,layout,interval.start,interval.end,control);
      const alignment=align(query,data);
      const aligned=features(data.subarray(alignment.lag,alignment.lag+query.length));
      let peak50ms=0;
      for(let i=0;i+2400<=data.length;i+=2400){
        const rms=Math.sqrt(data.subarray(i,i+2400).reduce((sum,x)=>sum+x*x,0)/2400);
        peak50ms=Math.max(peak50ms,rms);
      }
      rows.push({...interval,...alignment,peak50ms,
        envelopeScore:similarity(queryFeatures.envelope,aligned.envelope).score,
        spectrogramScore:similarity(queryFeatures.spectrogram.flat(),aligned.spectrogram.flat()).score,
        aligned});
    }
  } finally { await file.close(); }
  return {device,excerpt,queryFeatures,rows,spectrogram:{frequencyStepHz:50,frameStepMs:10,windowMs:20}};
}
