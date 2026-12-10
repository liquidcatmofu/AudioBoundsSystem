import test from 'node:test';
import assert from 'node:assert/strict';
import {mkdtemp,mkdir,rm,readdir,writeFile,utimes} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {pruneRuns,inputDigest,monitorInputs} from '../lib/records.mjs';
import {writeJson,inside} from '../lib/util.mjs';
import {until,delay} from '../lib/util.mjs';

test('input evidence includes product code, resources and build settings but excludes generated output',async t=>{
  const base=await mkdtemp(join(tmpdir(),'abs-e2e-inputs-'));t.after(()=>rm(inside(tmpdir(),base),{recursive:true,force:true}));
  for(const dir of ['e2e','common/src/main/java','common/src/main/resources','common/build/classes','gradle/wrapper'])await mkdir(join(base,dir),{recursive:true});
  await writeFile(join(base,'build.gradle'),'initial');await writeFile(join(base,'common/src/main/java/ABS.java'),'class ABS {}');
  await writeFile(join(base,'common/src/main/resources/config.json'),'{}');await writeFile(join(base,'common/build/classes/ignored.class'),'generated');
  const initial=await inputDigest(base);assert(initial.files.some(f=>f.path==='common/src/main/java/ABS.java'));assert(initial.files.some(f=>f.path==='common/src/main/resources/config.json'));assert(!initial.files.some(f=>f.path.includes('/build/')));
  const monitor=monitorInputs(initial,base);t.after(()=>monitor.close());
  await utimes(join(base,'build.gradle'),new Date(),new Date());await delay(100);await monitor.flush();assert.equal(monitor.changed.size,0,'metadata-only change is not a source edit');
  await writeFile(join(base,'build.gradle'),'changed');await until(()=>monitor.changed.size>0,{timeoutMs:3000});
  assert.notEqual((await inputDigest(base)).sha256,initial.sha256);
  await writeFile(join(base,'build.gradle'),'initial');assert.equal((await inputDigest(base)).sha256,initial.sha256);assert(monitor.changed.has('build.gradle'));
});
test('retention preserves current, unknown and undrained runs; bounds completed history',async t=>{
  const base=await mkdtemp(join(tmpdir(),'abs-e2e-records-'));t.after(()=>rm(inside(tmpdir(),base),{recursive:true,force:true}));
  for(const [id,ok,remaining] of [['old',true,[]],['new',true,[]],['failed',false,[]],['undrained',false,[42]],['current',true,[]]]) {
    const dir=join(base,id);await mkdir(dir);await writeJson(join(dir,'run.json'),{kind:'abs-e2e',schema:1,id});
    await writeJson(join(dir,'result.json'),{ok,finished:id==='new'?2:1,cleanup:{remaining}});
  }
  await mkdir(join(base,'unknown'));await pruneRuns(base,join(base,'current'),1);
  assert.deepEqual((await readdir(base)).sort(),['current','failed','new','undrained','unknown']);
});
