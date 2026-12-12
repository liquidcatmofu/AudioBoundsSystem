import assert from 'node:assert/strict';
import {readdirSync,statSync} from 'node:fs';
import {mkdir, open, readFile, writeFile} from 'node:fs/promises';
import {join} from 'node:path';
import {waveLayout} from './pcm.mjs';

const rate = 48000;


export const maxWaveBytes = 48 * 1024 * 1024;

export const waveFile = 'acoustic-probe.wav';
export const settleFrames = 24000;
export const windowFrames = 24000;

export async function collectWaveWindows(frame,wait,name,observed) {
  const start=observed+settleFrames, end=start+2*windowFrames;
  await wait(async()=>(await frame())>=end,`Wave Writer fills ${name} windows`);
  return [
    {name:`${name}/1`,start,end:start+windowFrames},
    {name:`${name}/2`,start:start+windowFrames,end}
  ];
}
export const waveOptions = ['soundCategory_master:1.0','soundCategory_blocks:1.0']
  .concat(['record','weather','hostile','neutral','player','voice'].map(category=>`soundCategory_${category}:0.0`))
  .concat('directionalAudio:false', 'soundDevice:""').join('\n') + '\n';

export async function quietWaveOptions(cwd, toastDiagnostic) {
  const tutorial='tutorialStep:none\n';
  if(toastDiagnostic)return tutorial;
  const name='abs-e2e-quiet';
  const pack=join(cwd,'resourcepacks',name);
  const assets=join(pack,'assets','minecraft');
  await mkdir(assets,{recursive:true});
  await writeFile(join(pack,'pack.mcmeta'),JSON.stringify({pack:{pack_format:15,description:'ABS E2E: suppress unrelated toast audio'}}));
  const sounds=Object.fromEntries(['in','out','challenge_complete'].map(name=>[`ui.toast.${name}`,{replace:true,sounds:[]}]));
  await writeFile(join(assets,'sounds.json'),JSON.stringify(sounds));
  return tutorial+`resourcePacks:["file/${name}"]\n`;
}

export async function configureWave(cwd) {
  const config = join(cwd, 'acoustic-probe.conf');
  await writeFile(config, [
    'channels = stereo', 'sample-type = int16', 'frequency = 48000',
    'hrtf = false', 'output-limiter = false', 'volume-adjust = 0',
    '[wave]', `file = ${waveFile}`, 'bformat = false', ''
  ].join('\n'), {flag:'wx'});
  return {ALSOFT_CONF:config, ALSOFT_DRIVERS:'wave', ALSOFT_LOGLEVEL:'3', ALSOFT_LOGFILE:join(cwd,'openal.log')};
}

export async function waveDevice(cwd) {
  const log = await readFile(join(cwd,'openal.log'), 'utf8');
  assert.match(log, /Initialized backend "wave"/);
  assert.match(log, /Created device [^\r\n]*"Wave File Writer"/);
  assert(!/Created device [^\r\n]*"(?:No Output|Null Output)"/i.test(log), 'Unexpected null device');
  return {
    version: log.match(/Initializing library ([^\r\n]+)/)?.[1],
    supportedBackends: log.match(/Supported backends: ([^\r\n]+)/)?.[1],
    mixerLog: log.split(/\r?\n/).filter(line => /HRTF|limiter|volume-adjust|Dither|format/i.test(line))
  };
}

export async function waveFrame(cwd) {
  const file = await open(join(cwd,waveFile),'r');
  try {
    const layout = await waveLayout(file,{live:true});
    assert.equal(layout.rate,rate,'Unexpected Wave Writer sample rate');
    assert(layout.bytes <= maxWaveBytes,'Wave Writer file exceeded its capture budget');
    return layout.frames;
  } finally { await file.close(); }
}

export function captureMonitor(directory,maxBytes=maxWaveBytes) {
  const limit=new AbortController();
  let peakDiskBytes=0, peakWaveBytes=0;
  return {
    signal:limit.signal,
    sample(path) {
      const waveBytes=path?fileBytes(path):0, diskBytes=treeBytes(directory);
      peakDiskBytes=Math.max(peakDiskBytes,diskBytes);
      peakWaveBytes=Math.max(peakWaveBytes,waveBytes);
      if(waveBytes>maxBytes&&!limit.signal.aborted) {
        limit.abort(Error(`Wave Writer capture exceeded ${maxBytes} bytes: ${waveBytes}`));
      }
      return {diskBytes,waveBytes};
    },
    summary(samplePeriodMs) {
      return {peakDiskBytes,peakWaveBytes,maxWaveBytes:maxBytes,samplePeriodMs};
    }
  };
}

function fileBytes(path) {
  return statSync(path,{throwIfNoEntry:false})?.size??0;
}

function treeBytes(dir) {
  let rows;
  try{rows=readdirSync(dir,{withFileTypes:true});}catch(error){if(error.code==='ENOENT')return 0;throw error;}
  return rows.reduce((bytes,row)=>{
    const path=join(dir,row.name);
    return bytes+(row.isDirectory()?treeBytes(path):row.isFile()?fileBytes(path):0);
  },0);
}
