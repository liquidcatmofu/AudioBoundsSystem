import test from 'node:test';
import assert from 'node:assert/strict';
import {assertGameTestResult} from '../lib/results.mjs';

test('GameTest acceptance rejects zero, missing completion and incomplete pass counts',()=>{
  for(const output of ['BUILD SUCCESSFUL','0 GAME TESTS COMPLETE\nAll 0 required tests passed :)','6 GAME TESTS COMPLETE\nAll 5 required tests passed :)','All 6 required tests passed :)'])assert.throws(()=>assertGameTestResult(output));
  assert.deepEqual(assertGameTestResult('\u001b[32m6 GAME TESTS COMPLETE\u001b[0m\nAll 6 required tests passed :)'),{completed:6,passed:6});
});
