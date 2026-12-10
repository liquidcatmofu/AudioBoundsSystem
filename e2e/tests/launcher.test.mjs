import test from 'node:test';
import assert from 'node:assert/strict';
import {mkdtemp,rm,readFile,writeFile} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {inside,root,javaArg} from '../lib/util.mjs';
const exec=promisify(execFile);
test('server launcher waits for real thread termination and preserves failures',async t=>{
  const dir=await mkdtemp(join(tmpdir(),'abs-e2e-launcher-'));
  t.after(()=>rm(inside(tmpdir(),dir),{recursive:true,force:true}));
  const home=process.env.ABS_JAVA17_HOME??process.env.JAVA_HOME;
  const exe=name=>home?join(home,'bin',name+(process.platform==='win32'?'.exe':'')):name;
  await exec(exe('javac'),['--release','17','-d',dir,...['ServerLauncher.java','ClientLauncher.java','RuntimeProbe.java'].map(f=>join(root,'e2e/launcher',f)),...['Delegate.java','ReadClasspathProviderImpl.java','AbsLeak.java','TinyRemapper.java','TinyRemapperPreparedTransformerHandler.java'].map(f=>join(import.meta.dirname,'fixtures',f))],{windowsHide:true,timeout:10000});
  const args=['-Dabs.e2e.startupTimeoutMillis=500','-Dabs.e2e.maxServerMillis=500','-cp',dir,'abs.e2e.ServerLauncher','abs.e2e.Delegate'];
  for(const mode of ['success','known','known-remapper']) {
    const success=await exec(exe('java'),[...args,mode],{cwd:dir,windowsHide:true,timeout:10000});assert.match(success.stdout,/exit=0/);
    const lifecycle=JSON.parse(await readFile(join(dir,'server-lifecycle.json'),'utf8'));assert.equal(lifecycle.normalStopRequested,true);assert.deepEqual(lifecycle.unknownThreads,[]);
    assert.equal(lifecycle.knownTransformerThreadIds.length,mode==='success'?0:1);
  }
  for(const [mode,code] of [['fail',1],['no-server',1],['hang',124],['unknown',1],['abs-daemon',1],['main-fail',1],['no-stop',1]]) {
    await assert.rejects(exec(exe('java'),[...args,mode],{cwd:dir,windowsHide:true,timeout:10000}),e=>e.code===code);
    const lifecycle=JSON.parse(await readFile(join(dir,'server-lifecycle.json'),'utf8'));assert.equal(lifecycle.exitCode,code);
    if(['unknown','abs-daemon'].includes(mode))assert(lifecycle.unknownThreads.length>0);
  }
});
test('Java 17 actually reads generated argument files with spaces, quotes and UTF-8',async t=>{
  const dir=await mkdtemp(join(tmpdir(),'abs-e2e-args space-'));t.after(()=>rm(inside(tmpdir(),dir),{recursive:true,force:true}));
  const home=process.env.ABS_JAVA17_HOME??process.env.JAVA_HOME;
  const exe=name=>home?join(home,'bin',name+(process.platform==='win32'?'.exe':'')):name;
  await exec(exe('javac'),['--release','17','-d',dir,join(import.meta.dirname,'fixtures/ArgEcho.java'),join(root,'e2e/launcher/ArgFileWriter.java')],{windowsHide:true,timeout:10000});
  const value='spaces # quotes " backslash \\ 日本語\nend';const args=join(dir,'arguments.args');
  await writeFile(args+'.utf8',['-cp',dir,'abs.e2e.ArgEcho',value].map(javaArg).join('\n')+'\n');
  await exec(exe('java'),['-cp',dir,'abs.e2e.ArgFileWriter',args+'.utf8',args],{cwd:dir,windowsHide:true,timeout:5000});
  const result=await exec(exe('java'),['@'+args],{cwd:dir,windowsHide:true,timeout:5000});
  assert.equal(result.stdout,[...value].map(c=>c.codePointAt(0)+',').join(''));
});
