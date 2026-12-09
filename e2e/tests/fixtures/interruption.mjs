import {writeFile} from 'node:fs/promises';
import {join} from 'node:path';
import {ProcessScope} from '../../lib/process.mjs';
import {executeSession,installInterrupts} from '../../lib/lifecycle.mjs';
import {delay} from '../../lib/util.mjs';
const signals=installInterrupts();const scope=new ProcessScope();let child;
process.stdin.on('data',()=>process.emit('SIGINT'));
const result=await executeSession({scope,signal:signals.signal,cleanupMs:3000,
  body:async()=>{child=await scope.start(process.execPath,[join(import.meta.dirname,'process.mjs'),'idle']);await writeFile(process.argv[2],JSON.stringify({child:child.pid}));await delay(30000,signals.signal);},
  stop:async()=>child?.child.stdin.write('stop\n')});
await writeFile(process.argv[3],JSON.stringify(result));signals.dispose();process.stdin.destroy();process.exitCode=signals.exitCode||(result.ok?0:1);
