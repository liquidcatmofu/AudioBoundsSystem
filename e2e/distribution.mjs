import {createHash,randomUUID} from 'node:crypto';
import {mkdir,readFile,writeFile,readdir,copyFile,rename,stat,link,unlink} from 'node:fs/promises';
import {join,dirname,delimiter,basename} from 'node:path';
import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {root,stateRoot,hash,fileHash,json,writeJson,inside,javaEnvironment} from './lib/util.mjs';
import {jdk,javaBin,wrapper} from './prepare.mjs';
import {command} from './lib/process.mjs';
const exec=promisify(execFile);
const platform=process.platform==='win32'?'windows':'linux';

export function allowed(rules,os=platform,arch=process.arch) {
  if(!rules)return true;let result=false;
  for(const rule of rules) {
    const match=(!rule.os?.name||rule.os.name===os)&&(!rule.os?.arch||new RegExp(rule.os.arch).test(arch==='x64'?'x86_64':arch))&&!rule.features;
    if(match)result=rule.action==='allow';
  }
  return result;
}
export function mavenPath(name) {
  const [group,artifact,version,classifier]=name.split(':');
  if(!group||!artifact||!version||!group.split('.').every(x=>/^[\w-]+$/.test(x))||/[\\/]|\.\./.test(artifact+version+(classifier??'')))throw Error(`Invalid Maven coordinate ${name}`);
  return `${group.replaceAll('.','/')}/${artifact}/${version}/${artifact}-${version}${classifier?'-'+classifier:''}.jar`;
}
export async function download(path,{url,sha256,sha1},signal,blobRoot=join(stateRoot,'cache/downloads')) {
  if(!url.startsWith('https://'))throw Error('HTTPS artifact source required');
  const algorithm=sha256?'sha256':'sha1',expected=sha256??sha1;
  if(!expected)throw Error(`Missing checksum for ${url}`);
  try {const bytes=await readFile(path);if(createHash(algorithm).update(bytes).digest('hex')!==expected)throw Error(`Corrupt cached artifact: ${path}`);return path;}
  catch(error){if(error.code!=='ENOENT')throw error;}
  const blob=join(blobRoot,`${algorithm}-${expected}`);let bytes;
  try {bytes=await readFile(blob);}catch(error){if(error.code!=='ENOENT')throw error;}
  if(!bytes) {
    const response=await fetch(url,{signal:AbortSignal.any([AbortSignal.timeout(120000),...(signal?[signal]:[])])});
    if(!response.ok)throw Error(`Download ${response.status}: ${url}`);
    bytes=Buffer.from(await response.arrayBuffer());
  }
  if(createHash(algorithm).update(bytes).digest('hex')!==expected)throw Error(`Checksum mismatch: ${url}`);
  const publish=async target=>{
    await mkdir(dirname(target),{recursive:true});const temp=target+`.${randomUUID()}.tmp`;await writeFile(temp,bytes);
    try{await link(temp,target);}catch(error){
      if(error.code!=='EEXIST')throw error;
      if(createHash(algorithm).update(await readFile(target)).digest('hex')!==expected)throw Error(`Corrupt concurrent cache artifact: ${target}`);
    }finally{await unlink(temp);}
  };
  await publish(blob);await publish(path);return path;
}
async function files(dir) {
  return (await Promise.all((await readdir(dir,{withFileTypes:true})).map(e=>{if(e.isSymbolicLink())throw Error(`Runtime cache symlink: ${dir}/${e.name}`);return e.isDirectory()?files(join(dir,e.name)):[join(dir,e.name)];}))).flat();
}
export async function buildArtifacts({signal,onSample,log=join(stateRoot,'distribution-build.log')}={}) {
  const java=process.env.ABS_JAVA17_HOME??process.env.JAVA_HOME;await jdk(java,17);
  const cache=join(stateRoot,'cache');const receipt=join(stateRoot,'distribution-artifacts.json');
  const [exe,args]=await wrapper(java,join(root,'gradle/wrapper/gradle-wrapper.jar'),await readFile(join(root,'gradle/wrapper/gradle-wrapper.properties'),'utf8')+'\ndistributionSha256Sum=a4b4158601f8636cdeeab09bd76afb640030bb5b144aafe261a5e8af027dc612\n',join(cache,'abs-wrapper'));
  await command(exe,[...args,'-p',root,'exportDistributionArtifacts','--no-daemon','--console=plain','--max-workers=2','-Dorg.gradle.parallel=false','-Dorg.gradle.jvmargs=-Xms128M -Xmx1024M','-I',join(root,'e2e/gradle/artifacts.init.gradle'),`-PdistributionReceipt=${receipt}`,'--gradle-user-home',join(cache,'gradle-abs')],{cwd:root,env:javaEnvironment(java),signal,onSample,timeoutMs:1200000,log,label:'distribution-build'});
  const paths=await json(receipt),artifacts={};
  for(const [name,path] of Object.entries(paths)) {
    if(!path.endsWith('.jar')||/-(?:dev|sources|shadow)\.jar$/.test(path))throw Error(`Not a distribution artifact: ${path}`);
    const list=(await exec(javaBin(java,'jar'),['tf',path],{timeout:10000,maxBuffer:8*1024*1024,windowsHide:true})).stdout;
    if(/abs\/e2e\/|com\/coolerpromc\/mctest\/|ForgeDevelopmentLauncher\.class|mctest[^\r\n]*\.jar/i.test(list))throw Error(`Test code in ${path}`);
    artifacts[name]={path,sha256:await fileHash(path)};
  }
  await writeJson(receipt,artifacts);return artifacts;
}

/** Official installers in a disposable directory; never a Loom launch classpath. */
export async function prepareDistribution(loader,{signal,onSample}={}) {
  const lock=await json(join(root,'e2e/distribution.lock.json')),java=process.env.ABS_JAVA17_HOME??process.env.JAVA_HOME;
  const runtimeJdk=await jdk(java,17),conditions={lock,loader,platform:process.platform,arch:process.arch,runtimeJdk,nativeDirectoryPolicy:'immutable-seed-v1',cacheRoot:join(stateRoot,'cache/distribution'),recipe:await fileHash(new URL(import.meta.url))};
  const key=hash(JSON.stringify(conditions)),cache=join(stateRoot,'cache/distribution'),dir=join(cache,key);
  try {
    const manifest=await json(join(dir,'manifest.json'));
    if(manifest.key!==key||hash(JSON.stringify(manifest.conditions))!==key)throw Error('Distribution cache provenance mismatch');
    for(const [file,digest] of Object.entries(manifest.files))if(await fileHash(inside(dir,join(dir,file)))!==digest)throw Error(`Distribution cache corrupt: ${file}`);
    for(const path of await files(dir)) {
      const file=path.slice(dir.length+1).replaceAll('\\','/');
      if(file!=='manifest.json'&&!file.endsWith('.log')&&!Object.hasOwn(manifest.files,file))throw Error(`Unrecorded file in distribution cache: ${file}`);
    }
    return {dir,key,manifest,cacheHit:true,runtimeJdk};
  } catch(error){if(error.code!=='ENOENT')throw error;}
  await mkdir(dir,{recursive:true});
  const installer=await download(join(cache,`${loader}-installer.jar`),lock.installers[loader],signal);
  const client=join(dir,'client'),server=join(dir,'server');await mkdir(client,{recursive:true});await mkdir(server,{recursive:true});
  const vanillaFile=await download(join(client,'versions/1.20.1/1.20.1.json'),lock.minecraftMetadata,signal),vanilla=await json(vanillaFile);
  await download(join(client,'versions/1.20.1/1.20.1.jar'),vanilla.downloads.client,signal);
  await writeJson(join(client,'launcher_profiles.json'),{profiles:{}});
  const install=async(args,cwd,label)=>command(javaBin(java),['-Xms128M','-Xmx1024M','-jar',installer,...args],{cwd,env:javaEnvironment(java),signal,timeoutMs:1200000,log:join(dir,label+'.log'),label,onSample});
  if(loader==='forge') {
    await install(['--installServer',server],server,'forge-server-install');
    await install(['--installClient',client],client,'forge-client-install');
  } else {
    await install(['server','-dir',server,'-mcversion',lock.minecraft,'-loader',lock.fabricLoader,'-downloadMinecraft'],server,'fabric-server-install');
    await install(['client','-dir',client,'-mcversion',lock.minecraft,'-loader',lock.fabricLoader,'-noprofile'],client,'fabric-client-install');
  }
  const versionDirs=await readdir(join(client,'versions'));
  const profileId=versionDirs.find(x=>x!=='1.20.1');if(!profileId)throw Error('Installer did not produce a client profile');
  const profile=await json(join(client,'versions',profileId,profileId+'.json'));
  const libraries=new Map();for(const lib of [...vanilla.libraries,...profile.libraries]){const parts=lib.name.split(':');libraries.set([parts[0],parts[1],parts[3]??''].join(':'),lib);}
  // Forge's official profile excludes ${version_name}.jar from its module scan.
  // Give the inherited vanilla bytes that launch-version filename, as a launcher
  // does, rather than exposing an unintended second automatic Minecraft module.
  const vanillaJar=join(client,'versions/1.20.1/1.20.1.jar'),mainJar=loader==='forge'?join(client,'versions',profileId,profileId+'.jar'):vanillaJar;
  if(mainJar!==vanillaJar)await copyFile(vanillaJar,mainJar);
  const classpath=[mainJar],natives=join(client,'natives');await mkdir(natives,{recursive:true});
  for(const lib of libraries.values()) {
    if(!allowed(lib.rules))continue;
    const artifact=lib.downloads?.artifact,relative=artifact?.path??mavenPath(lib.name),path=inside(client,join(client,'libraries',relative));
    if(artifact)await download(path,artifact,signal);
    else {
      // Installer-provided Forge libraries are checked by its signed/checksummed recipe.
      try{await stat(path);}catch(error){if(error.code!=='ENOENT')throw error;
        const url=(lib.url??'https://libraries.minecraft.net/')+relative;
        const response=await fetch(url+'.sha1',{signal});if(!response.ok)throw Error(`No checksum for library ${url}`);
        await download(path,{url,sha1:(await response.text()).trim().split(/\s/)[0]},signal);
      }
    }
    classpath.push(path);
    const classifier=lib.natives?.[platform]?.replace('${arch}','64'),native=lib.downloads?.classifiers?.[classifier];
    if(native) {
      const jar=await download(inside(client,join(client,'libraries',native.path)),native,signal);
      const entries=(await exec(javaBin(java,'jar'),['tf',jar],{windowsHide:true,timeout:10000})).stdout.split(/\r?\n/);
      const selected=entries.filter(x=>/\.(so|dll)$/.test(x));
      for(const entry of selected)inside(natives,join(natives,entry));
      if(selected.length)await exec(javaBin(java,'jar'),['xf',jar,...selected],{cwd:natives,windowsHide:true,timeout:10000});
    }
  }
  // Modern LWJGL natives are ordinary platform-classified libraries.
  for(const path of classpath.filter(x=>/natives-(windows|linux)/.test(x))) {
    const entries=(await exec(javaBin(java,'jar'),['tf',path],{windowsHide:true,timeout:10000})).stdout.split(/\r?\n/).filter(x=>/\.(so|dll)$/.test(x));
    for(const entry of entries)inside(natives,join(natives,entry));
    if(entries.length)await exec(javaBin(java,'jar'),['xf',path,...entries],{cwd:natives,windowsHide:true,timeout:10000});
  }
  const assetIndex=await download(join(client,'assets/indexes',vanilla.assetIndex.id+'.json'),vanilla.assetIndex,signal),objects=[...new Map(Object.values((await json(assetIndex)).objects).map(asset=>[asset.hash,asset])).values()];
  // Bounded network concurrency; assets are immutable, checksummed by Mojang.
  let next=0,assetFailure;
  await Promise.allSettled(Array.from({length:8},async()=>{try{while(!assetFailure&&next<objects.length){const asset=objects[next++],prefix=asset.hash.slice(0,2);await download(join(client,'assets/objects',prefix,asset.hash),{url:`https://resources.download.minecraft.net/${prefix}/${asset.hash}`,sha1:asset.hash},signal);}}catch(error){assetFailure??=error;}}));
  if(assetFailure)throw assetFailure;
  for(const [name,definition] of Object.entries(lock.mods))if(name===`architectury${loader==='forge'?'Forge':'Fabric'}`||(loader==='fabric'&&name==='fabricApi'))await download(join(dir,'mods',basename(new URL(definition.url).pathname)),definition,signal);
  const launches={client:{main:profile.mainClass,jvm:[...(profile.arguments?.jvm??[]).filter(x=>typeof x==='string')],args:[...vanilla.arguments.game,...(profile.arguments?.game??[])].filter(x=>typeof x==='string'),classpath,natives,assets:join(client,'assets'),assetIndex:vanilla.assetIndex.id,version:profileId},server:loader==='forge'?{argfile:join(server,`libraries/net/minecraftforge/forge/${lock.forge}/${process.platform==='win32'?'win':'unix'}_args.txt`)}:{jar:join(server,'fabric-server-launch.jar')}};
  await writeJson(join(dir,'launch.json'),launches);
  const digests={};for(const file of await files(dir))if(!file.endsWith('.log'))digests[file.slice(dir.length+1).replaceAll('\\','/')]=await fileHash(file);
  const manifest={key,conditions,files:digests,builtAt:new Date().toISOString()};await writeJson(join(dir,'manifest.json'),manifest);
  return {dir,key,manifest,cacheHit:false,runtimeJdk};
}
