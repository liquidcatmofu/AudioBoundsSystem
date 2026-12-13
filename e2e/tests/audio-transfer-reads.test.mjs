import assert from 'node:assert/strict';
import test from 'node:test';
import {countAudioTransferReads} from '../lib/audio-transfer-reads.mjs';

const base = 1796981930000000000n;
const at = offset => String(base + BigInt(offset));
const marker = (window, phase, time) => ({window, phase, at:at(time)});
const read = (start, end, bytes=8, file='speaker.ogg') => ({file, kind:'transfer', thread:'abs-audio-transfer', start:at(start), end:at(end), bytes});
const boundaries = [
  marker('cold', 'begin', 1), marker('cold', 'end', 8),
  marker('warm', 'begin', 10), marker('warm', 'end', 15),
];
const expected = [
  {id:'cold', files:[{file:'speaker.ogg', expected:16}]},
  {id:'warm', files:[{file:'speaker.ogg', expected:0}]},
];

test('assigns same-recording reads at nanosecond precision to their exact intervals', () => {
  const capture = {boundaries:[...boundaries].reverse(), reads:[read(5, 7), read(2, 4)]};
  assert.deepEqual(countAudioTransferReads(capture, expected).map(({files}) => files[0].observed), [16, 0]);
  capture.reads = [read(5, 7), read(11, 12)];
  assert.deepEqual(countAudioTransferReads(capture, expected).map(({files}) => files[0].observed), [8, 8]);
});

test('fails missing, duplicate, mismatched and overlapping boundaries', () => {
  for (const markers of [
    boundaries.slice(1),
    [...boundaries, boundaries[0]],
    [boundaries[0], boundaries[0], ...boundaries.slice(2)],
    [boundaries[0], marker('other', 'end', 8), ...boundaries.slice(2)],
    [boundaries[0], marker('cold', 'end', 11), ...boundaries.slice(2)],
  ]) {
    assert.throws(() => countAudioTransferReads({boundaries:markers, reads:[]}, expected), /JFR boundary|JFR boundaries|JFR window/);
  }
});

test('fails reads before, between, after or across windows and unexpected files', () => {
  for (const item of [read(0, 1), read(9, 9), read(16, 17), read(7, 11)]) {
    assert.throws(() => countAudioTransferReads({boundaries, reads:[item]}, expected), /outside JFR windows/);
  }
  assert.throws(() => countAudioTransferReads({boundaries, reads:[read(4, 5, 8, 'other.ogg')]}, expected),
    /Unexpected audio transfer/);
});

test('accounts for bounded startup separately and rejects full reads even on a warm hit', () => {
  const start = {...read(11,12,4), thread:'Server thread', kind:'start'};
  const warm = countAudioTransferReads({boundaries, reads:[start]}, expected)[1].files[0];
  assert.equal(warm.observed, 0);
  assert.equal(warm.startBytes, 4);
  for (const bad of [{...start,bytes:8192}, {...start,kind:'transfer'}, {...start,kind:'unexpected'}])
    assert.throws(() => countAudioTransferReads({boundaries,reads:[bad]},expected));
});
