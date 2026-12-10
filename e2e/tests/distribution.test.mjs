import test from 'node:test';
import assert from 'node:assert/strict';
import {mkdtemp,writeFile,rm} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {allowed,mavenPath,download} from '../distribution.mjs';

test('launcher rules exclude other OS natives and opt-in demo arguments',()=>{
  assert.equal(allowed(undefined,'linux'),true);
  assert.equal(allowed([{action:'allow',os:{name:'windows'}}],'linux'),false);
  assert.equal(allowed([{action:'allow'},{action:'disallow',os:{name:'windows'}}],'windows'),false);
  assert.equal(allowed([{action:'allow',features:{is_demo_user:true}}],'linux'),false);
  assert.equal(allowed([{action:'allow',os:{name:'linux',arch:'x86_64'}}],'linux','x64'),true);
});
test('Maven coordinates retain classified natives and reject escaping paths',()=>{
  assert.equal(mavenPath('org.lwjgl:lwjgl:3.3.1:natives-linux'),'org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1-natives-linux.jar');
  for(const coordinate of ['../x:lib:1','org:test:../../x','org:../x:1'])assert.throws(()=>mavenPath(coordinate));
});
test('download cache corruption fails before network access',async()=>{
  const dir=await mkdtemp(join(tmpdir(),'abs-distribution-'));
  try{const file=join(dir,'artifact.jar');await writeFile(file,'corrupt');await assert.rejects(download(file,{url:'https://invalid.example/artifact.jar',sha256:'0'.repeat(64)}),/Corrupt cached artifact/);await assert.rejects(download(file,{url:'http://invalid.example',sha256:'0'.repeat(64)}),/HTTPS/);}finally{await rm(dir,{recursive:true,force:true});}
});
