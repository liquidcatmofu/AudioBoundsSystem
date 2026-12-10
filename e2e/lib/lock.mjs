import {open,stat,unlink,mkdir} from 'node:fs/promises';
import {dirname} from 'node:path';

export async function withRunLock(path,body,{signal,openFile=open}={}) {
  await mkdir(dirname(path),{recursive:true});signal?.throwIfAborted();
  let handle;
  try{handle=await openFile(path,'wx');}
  catch(error){if(error.code==='EEXIST')throw Error(`Another E2E run owns ${path}; inspect its owner before removing a stale lock`);throw error;}
  try {
    await handle.writeFile(JSON.stringify({pid:process.pid,at:new Date().toISOString()}));
    signal?.throwIfAborted();return await body();
  }finally{
    let identity;
    try{identity=await handle.stat({bigint:true});}finally{await handle.close();}
    try {
      const current=await stat(path,{bigint:true});
      if(current.dev!==identity.dev||current.ino!==identity.ino)throw Error('Run lock was replaced; refusing to unlink another owner');
      await unlink(path);
    }catch(error){if(error.code!=='ENOENT')throw error;}
  }
}
