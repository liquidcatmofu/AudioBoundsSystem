import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';

const required = readFileSync(new URL('../../forge/src/gametest/required-gametests.txt', import.meta.url), 'utf8').trim().split(/\r?\n/);

export function assertGameTestResult(output) {
  const minimum = required.length;
  assert(minimum >= 8 && new Set(required).size === minimum, 'Invalid required GameTest list');
  const text=output.replace(/\u001b\[[0-?]*[ -/]*[@-~]/g,'');
  const completed=[...text.matchAll(/(\d+) GAME TESTS COMPLETE/g)].at(-1);
  const passed=[...text.matchAll(/All (\d+) required tests passed/g)].at(-1);
  assert(completed&&passed,'Missing GameTest completion or passed-count record');
  assert(Number(completed[1])>=minimum&&Number(passed[1])>=minimum,`Expected at least ${minimum} GameTests; completed=${completed[1]}, passed=${passed[1]}`);
  const names = new Set([...text.matchAll(/ABS_GAME_TEST_PASS (\w+)/g)].map(match => match[1]));
  for (const name of required) assert(names.has(name), 'Missing required GameTest: ' + name);
  return {completed:Number(completed[1]),passed:Number(passed[1])};
}
