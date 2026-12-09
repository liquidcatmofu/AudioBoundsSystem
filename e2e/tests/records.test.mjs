import test from 'node:test';
import assert from 'node:assert/strict';
import {mkdtemp,mkdir,rm,readdir} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {pruneRuns} from '../lib/records.mjs';
import {writeJson,inside} from '../lib/util.mjs';
test('retention preserves current, unknown and undrained runs; bounds completed history',async t=>{
  const base=await mkdtemp(join(tmpdir(),'abs-e2e-records-'));t.after(()=>rm(inside(tmpdir(),base),{recursive:true,force:true}));
  for(const [id,ok,remaining] of [['old',true,[]],['new',true,[]],['failed',false,[]],['undrained',false,[42]],['current',true,[]]]) {
    const dir=join(base,id);await mkdir(dir);await writeJson(join(dir,'run.json'),{kind:'abs-e2e',schema:1,id});
    await writeJson(join(dir,'result.json'),{ok,finished:id==='new'?2:1,cleanup:{remaining}});
  }
  await mkdir(join(base,'unknown'));await pruneRuns(base,join(base,'current'),1);
  assert.deepEqual((await readdir(base)).sort(),['current','failed','new','undrained','unknown']);
});
