import test from 'node:test';
import assert from 'node:assert/strict';
import {mkdtemp,writeFile,rm} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {createHash} from 'node:crypto';
import {allowed,mavenPath,download} from '../distribution.mjs';
import {inside} from '../lib/util.mjs';

test('launcher rules exclude other OS natives and opt-in demo arguments',()=>{
  assert.equal(allowed(undefined,'linux'),true);
  assert.equal(allowed([{action:'allow',os:{name:'windows'}}],'linux'),false);
  assert.equal(allowed([{action:'allow'},{action:'disallow',os:{name:'windows'}}],'windows'),false);
  assert.equal(allowed([{action:'allow',features:{is_demo_user:true}}],'linux'),false);
  assert.equal(allowed([{action:'allow',os:{name:'linux',arch:'x86_64'}}],'linux','x64'),true);
});

test('concurrent downloads publish complete shared blobs and target files atomically',async t=>{
  const dir=await mkdtemp(join(tmpdir(),'abs-shared-blob-'));t.after(()=>rm(inside(tmpdir(),dir),{recursive:true,force:true}));
  const bytes=Buffer.alloc(512*1024,123),sha256=createHash('sha256').update(bytes).digest('hex'),original=globalThis.fetch;
  globalThis.fetch=async()=>new Response(bytes);t.after(()=>{globalThis.fetch=original;});
  const paths=Array.from({length:12},(_,i)=>join(dir,`target-${i}.jar`));
  await Promise.all(paths.map((path,i)=>new Promise(resolve=>setTimeout(resolve,i)).then(()=>download(path,{url:'https://fixture.invalid/immutable.jar',sha256},undefined,join(dir,'blobs')))));
  for(const path of paths)assert.equal(createHash('sha256').update(await import('node:fs/promises').then(fs=>fs.readFile(path))).digest('hex'),sha256);
});
test('Maven coordinates retain classified natives and reject escaping paths',()=>{
  assert.equal(mavenPath('org.lwjgl:lwjgl:3.3.1:natives-linux'),'org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1-natives-linux.jar');
  for(const coordinate of ['../x:lib:1','org:test:../../x','org:../x:1'])assert.throws(()=>mavenPath(coordinate));
});
test('download cache corruption fails before network access',async()=>{
  const dir=await mkdtemp(join(tmpdir(),'abs-distribution-'));
  try{const file=join(dir,'artifact.jar');await writeFile(file,'corrupt');await assert.rejects(download(file,{url:'https://invalid.example/artifact.jar',sha256:'0'.repeat(64)}),/Corrupt cached artifact/);await assert.rejects(download(file,{url:'http://invalid.example',sha256:'0'.repeat(64)}),/HTTPS/);}finally{await rm(inside(tmpdir(),dir),{recursive:true,force:true});}
});
