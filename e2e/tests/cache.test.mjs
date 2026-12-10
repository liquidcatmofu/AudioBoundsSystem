import test from 'node:test';
import assert from 'node:assert/strict';
import {mkdtemp,rm,writeFile} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {verifyArtifactCache} from '../prepare.mjs';
import {inside,hash,writeJson,javaArg,javaEnvironment} from '../lib/util.mjs';
test('artifact cache rejects foreign provenance and corrupt bytes',async t=>{
  const dir=await mkdtemp(join(tmpdir(),'abs-e2e-cache-'));t.after(()=>rm(inside(tmpdir(),dir),{recursive:true,force:true}));
  await writeFile(join(dir,'mctest.jar'),'test jar');await writeFile(join(dir,'LICENSE'),'MIT fixture');
  const conditions={commit:'test-source',recipe:1};const key=hash(JSON.stringify(conditions));
  await writeJson(join(dir,'manifest.json'),{key,conditions,files:{'mctest.jar':hash('test jar'),LICENSE:hash('MIT fixture')}});
  assert.equal((await verifyArtifactCache(dir,key)).key,key);
  await assert.rejects(verifyArtifactCache(dir,'other-source'),/provenance/);
  await writeFile(join(dir,'mctest.jar'),'corrupted');await assert.rejects(verifyArtifactCache(dir,key),/integrity/);
});
test('cache manifest paths cannot escape cache',async t=>{
  const dir=await mkdtemp(join(tmpdir(),'abs-e2e-cache-'));t.after(()=>rm(inside(tmpdir(),dir),{recursive:true,force:true}));
  const conditions={commit:'test-source'};const key=hash(JSON.stringify(conditions));
  await writeJson(join(dir,'manifest.json'),{key,conditions,files:{'../escape':'hash'}});
  await assert.rejects(verifyArtifactCache(dir,key),/strictly inside/);
});
test('Java arguments quote paths and reject NUL',()=>{
  assert.equal(javaArg('a b#c'),'"a b#c"');assert.equal(javaArg('C:\\a b'),'"C:\\\\a b"');assert.throws(()=>javaArg('a\0b'));
});
test('child JVM options are isolated without editing the developer environment',()=>{
  const previous=process.env.JAVA_TOOL_OPTIONS;
  try{process.env.JAVA_TOOL_OPTIONS='-Xmx9G';const env=javaEnvironment('/example/jdk');assert.equal(env.JAVA_TOOL_OPTIONS,undefined);assert.equal(process.env.JAVA_TOOL_OPTIONS,'-Xmx9G');}
  finally{if(previous===undefined)delete process.env.JAVA_TOOL_OPTIONS;else process.env.JAVA_TOOL_OPTIONS=previous;}
});
