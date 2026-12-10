import {appendFileSync} from 'node:fs';
import {readFile} from 'node:fs/promises';
import {processSnapshot} from './lib/process.mjs';
const file=process.argv[2];if(!file)throw Error('Output path required');
let stopped=false;for(const signal of ['SIGINT','SIGTERM'])process.on(signal,()=>{stopped=true;});
while(!stopped){
  const memory=Object.fromEntries((await readFile('/proc/meminfo','utf8')).trim().split('\n').map(x=>[x.split(':')[0],Number(x.match(/\d+/)?.[0])*1024]));
  const rows=await processSnapshot();appendFileSync(file,JSON.stringify({at:Date.now(),memory,processes:rows.map(({pid,ppid,rss,cpuMs})=>({pid,ppid,rss,cpuMs}))})+'\n');
  await new Promise(r=>setTimeout(r,2000));
}
