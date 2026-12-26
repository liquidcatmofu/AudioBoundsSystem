import {readdir,mkdir,copyFile,stat} from 'node:fs/promises';
import {join,extname,relative} from 'node:path';
import {stateRoot,root,writeJson} from './lib/util.mjs';
const out=join(stateRoot,'evidence'),types=new Set(['.json','.jsonl','.log','.jfr','.txt','.png','.properties','.args','.utf8','.xml']);
let copied=0,bytes=0;const skipped=[];
async function walk(dir){
  let entries;try{entries=await readdir(dir,{withFileTypes:true});}catch(e){if(e.code==='ENOENT')return;throw e;}
  for(const entry of entries){
    if(entry.isSymbolicLink())continue;
    const source=join(dir,entry.name),rel=relative(stateRoot,source);
    if(entry.isDirectory()){
      if(['evidence','downloads','distribution','gradle-abs','gradle-mctest','libraries','versions','assets','natives','mods','region','entities','poi','s','source','build','.git'].includes(entry.name))continue;
      await walk(source);
    }else if(types.has(extname(entry.name))||entry.name.startsWith('hs_err')||entry.name==='acoustic-excerpt.wav'){
      const size=(await stat(source)).size;
      if(entry.name==='acoustic-excerpt.wav'&&size>57644){skipped.push({rel,size});continue;}
      if(size>64*1024*1024||bytes+size>512*1024*1024){skipped.push({rel,size});continue;}
      const target=join(out,rel);await mkdir(join(target,'..'),{recursive:true});await copyFile(source,target);copied++;bytes+=size;
    }
  }
}
await mkdir(out,{recursive:true});
for(const dir of ['ci','verification','runs','smoke'])await walk(join(stateRoot,dir));
// Preserve cold tool-build resource traces without including source/build trees.
await walk(join(stateRoot,'cache/b'));
for(const kind of ['mctest','distribution']) {
  const dir=join(stateRoot,'cache',kind);let entries=[];try{entries=await readdir(dir,{withFileTypes:true});}catch(e){if(e.code!=='ENOENT')throw e;}
  for(const entry of entries.filter(x=>x.isDirectory()))for(const name of ['manifest.json','LICENSE','verification-metadata.xml']) {
    const source=join(dir,entry.name,name);try{const size=(await stat(source)).size;if(bytes+size>512*1024*1024){skipped.push({rel:relative(stateRoot,source),size});continue;}const target=join(out,'cache',kind,entry.name,name);await mkdir(join(target,'..'),{recursive:true});await copyFile(source,target);copied++;bytes+=size;}catch(e){if(e.code!=='ENOENT')throw e;}
  }
}
for(const module of ['authorization-api','authorization-core','common','tts-addon','forge','fabric','tts-addon-forge','tts-addon-fabric','permissions-addon','permissions-addon-forge','permissions-addon-fabric']) {
  const dir=join(root,module,'build/test-results/test');let entries=[];try{entries=await readdir(dir,{withFileTypes:true});}catch(e){if(e.code!=='ENOENT')throw e;}
  for(const entry of entries.filter(x=>x.isFile()&&x.name.startsWith('TEST-')&&x.name.endsWith('.xml'))) {
    const source=join(dir,entry.name),size=(await stat(source)).size;
    if(size>64*1024*1024||bytes+size>512*1024*1024){skipped.push({rel:`unit-tests/${module}/${entry.name}`,size});continue;}
    const target=join(out,'unit-tests',module,entry.name);await mkdir(join(target,'..'),{recursive:true});await copyFile(source,target);copied++;bytes+=size;
  }
}
try{const source=join(stateRoot,'distribution-artifacts.json');await copyFile(source,join(out,'distribution-artifacts.json'));copied++;bytes+=(await stat(source)).size;}catch(e){if(e.code!=='ENOENT')throw e;}
await writeJson(join(out,'collection.json'),{copied,bytes,skipped});
console.log(JSON.stringify({out,copied,bytes,skipped:skipped.length}));
