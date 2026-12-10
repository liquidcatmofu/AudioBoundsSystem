import {writeFile} from 'node:fs/promises';
import {join} from 'node:path';
import {withRunLock} from '../../lib/lock.mjs';
import {installInterrupts,executeSession} from '../../lib/lifecycle.mjs';
import {ProcessScope} from '../../lib/process.mjs';
import {delay} from '../../lib/util.mjs';
const dir=process.argv[2],signals=installInterrupts();let result;
try{await withRunLock(join(dir,'run.lock'),async()=>{
  const scope=new ProcessScope();let child;
  result=await executeSession({scope,signal:signals.signal,body:async()=>{
    child=await scope.start(process.execPath,[join(import.meta.dirname,'process.mjs'),'idle']);
    await writeFile(join(dir,'ready.json'),JSON.stringify({child:child.pid}));await delay(30000,signals.signal);
  },stop:async()=>child?.child.stdin.write('stop\n')});
},{signal:signals.signal});}finally{await writeFile(join(dir,'result.json'),JSON.stringify(result));signals.dispose();process.exitCode=signals.exitCode||1;}
