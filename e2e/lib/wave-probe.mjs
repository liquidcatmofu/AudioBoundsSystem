import assert from 'node:assert/strict';
import {open, readFile, stat, writeFile} from 'node:fs/promises';
import {join} from 'node:path';
import {performance} from 'node:perf_hooks';

const rate = 48000;
const frameBytes = 4;
const headerBytes = 68;
const maxBytes = 48 * 1024 * 1024;
const pcmGuid = '0100000000001000800000aa00389b71';
export const waveFile = 'acoustic-probe.wav';
export const waveOptions = ['master','blocks','music','record','weather','hostile','neutral','player','ambient','voice']
  .map(category => `soundCategory_${category}:${['master','blocks'].includes(category) ? '1.0' : '0.0'}`)
  .filter(line => !/^soundCategory_(music|ambient):/.test(line))
  .concat('directionalAudio:false', 'soundDevice:""').join('\n') + '\n';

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

export async function waveWindow(cwd, wait) {
  const readFrame = async () => {
    const {size} = await stat(join(cwd,waveFile));
    assert(size >= headerBytes && size <= maxBytes, `Unexpected Wave Writer size: ${size}`);
    return Math.floor((size - headerBytes) / frameBytes);
  };
  // File size can trail the mixer due to stdio buffering. Discard the first
  // half-second after each observation before taking a fixed one-second window.
  const checkpoint = await readFrame();
  const start = checkpoint + rate / 2;
  const end = start + rate;
  await wait(async () => (await readFrame()) >= end, 'Wave Writer advances through measurement window');
  return {checkpoint,start,end};
}

export async function inspectWave(cwd, windows) {
  const started = performance.now(), cpu = process.cpuUsage();
  const file = await open(join(cwd,waveFile), 'r');
  try {
    const {size} = await file.stat();
    const header = Buffer.alloc(headerBytes);
    assert.equal((await file.read(header, 0, header.length, 0)).bytesRead, header.length);
    assert.equal(header.toString('ascii',0,4), 'RIFF');
    assert.equal(header.toString('ascii',8,16), 'WAVEfmt ');
    assert.equal(header.readUInt32LE(16), 40);
    assert.equal(header.toString('ascii',60,64), 'data');
    assert.equal(header.subarray(20,44).toString('hex'), 'feff020080bb000000ee0200040010001600100003000000');
    assert.equal(header.subarray(44,60).toString('hex'), pcmGuid);
    const bytes = header.readUInt32LE(64);
    assert(bytes > 0 && bytes % frameBytes === 0 && size <= maxBytes);
    assert.equal(size, bytes + headerBytes, 'Unfinalized or truncated Wave Writer data');
    assert.equal(size, header.readUInt32LE(4) + 8, 'Unfinalized or truncated RIFF');
    const frames = bytes / frameBytes;
    const measured = {};
    let previousEnd = 0;
    for (const name of ['before','playing','after']) {
      const {start,end,checkpoint} = windows[name];
      assert(start >= previousEnd && end - start === rate && end <= frames, `Invalid ${name} window`);
      previousEnd = end;
      const samples = Buffer.alloc(rate * frameBytes);
      assert.equal((await file.read(samples, 0, samples.length, headerBytes + start * frameBytes)).bytesRead, samples.length);
      measured[name] = {start,end,checkpoint,channels:[0,1].map(channel => measure(samples,channel))};
    }
    return {
      format:'WAVE_FORMAT_EXTENSIBLE / signed PCM16 LE', channels:2, rate, frames, seconds:frames/rate, bytes:size,
      windows:measured, analysisMs:performance.now()-started, analysisCpuUs:process.cpuUsage(cpu)
    };
  } finally { await file.close(); }
}

function measure(samples, channel) {
  let squares = 0, peak = 0, sine = 0, cosine = 0;
  for (let frame = 0; frame < rate; frame++) {
    const sample = samples.readInt16LE(frame * frameBytes + channel * 2) / 32768;
    const phase = 2 * Math.PI * 440 * frame / rate;
    squares += sample * sample;
    peak = Math.max(peak, Math.abs(sample));
    sine += sample * Math.sin(phase);
    cosine += sample * Math.cos(phase);
  }
  return {rms:Math.sqrt(squares / rate), peak, amplitude440:2 * Math.hypot(sine,cosine) / rate};
}

export function assertWaveTone({windows}) {
  const amplitude = name => Math.max(...windows[name].channels.map(channel => channel.amplitude440));
  const playing = amplitude('playing');
  assert(playing >= 0.001, `440 Hz missing during playback: ${playing}`);
  for (const name of ['before','after']) {
    assert(amplitude(name) < playing / 100, `440 Hz present in ${name}: ${amplitude(name)}`);
  }
}
