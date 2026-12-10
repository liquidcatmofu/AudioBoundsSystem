import assert from 'node:assert/strict';

export function assertGameTestResult(output,minimum=6) {
  const text=output.replace(/\u001b\[[0-?]*[ -/]*[@-~]/g,'');
  const completed=[...text.matchAll(/(\d+) GAME TESTS COMPLETE/g)].at(-1);
  const passed=[...text.matchAll(/All (\d+) required tests passed/g)].at(-1);
  assert(completed&&passed,'Missing GameTest completion or passed-count record');
  assert(Number(completed[1])>=minimum&&Number(passed[1])>=minimum,`Expected at least ${minimum} GameTests; completed=${completed[1]}, passed=${passed[1]}`);
  return {completed:Number(completed[1]),passed:Number(passed[1])};
}
