import {readFile,readdir,realpath,rm,stat} from 'node:fs/promises';
import {join,relative,basename} from 'node:path';
import {root,hash,fileHash,inside} from './util.mjs';
import {watch} from 'node:fs';
import {dirname,resolve} from 'node:path';

export async function inputDigest(base=root) {
  async function walk(dir) {
    let entries;try{entries=await readdir(dir,{withFileTypes:true});}catch(error){if(error.code==='ENOENT')return [];throw error;}
    return (await Promise.all(entries.map(e=>{if(e.isSymbolicLink())throw Error(`Input symlink is not reproducible: ${dir}/${e.name}`);return e.isDirectory()?walk(join(dir,e.name)):[join(dir,e.name)];}))).flat();
  }
  const names=['build.gradle','build.gradle.kts','settings.gradle','settings.gradle.kts','gradle.properties','gradle.lockfile','gradlew','gradlew.bat'];
  const paths=[...await walk(join(base,'e2e')),...await walk(join(base,'gradle')),...await walk(join(base,'licenses')),...await walk(join(base,'buildSrc')),...await walk(join(base,'build-logic'))];
  const addConfigs=async dir=>{for(const name of names){const path=join(dir,name);try{await readFile(path);paths.push(path);}catch(error){if(error.code!=='ENOENT')throw error;}}};
  await addConfigs(base);
  for(const entry of await readdir(base,{withFileTypes:true}))if(entry.isDirectory()&&!entry.name.startsWith('.')&&!['e2e','build','out','gradle','buildSrc','build-logic','node_modules'].includes(entry.name)) {
    const dir=join(base,entry.name);await addConfigs(dir);paths.push(...await walk(join(dir,'src')),...await walk(join(dir,'gradle')));
  }
  const files=await Promise.all([...new Set(paths)].sort().map(async path=>({path:relative(base,path).replaceAll('\\','/'),sha256:await fileHash(path)})));
  return {sha256:hash(JSON.stringify(files)),files};
}

export function monitorInputs(inputs,base=root) {
  const changed=new Set(),errors=[],watchers=[],pending=new Map();let closed=false,fullCheck;
  const files=new Map(inputs.files.map(f=>[resolve(base,f.path),f.sha256]));
  const directories=new Set();
  for(const file of files.keys())for(let dir=dirname(file);;dir=dirname(dir)){directories.add(dir);if(dir===resolve(base))break;}
  function verify(path) {
    if(closed||pending.has(path))return;
    const check=(async()=>{
      try {
        const info=await stat(path);
        // Windows/DrvFS can notify on directory atime or attributes while Gradle
        // only reads inputs. Such an event is not a content mutation.
        if(info.isDirectory()&&directories.has(path))return;
        const different=files.has(path)?(await fileHash(path))!==files.get(path):await(fullCheck??=(inputDigest(base).then(next=>next.sha256!==inputs.sha256).finally(()=>{fullCheck=null;})));
        if(different&&!closed)changed.add(relative(base,path).replaceAll('\\','/'));
      }catch(error){if(!closed){if(error.code==='ENOENT')changed.add(relative(base,path));else errors.push(error.message);}}
    })().finally(()=>pending.delete(path));pending.set(path,check);
  }
  try {for(const dir of directories) {
    const watcher=watch(dir,(event,name)=>{
      if(!name){verify(dir);return;}
      const path=resolve(dir,String(name)),rel=relative(base,path).replaceAll('\\','/');
      if(files.has(path)||directories.has(path)||rel.startsWith('e2e/')||rel.startsWith('gradle/')||rel.includes('/src/'))verify(path);
    });
    watcher.unref();watcher.on('error',error=>errors.push(error.message));watchers.push(watcher);
  }}catch(error){for(const watcher of watchers)watcher.close();throw error;}
  return {changed,errors,async flush(){await Promise.all([...pending.values()]);},close(){closed=true;for(const watcher of watchers)watcher.close();}};
}

// Delete only completed, marked, drained runs created by this runner. Unknown or
// interrupted directories are preserved for diagnosis, never guessed to be disposable.
export async function pruneRuns(base,current,keep=5) {
  const baseReal=await realpath(base);const eligible=[];
  for(const entry of await readdir(base,{withFileTypes:true})) {
    if(!entry.isDirectory()||entry.isSymbolicLink()||entry.name===basename(current))continue;
    const dir=join(base,entry.name);
    try {
      const marker=JSON.parse(await readFile(join(dir,'run.json'),'utf8'));
      const result=JSON.parse(await readFile(join(dir,'result.json'),'utf8'));
      if(marker.kind!=='abs-e2e'||marker.schema!==1||marker.id!==entry.name||!Number.isFinite(result.finished))continue;
      const drained=result.preparedOnly||(Array.isArray(result.cleanup?.remaining)&&result.cleanup.remaining.length===0);
      if(drained)eligible.push({dir,finished:result.finished,ok:result.ok===true});
    } catch(error) {if(error.code!=='ENOENT'&&!(error instanceof SyntaxError))throw error;}
  }
  for(const ok of [true,false]) {
    const group=eligible.filter(r=>r.ok===ok).sort((a,b)=>b.finished-a.finished);
    for(const run of group.slice(keep)) {
      const target=inside(baseReal,await realpath(run.dir));
      await rm(target,{recursive:true,force:true});
    }
  }
}
