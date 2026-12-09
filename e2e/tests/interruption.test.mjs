import test from 'node:test';
import assert from 'node:assert/strict';
import {mkdtemp,rm,readFile} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {ProcessScope} from '../lib/process.mjs';
import {inside,until} from '../lib/util.mjs';
test('CLI interrupt produces code 130 after draining a real owned child',async t=>{
  const dir=await mkdtemp(join(tmpdir(),'abs-e2e-interrupt-'));t.after(()=>rm(inside(tmpdir(),dir),{recursive:true,force:true}));
  const scope=new ProcessScope();
  t.after(()=>scope.finish({timeoutMs:0}).catch(()=>{}));
  const cli=await scope.start(process.execPath,[join(import.meta.dirname,'fixtures/interruption.mjs'),join(dir,'ready.json'),join(dir,'result.json')]);
  await until(async()=>{try{return JSON.parse(await readFile(join(dir,'ready.json'),'utf8'));}catch(e){if(e.code==='ENOENT')return false;throw e;}},{timeoutMs:10000});
  if(process.platform==='linux')cli.child.kill('SIGINT');else cli.child.stdin.write('interrupt\n');
  await assert.rejects(scope.wait(cli,{timeoutMs:10000}),/unsuccessfully/);
  assert.equal(cli.code,130);const result=JSON.parse(await readFile(join(dir,'result.json'),'utf8'));
  assert.equal(result.interrupted,true);assert.equal(result.ok,false);assert.equal(result.cleanup.forced,false);
  await assert.rejects(scope.finish({timeoutMs:100}),e=>e.details.remaining.length===0&&!e.details.forced);
});
