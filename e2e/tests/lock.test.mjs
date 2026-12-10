import test from 'node:test';
import assert from 'node:assert/strict';
import {mkdtemp,rm,access,open,writeFile,unlink,readFile} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {withRunLock} from '../lib/lock.mjs';
import {inside} from '../lib/util.mjs';
import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {root} from '../lib/util.mjs';

test('run lock is released after initialization, owner-write failure and interruption',async t=>{
  const dir=await mkdtemp(join(tmpdir(),'abs-e2e-lock-'));t.after(()=>rm(inside(tmpdir(),dir),{recursive:true,force:true}));const path=join(dir,'run.lock');
  await assert.rejects(withRunLock(path,()=>{throw Error('initialization failed');}),/initialization failed/);await assert.rejects(access(path));
  await assert.rejects(withRunLock(path,()=>assert.fail(),{openFile:async(...args)=>{const handle=await open(...args);handle.writeFile=async()=>{throw Error('owner write failed');};return handle;}}),/owner write failed/);await assert.rejects(access(path));
  const controller=new AbortController();
  await assert.rejects(withRunLock(path,async()=>{controller.abort(Error('interrupted'));controller.signal.throwIfAborted();},{signal:controller.signal}),/interrupted/);await assert.rejects(access(path));
  await writeFile(path,'existing owner');await assert.rejects(withRunLock(path,()=>assert.fail()),/Another E2E/);assert.equal(await readFile(path,'utf8'),'existing owner');await unlink(path);
  await withRunLock(path,async()=>42);await assert.rejects(access(path));
});

test('real runner initialization failure after acquiring lock releases it',async t=>{
  const dir=await mkdtemp(join(tmpdir(),'abs-e2e-init-'));t.after(()=>rm(inside(tmpdir(),dir),{recursive:true,force:true}));
  await writeFile(join(dir,'runs'),'prevents session mkdir');
  await assert.rejects(promisify(execFile)(process.execPath,[join(root,'e2e/runner.mjs'),'--prepare-only'],{env:{...process.env,ABS_E2E_STATE_DIR:dir},windowsHide:true,timeout:10000}),error=>error.code===1);
  await assert.rejects(access(join(dir,'run.lock')));
});
