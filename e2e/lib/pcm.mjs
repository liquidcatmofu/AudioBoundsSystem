import assert from 'node:assert/strict';

const pcmGuid = '0100000000001000800000aa00389b71';

async function read(file, position, length) {
  const buffer = Buffer.alloc(length);
  assert.equal((await file.read(buffer, 0, length, position)).bytesRead, length, 'Truncated WAV');
  return buffer;
}

export async function waveLayout(file, {live = false} = {}) {
  const {size} = await file.stat();
  const riff = await read(file, 0, 12);
  assert.equal(riff.toString('ascii',0,4), 'RIFF');
  assert.equal(riff.toString('ascii',8), 'WAVE');
  if (!live) assert.equal(riff.readUInt32LE(4) + 8, size, 'Unfinalized or truncated RIFF');
  let format, data;
  for (let offset = 12; offset < size;) {
    const chunk = await read(file, offset, 8);
    const type = chunk.toString('ascii',0,4), length = chunk.readUInt32LE(4);
    const payload = offset + 8, next = payload + length + length % 2;
    if (!(live && type === 'data')) assert(next <= size, `Truncated ${type} chunk`);
    if (type === 'fmt ') {
      assert(!format && length >= 16, 'Invalid or repeated fmt chunk');
      const fmt = await read(file,payload,Math.min(length,40));
      const tag = fmt.readUInt16LE(0), rate = fmt.readUInt32LE(4);
      assert(tag === 1 || (tag === 0xfffe && length >= 40 &&
        fmt.readUInt16LE(16) >= 22 && 18 + fmt.readUInt16LE(16) <= length &&
        fmt.readUInt16LE(18) === 16 && [0,3].includes(fmt.readUInt32LE(20)) &&
        fmt.subarray(24,40).toString('hex') === pcmGuid), 'Unsupported WAV encoding');
      assert(rate > 0 && fmt.readUInt16LE(2) === 2 && fmt.readUInt16LE(14) === 16 &&
        fmt.readUInt16LE(12) === 4 && fmt.readUInt32LE(8) === rate * 4, 'Expected stereo PCM16');
      format = {channels:2, rate, format:tag === 1 ? 'PCM16 LE' : 'WAVE_FORMAT_EXTENSIBLE / PCM16 LE'};
    }
    if (type === 'data') {
      assert(format && !data, 'Missing format or repeated data chunk');
      const bytes = live ? size - payload : length;
      assert(live || (bytes > 0 && bytes % 4 === 0), 'Incomplete PCM frame data');
      data = {offset:payload, frames:Math.floor(bytes / 4)};
      // Wave Writer appends PCM through EOF. Its length fields are provisional.
      if (live) break;
    }
    offset = next;
  }
  assert(format && data, 'Missing fmt or data chunk');
  return {...format,...data,bytes:size,seconds:data.frames/format.rate,finalized:!live};
}

export function validateWindows(windows, expected, frames) {
  const names=windows.map(window => window.name);
  assert.equal(new Set(names).size,names.length,'Duplicate PCM windows');
  assert.deepEqual(names,expected,'Unexpected or missing PCM windows');
  let previousEnd = 0;
  for (const {name,start,end} of windows) {
    assert(Number.isSafeInteger(start) && Number.isSafeInteger(end) &&
      start >= previousEnd && end > start && end <= frames,`Invalid or overlapping PCM window: ${name}`);
    previousEnd = end;
  }
}

export async function measurePcm(file, layout, start, end, frequencies) {
  validateWindows([{name:'measurement',start,end}],['measurement'],layout.frames);
  assert(frequencies.every(hz => Number.isFinite(hz) && hz > 0 && hz < layout.rate / 2), 'Invalid measurement frequency');
  const channels = Array.from({length:2}, () => ({
    sum:0, squares:0, peak:0, clipped:0,
    tones:frequencies.map(hz => ({hz,sine:0,cosine:0}))
  }));
  for (let position = start; position < end;) {
    const count = Math.min(4096,end-position);
    const buffer = await read(file,layout.offset+position*4,count*4);
    for (let frame = 0; frame < count; frame++,position++) {
      for (const [index, channel] of channels.entries()) {
        const integer = buffer.readInt16LE(frame*4+index*2);
        const sample = integer / 32768;
        channel.sum += sample;
        channel.squares += sample*sample;
        channel.peak = Math.max(channel.peak,Math.abs(sample));
        if (integer === -32768 || integer === 32767) channel.clipped++;
        for (const tone of channel.tones) {
          const phase = 2*Math.PI*tone.hz*(position-start)/layout.rate;
          tone.sine += sample*Math.sin(phase);
          tone.cosine += sample*Math.cos(phase);
        }
      }
    }
  }
  const count = end-start;
  const measured = channels.map(channel => {
    const dc = channel.sum/count;
    return {dc,rms:Math.sqrt(channel.squares/count),peak:channel.peak,clipped:channel.clipped,
      acRms:Math.sqrt(Math.max(0,channel.squares/count-dc*dc)),
      tones:Object.fromEntries(channel.tones.map(({hz,sine,cosine}) => [hz,2*Math.hypot(sine,cosine)/count]))};
  });
  const stereo = Object.fromEntries(frequencies.map(hz => [hz,Math.hypot(...measured.map(channel => channel.tones[hz]))]));
  return {start,end,channels:measured,stereo};
}
