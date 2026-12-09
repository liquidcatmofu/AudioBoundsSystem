import {readFile,readdir,realpath,rm} from 'node:fs/promises';
import {join,relative,basename} from 'node:path';
import {root,hash,fileHash,inside} from './util.mjs';

export async function inputDigest() {
  async function walk(dir) {
    const entries=await readdir(dir,{withFileTypes:true});
    return (await Promise.all(entries.map(e=>e.isDirectory()?walk(join(dir,e.name)):[join(dir,e.name)]))).flat();
  }
  const paths=(await walk(join(root,'e2e'))).sort();
  const files=await Promise.all(paths.map(async path=>({path:relative(root,path).replaceAll('\\','/'),sha256:await fileHash(path)})));
  return {sha256:hash(JSON.stringify(files)),files};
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
