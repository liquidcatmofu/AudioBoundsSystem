import test from 'node:test';
import assert from 'node:assert/strict';
import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {mkdtemp,readdir,readFile,stat,rm} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {inside} from '../lib/util.mjs';
const exec=promisify(execFile);

test('distribution preparation failure cannot pass or imply that unexecuted suites ran',async t=>{
  const dir=await mkdtemp(join(tmpdir(),'abs-verify-failure-'));t.after(()=>rm(inside(tmpdir(),dir),{recursive:true,force:true}));
  await assert.rejects(exec(process.execPath,[join(import.meta.dirname,'../verify.mjs'),'smokeTest','--loader','all'],{env:{...process.env,ABS_E2E_STATE_DIR:dir,ABS_JAVA17_HOME:join(dir,'missing-jdk')},windowsHide:true,timeout:15000}),e=>e.code===1);
  const [id]=await readdir(join(dir,'verification')),result=JSON.parse(await readFile(join(dir,'verification',id,'result.json'),'utf8'));
  assert.equal(result.ok,false);assert(result.error);assert.deepEqual(result.notRun,['smoke-forge','smoke-fabric']);assert.equal(result.results[0].label,'distribution-build');assert.equal(result.results[0].ok,false);
  assert.match(result.inputs.sha256,/^[a-f0-9]{64}$/);
  await assert.rejects(stat(join(dir,'verification.lock')),e=>e.code==='ENOENT');
});
