import assert from 'node:assert/strict';

function timestamp(value) {
  assert(typeof value === 'string' && /^\d+$/.test(value), 'Invalid JFR timestamp');
  return BigInt(value);
}

export function countAudioTransferReads({boundaries, reads}, expectedWindows) {
  assert(Array.isArray(boundaries) && Array.isArray(reads), 'Missing JFR transfer data');
  assert.equal(boundaries.length, 2 * expectedWindows.length, 'Missing or extra JFR boundaries');
  const ordered = boundaries.map(marker => ({...marker, time:timestamp(marker.at)}))
    .sort((a, b) => a.time < b.time ? -1 : a.time > b.time ? 1 : 0);
  const seen = new Set();
  const windows = expectedWindows.map(({id, files}, index) => {
    const begin = ordered[2 * index];
    const end = ordered[2 * index + 1];
    assert(!seen.has(id), `Duplicate expected window: ${id}`);
    seen.add(id);
    assert(begin.window === id && begin.phase === 'begin' && end.window === id && end.phase === 'end',
      `Missing, duplicate or out-of-order JFR boundary for ${id}`);
    assert(begin.time < end.time && (index === 0 || ordered[2 * index - 1].time < begin.time),
      `Invalid or overlapping JFR window: ${id}`);
    return {id, from:begin.time, until:end.time, totals:new Map(files.map(
      ({file, expected}) => [file, {file, expected, observed:0, startBytes:0, headerBytes:0}]))};
  });

  for (const read of reads) {
    const start = timestamp(read.start);
    const end = timestamp(read.end);
    assert(start <= end && Number.isSafeInteger(read.bytes) && read.bytes > 0, 'Invalid JFR file read');
    const window = windows.find(({from, until}) => from < start && start < until && end < until);
    if (read.kind === 'header' || read.kind === 'start') {
      assert.equal(read.bytes, 4, 'Unexpected Ogg header read size');
      // GUI browsing, subsequent Controller loops and pre-join playback also inspect headers.
      if (!window) {
        assert(windows.some(w => w.totals.has(read.file)), 'Unknown audio outside transfer windows');
        continue;
      }
      const total = window?.totals.get(read.file);
      assert(total, 'Unexpected playback header: ' + read.file);
      if (read.kind === 'start') total.startBytes += read.bytes;
      else total.headerBytes += read.bytes;
      continue;
    }
    assert(read.kind === 'transfer' && read.thread === 'abs-audio-transfer',
      'Unexpected audio I/O on ' + read.thread + ': ' + read.file);
    assert(window, `Audio transfer outside JFR windows or crossing a boundary: ${read.file}`);
    const total = window.totals.get(read.file);
    assert(total, `Unexpected audio transfer in ${window.id}: ${read.file}`);
    total.observed += read.bytes;
  }

  return windows.map(({id, totals}) => ({id, files:[...totals.values()]}));
}
