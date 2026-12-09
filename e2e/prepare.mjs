import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {readFile,writeFile,mkdir,rename,copyFile,open,unlink,stat,realpath,rm} from 'node:fs/promises';
import {resolve,join,basename} from 'node:path';
import {fileURLToPath} from 'node:url';
import {appendFileSync} from 'node:fs';
import {root,stateRoot,hash,fileHash,json,writeJson,inside,javaEnvironment,requireNode} from './lib/util.mjs';
import {command} from './lib/process.mjs';
import {installInterrupts} from './lib/lifecycle.mjs';
const exec=promisify(execFile);
const windows=process.platform==='win32';
export const javaBin=(home,name='java')=>join(home,'bin',name+(windows?'.exe':''));
export async function jdk(home,major) {
  if(!home)throw Error(`Set ${major===21?'MCTEST_JAVA21_HOME':'ABS_JAVA17_HOME'} to a JDK ${major} installation`);
  const {stdout,stderr}=await exec(javaBin(home),['-Xms16M','-Xmx64M','-version'],{windowsHide:true,timeout:10000,env:javaEnvironment(home)});
  const version=(stdout+stderr).trim();
  if(Number(version.match(/version "(\d+)/)?.[1])!==major)throw Error(`Expected JDK ${major}: ${version}`);
  // jar and jcmd are required as well as java: a JRE is insufficient.
  await exec(javaBin(home,'jar'),['--version'],{windowsHide:true,timeout:10000});
  return {major,version};
}
export async function verifyArtifactCache(dir,expectedKey) {
  const manifest=await json(join(dir,'manifest.json'));
  if(!manifest.conditions||manifest.key!==expectedKey||hash(JSON.stringify(manifest.conditions))!==expectedKey)throw Error('MCTest cache provenance key mismatch');
  for(const [name,digest] of Object.entries(manifest.files)) {
    if(await fileHash(inside(dir,join(dir,name)))!==digest)throw Error(`MCTest cache integrity failure: ${name}`);
  }
  if(!manifest.files['mctest.jar']||!manifest.files['LICENSE'])throw Error('Incomplete MCTest cache manifest');
  return manifest;
}
async function fetchArchive(url,path,expected,signal) {
  const response=await fetch(url,{headers:{'User-Agent':'AudioBoundsSystem-E2E'},signal:AbortSignal.any([AbortSignal.timeout(60000),...(signal?[signal]:[])])});
  if(!response.ok)throw Error(`Source download failed: HTTP ${response.status} ${url}`);
  const bytes=Buffer.from(await response.arrayBuffer());
  if(bytes.length>20*1024*1024||hash(bytes)!==expected)throw Error('MCTest source archive checksum/size mismatch');
  await writeFile(path,bytes);
}
export async function wrapper(home,jar,properties,targetDir) {
  await mkdir(targetDir,{recursive:true});
  await copyFile(jar,join(targetDir,'gradle-wrapper.jar'));
  await writeFile(join(targetDir,'gradle-wrapper.properties'),properties);
  return [javaBin(home),['-cp',join(targetDir,'gradle-wrapper.jar'),'org.gradle.wrapper.GradleWrapperMain']];
}
export async function prepareTool(loader,{cacheRoot=join(stateRoot,'cache'),java17=process.env.ABS_JAVA17_HOME??process.env.JAVA_HOME,java21=process.env.MCTEST_JAVA21_HOME,signal,onSample}={}) {
  requireNode();if(!['forge','fabric'].includes(loader))throw Error('loader must be forge or fabric');
  const lock=await json(join(root,'e2e/mctest.lock.json'));
  const buildJdk=await jdk(java21,21);const runtimeJdk=await jdk(java17,17);
  const conditions={...lock,loader,buildJdk,runtimeJdk,os:process.platform,arch:process.arch,initSha256:await fileHash(join(root,'e2e/gradle/mctest.init.gradle'))};
  const key=hash(JSON.stringify(conditions));const dir=join(cacheRoot,'mctest',key);
  let exists=false;try{await stat(dir);exists=true;}catch(error){if(error.code!=='ENOENT')throw error;}
  if(exists){const manifest=await verifyArtifactCache(dir,key);return {dir,key,manifest,cacheHit:true};}
  await mkdir(join(cacheRoot,'mctest'),{recursive:true});
  const lockFile=`${dir}.lock`;let handle;
  try{handle=await open(lockFile,'wx');await handle.writeFile(JSON.stringify({pid:process.pid,at:new Date().toISOString()}));}
  catch(error){if(error.code==='EEXIST')throw Error(`MCTest build already locked: ${lockFile}; inspect the recorded owner before removing a stale lock`);throw error;}
  // NeoForm invokes native Windows processes whose working directories still hit
  // MAX_PATH. Keep working paths short; the artifact key itself remains full SHA-256.
  const work=inside(cacheRoot,join(cacheRoot,'b',`${key.slice(0,10)}-${Date.now().toString(36)}`));
  await mkdir(work,{recursive:true});
  try {
    const archive=join(work,'source.zip');await fetchArchive(lock.archive,archive,lock.archiveSha256,signal);
    const list=(await exec(javaBin(java17,'jar'),['tf',archive],{windowsHide:true,timeout:10000,maxBuffer:4*1024*1024})).stdout.trim().split(/\r?\n/);
    if(list.some(p=>p.startsWith('/')||p.includes('\\')||p.split('/').includes('..')||p.includes(':')))throw Error('Unsafe source ZIP path');
    const folder=list[0].split('/')[0];if(!folder.startsWith('CoolerProYT-MC-Test-'))throw Error('Unexpected upstream source directory');
    await exec(javaBin(java17,'jar'),['xf',archive],{cwd:work,windowsHide:true,timeout:30000});
    const source=join(work,'s');await rename(join(work,folder),source);
    if(await fileHash(join(source,'LICENSE'))!==lock.licenseSha256)throw Error('Upstream license checksum mismatch');
    const original=await readFile(join(source,'gradle/wrapper/gradle-wrapper.properties'),'utf8');
    if(!original.includes(`gradle-${lock.gradle}-bin.zip`))throw Error('Upstream wrapper version changed');
    const [exe,args]=await wrapper(java21,join(source,'gradle/wrapper/gradle-wrapper.jar'),original+`\ndistributionSha256Sum=${lock.gradleSha256}\n`,join(work,'wrapper'));
    const tasks=loader==='forge'?[':forge:jar',':forge:reobfJar']:[':fabric:remapJar'];
    await command(exe,[...args,'-p',source,...tasks,'--no-daemon','--console=plain',`--max-workers=${lock.gradleWorkers}`,`-Dorg.gradle.parallel=${lock.parallel}`,`-Dorg.gradle.jvmargs=${lock.buildJvmArgs.join(' ')}`,'-Porg.gradle.java.installations.auto-download=false',`-Porg.gradle.java.installations.auto-detect=${lock.toolchainAutoDetect}`,`-Porg.gradle.java.installations.paths=${java17},${java21}`,`-Pforge_version=${lock.forge}`,'-I',join(root,'e2e/gradle/mctest.init.gradle'),'--gradle-user-home',join(cacheRoot,'gradle-mctest'),'--write-verification-metadata','sha256'],{cwd:source,env:javaEnvironment(java21),timeoutMs:20*60*1000,signal,log:join(work,'build.log'),label:`mctest-build-${loader}`,onSample:sample=>{appendFileSync(join(work,'resources.jsonl'),JSON.stringify(sample)+'\n');onSample?.(sample);}});
    const prefix=`mctest-${loader}-1.20.1-${lock.version}`;
    const jar=join(source,loader,loader==='fabric'?`build/devlibs/${prefix}-dev.jar`:`build/libs/${prefix}.jar`);
    const staging=join(work,'artifact');await mkdir(staging);
    await copyFile(jar,join(staging,'mctest.jar'));
    await copyFile(join(source,loader,`build/libs/${prefix}.jar`),join(staging,'distribution.jar'));
    await copyFile(join(source,'LICENSE'),join(staging,'LICENSE'));
    await copyFile(join(source,'gradle/verification-metadata.xml'),join(staging,'verification-metadata.xml'));
    const files={};for(const f of ['mctest.jar','distribution.jar','LICENSE','verification-metadata.xml'])files[f]=await fileHash(join(staging,f));
    await writeJson(join(staging,'manifest.json'),{key,conditions,files,builtAt:new Date().toISOString(),namespace:loader==='fabric'?'named':'srg',log:join(work,'build.log')});
    await rename(staging,dir);
    // Preserve receipts and logs, but not another giant successful source/build tree.
    // realpath + inside is required before a recursive removal on either OS.
    await rm(inside(await realpath(work),await realpath(source)),{recursive:true,force:true});
    return {dir,key,manifest:await verifyArtifactCache(dir,key),cacheHit:false};
  } finally {await handle.close();await unlink(lockFile);}
}

export async function prepareAbs(loader,tool,session,{java17=process.env.ABS_JAVA17_HOME??process.env.JAVA_HOME,cacheRoot=join(stateRoot,'cache'),signal,rawServer=false,serverHeap=1024,clientHeap=1536,onSample}={}) {
  await jdk(java17,17);
  for(const value of [serverHeap,clientHeap])if(!Number.isInteger(value)||value<128||value>1536)throw Error('Heap must be an integer from 128 to 1536 MiB; larger budgets require approval');
  const properties=await readFile(join(root,'gradle/wrapper/gradle-wrapper.properties'),'utf8');
  if(!properties.includes('gradle-8.8-bin.zip'))throw Error('ABS Gradle baseline changed; review E2E launch recipe');
  const [exe,args]=await wrapper(java17,join(root,'gradle/wrapper/gradle-wrapper.jar'),properties+'\ndistributionSha256Sum=a4b4158601f8636cdeeab09bd76afb640030bb5b144aafe261a5e8af027dc612\n',join(cacheRoot,'abs-wrapper'));
  await mkdir(session,{recursive:true});
  await command(exe,[...args,'-p',root,`:${loader}:exportE2eLaunch`,'--no-daemon','--console=plain','--stacktrace','--max-workers=2','-Dorg.gradle.parallel=false','-Dorg.gradle.jvmargs=-Xms128M -Xmx1024M',`-Pe2eLoader=${loader}`,`-Pe2eSession=${session}`,`-Pe2eMCTestJar=${join(tool.dir,'mctest.jar')}`,`-Pe2eRawServer=${rawServer}`,`-Pe2eServerHeap=${serverHeap}`,`-Pe2eClientHeap=${clientHeap}`,'-Porg.gradle.java.installations.auto-download=false','-Porg.gradle.java.installations.auto-detect=false',`-Porg.gradle.java.installations.paths=${java17}`,'-I',join(root,'e2e/gradle/prepare.init.gradle'),'--gradle-user-home',join(cacheRoot,'gradle-abs')],{cwd:root,env:javaEnvironment(java17),log:join(session,'preparation.log'),label:'abs-gradle-prepare',signal,timeoutMs:20*60*1000,onSample:s=>{appendFileSync(join(session,'preparation-resources.jsonl'),JSON.stringify(s)+'\n');onSample?.(s);}});
  const launch=await json(join(session,'launch.json'));
  return {launch,runtimeJdk:await jdk(java17,17)};
}

if(process.argv[1]&&resolve(process.argv[1])===fileURLToPath(import.meta.url)) {
  const index=process.argv.indexOf('--loader');
  const interrupts=installInterrupts();
  try{const result=await prepareTool(process.argv[index+1],{signal:interrupts.signal});console.log(JSON.stringify(result,null,2));}
  catch(error){console.error(error);process.exitCode=interrupts.exitCode||1;}
  finally{interrupts.dispose();}
}
