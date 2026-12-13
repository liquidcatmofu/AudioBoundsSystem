import {readFileSync} from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import {assertGameTestResult} from '../lib/results.mjs';

test('GameTest acceptance rejects zero, missing completion and incomplete pass counts',()=>{
  for(const output of ['BUILD SUCCESSFUL','0 GAME TESTS COMPLETE\nAll 0 required tests passed :)','6 GAME TESTS COMPLETE\nAll 5 required tests passed :)','All 6 required tests passed :)'])assert.throws(()=>assertGameTestResult(output));
  const names = readFileSync(new URL('../../forge/src/gametest/required-gametests.txt', import.meta.url), 'utf8').trim().split(/\r?\n/);
  const summary = '\u001b[32m8 GAME TESTS COMPLETE\u001b[0m\nAll 8 required tests passed :)';
  const passes = names.map(name => 'ABS_GAME_TEST_PASS ' + name);
  assert.throws(() => assertGameTestResult([...passes.slice(1), passes[1], summary].join('\n')), /Missing required/);
  assert.deepEqual(assertGameTestResult([...passes, summary].join('\n')), {completed:8,passed:8});
});
