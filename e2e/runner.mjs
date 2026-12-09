import {mkdir,writeFile,readFile,readdir,open,unlink} from 'node:fs/promises';
import {appendFileSync} from 'node:fs';
import {resolve,join,dirname} from 'node:path';
import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {randomUUID} from 'node:crypto';
import {createServer} from 'node:net';
import {root,stateRoot,requireNode,writeJson,json,javaArg,javaEnvironment,until,delay} from './lib/util.mjs';
import {ProcessScope} from './lib/process.mjs';
import {RpcClient} from './lib/rpc.mjs';
import {executeSession,installInterrupts,describeError} from './lib/lifecycle.mjs';
import {prepareTool,prepareAbs,javaBin} from './prepare.mjs';
import {minimalScenario} from './scenarios/minimal.mjs';
import {inputDigest,pruneRuns} from './lib/records.mjs';
const exec=promisify(execFile);

function options(argv) {
  const result={loader:'forge',order:'ab',serverHeap:1024,clientHeap:1536};
  const keys={'--loader':'loader','--order':'order','--server-heap':'serverHeap','--client-heap':'clientHeap'};
  for(let i=0;i<argv.length;i++) {
    const key=keys[argv[i]];
    if(key){if(!argv[i+1]||argv[i+1].startsWith('--'))throw Error(`Missing value for ${argv[i]}`);result[key]=argv[++i];}
    else if(['--prepare-only','--server-only','--raw-server'].includes(argv[i]))result[argv[i].slice(2)]=true;
    else throw Error(`Unknown argument: ${argv[i]}`);
  }
  if(!['forge','fabric'].includes(result.loader)||!['ab','ba'].includes(result.order))throw Error('Expected --loader forge|fabric and --order ab|ba');
  result.serverHeap=Number(result.serverHeap);result.clientHeap=Number(result.clientHeap);
  if(result.serverHeap>1024||result.clientHeap>1536)throw Error('Heap budgets exceed approved limits');
  if(result['raw-server']&&!result['server-only'])throw Error('--raw-server requires --server-only (diagnostic run)');
  return result;
}
async function freePort(port) {
  await new Promise((resolve,reject)=>{const server=createServer();server.once('error',()=>reject(Error(`Required loopback port ${port} is busy; refusing to attach to or stop another instance`)));server.listen(port,'127.0.0.1',()=>server.close(resolve));});
}
async function filesBelow(dir) {
  let rows;try{rows=await readdir(dir,{withFileTypes:true});}catch(e){if(e.code==='ENOENT')return [];throw e;}
  return (await Promise.all(rows.map(r=>r.isDirectory()?filesBelow(join(dir,r.name)):[join(dir,r.name)]))).flat();
}
function resourceSummary(samples) {
  const processes=new Map();let peakTotalRss=0;
  for(const sample of samples){peakTotalRss=Math.max(peakTotalRss,sample.totalRss);for(const row of sample.processes){const key=`${row.pid}:${row.born}`,old=processes.get(key)??{pid:row.pid,label:row.label,peakSampledRss:0,osPeakRss:0,cpuMs:0};old.peakSampledRss=Math.max(old.peakSampledRss,row.rss);old.osPeakRss=Math.max(old.osPeakRss,row.peak);old.cpuMs=Math.max(old.cpuMs,row.cpuMs);processes.set(key,old);}}
  return {peakTotalSampledRssIncludingRunner:peakTotalRss,processes:[...processes.values()],sampleCount:samples.length};
}

async function main() {
  requireNode();const args=options(process.argv.slice(2));const signals=installInterrupts();
  await mkdir(stateRoot,{recursive:true});
  const lockPath=join(stateRoot,'run.lock');let lock;
  try{lock=await open(lockPath,'wx');await lock.writeFile(JSON.stringify({pid:process.pid,at:new Date().toISOString()}));}
  catch(e){signals.dispose();if(e.code==='EEXIST')throw Error(`Another E2E run owns ${lockPath}; inspect its owner before removing a stale lock`);throw e;}
  const session=join(stateRoot,'runs',`${Date.now().toString(36)}-${args.loader}-${randomUUID().slice(0,6)}`);await mkdir(session,{recursive:true});
  const started=Date.now();const record=entry=>appendFileSync(join(session,'events.jsonl'),JSON.stringify({at:Date.now(),...entry})+'\n');
  await writeJson(join(session,'run.json'),{kind:'abs-e2e',schema:1,id:session.split(/[\\/]/).at(-1),started});
  const inputs=await inputDigest();
  let tool,prepared,result;const scope=new ProcessScope({onSample:s=>appendFileSync(join(session,'runtime-resources.jsonl'),JSON.stringify(s)+'\n')});
  const clients={};const managed={};
  async function diagnose(rows) {
    for(const row of rows.filter(r=>Object.values(managed).some(m=>m.pid===r.pid))) {
      try{const dump=await exec(javaBin(process.env.ABS_JAVA17_HOME??process.env.JAVA_HOME,'jcmd'),[String(row.pid),'Thread.print'],{windowsHide:true,timeout:10000,maxBuffer:8*1024*1024});await writeFile(join(session,`${row.label}-threads.txt`),dump.stdout);}catch(e){record({diagnosticError:e.message,pid:row.pid});}
      if(args['raw-server'])try{
        const file=join(session,'thread-starts.jfr');
        await exec(javaBin(process.env.ABS_JAVA17_HOME??process.env.JAVA_HOME,'jcmd'),[String(row.pid),'JFR.dump','name=abs-e2e',`filename=${file}`],{windowsHide:true,timeout:10000});
        const printed=await exec(javaBin(process.env.ABS_JAVA17_HOME??process.env.JAVA_HOME,'jfr'),['print','--json','--events','jdk.ThreadStart',file],{windowsHide:true,timeout:15000,maxBuffer:16*1024*1024});
        await writeFile(join(session,'thread-starts.json'),printed.stdout);
      }catch(e){record({threadRecordingError:e.message});}
    }
  }
  try {
    for(const port of [25665,25698,25699,25700])await freePort(port);
    tool=await prepareTool(args.loader,{signal:signals.signal});record({toolCacheHit:tool.cacheHit,key:tool.key});
    console.log(`MCTest ${args.loader}: ${tool.cacheHit?'verified cache hit':'built and verified'} ${tool.key}`);
    prepared=await prepareAbs(args.loader,tool,session,{signal:signals.signal,rawServer:args['raw-server'],serverHeap:args.serverHeap,clientHeap:args.clientHeap});
    // The preparation command has fully exited and its descendants were checked.
    // From here, Node starts Java 17 directly; there is no per-game Gradle process.
    if(args['prepare-only']){result={ok:true,preparedOnly:true,errors:[]};}
    else {
      async function start(side) {
        const launch=prepared.launch[side];await mkdir(launch.cwd,{recursive:true});
        if(side==='server'){
          await writeFile(join(launch.cwd,'eula.txt'),'eula=true\n');
          await writeFile(join(launch.cwd,'server.properties'),await readFile(join(root,'e2e/config/server.properties')));
        } else await writeFile(join(launch.cwd,'options.txt'),await readFile(join(root,'e2e/config/options.txt')));
        const jvm=[...launch.jvm];
        if(args['raw-server']&&side==='server')jvm.push(`-XX:StartFlightRecording=name=abs-e2e,settings=${join(root,'e2e/config/thread-starts.jfc')},filename=${join(session,'thread-starts.jfr')},maxsize=16m`);
        const argfile=join(session,`${side}.args`),utf8=argfile+'.utf8';await writeFile(utf8,[...jvm,launch.main,...launch.args].map(javaArg).join('\n')+'\n');
        const environment={...javaEnvironment(dirname(dirname(launch.java))),...launch.environment};
        const writer=await scope.start(launch.java,['-Xms16M','-Xmx64M','-cp',join(session,'launcher'),'abs.e2e.ArgFileWriter',utf8,argfile],{cwd:launch.cwd,env:environment,log:join(session,`${side}-arg-encoding.log`),label:`args-${side}`});
        await scope.wait(writer,{timeoutMs:10000,signal:signals.signal});writer.expectedComplete=true;
        const process=await scope.start(launch.java,['@'+argfile],{cwd:launch.cwd,env:environment,log:join(session,`${side}.log`),label:side});managed[side]=process;
        const rpc=await until(async()=>{
          scope.assertRunning();
          try {
            const rpc=await RpcClient.connect(launch.port,{signal:signals.signal,timeoutMs:10000,onRecord:r=>record({side,...r})});
            const status=await rpc.call('status');
            if(!status.ready){rpc.close();return false;}
            if(status.pid!==process.pid||resolve(status.gameDir)!==resolve(launch.cwd)){rpc.close();throw Error(`RPC identity mismatch for ${side}; refusing to control unknown game`);}
            clients[side]=rpc;record({milestone:`${side}-ready`,elapsedMs:Date.now()-started,status});
            const flags=await exec(javaBin(globalThis.process.env.ABS_JAVA17_HOME??globalThis.process.env.JAVA_HOME,'jcmd'),[String(process.pid),'VM.flags'],{windowsHide:true,timeout:10000});
            await writeFile(join(session,`${side}-vm-flags.txt`),flags.stdout);
            record({side,observedMaxHeapBytes:Number(flags.stdout.match(/\bMaxHeapSize=(\d+)/)?.[1])});return rpc;
          }catch(e){if(e.kind==='connect')return false;throw e;}
        },{timeoutMs:180000,intervalMs:250,signal:signals.signal,label:`${side} readiness`});
        return rpc;
      }
      result=await executeSession({scope,signal:signals.signal,cleanupMs:30000,diagnose,
        body:async()=>{
          try {
            const server=await start('server');
            if(args['server-only'])return {serverOnly:true,status:await server.call('status')};
            const a=await start('client-a'),b=await start('client-b');
            return await minimalScenario({server,a,b,signal:signals.signal,record,assertRunning:()=>scope.assertRunning(),order:args.order});
          }catch(error) {
            record({scenarioFailure:describeError(error)});
            for(const side of ['client-a','client-b'])if(clients[side])try{await clients[side].call('screenshot',{name:'failure',maxSize:960},{timeoutMs:3000});}catch(e){record({side,screenshotFailure:e.message});}
            await diagnose(await scope.sample());throw error;
          }
        },
        stop:async()=>{
          const failures=[];
          for(const side of ['client-b','client-a','server'])if(clients[side]) {
            let rpc=clients[side],temporary;
            try {
              // Cleanup may reconnect to an already-owned PID after a cancelled or
              // broken control socket. This never retries a failed gameplay action.
              if(rpc.failure){failures.push(rpc.failure);temporary=await RpcClient.connect(prepared.launch[side].port,{connectMs:1500,timeoutMs:3000});const status=await temporary.call('status');if(status.pid!==managed[side].pid)throw Error('Cleanup RPC PID mismatch');rpc=temporary;}
              await rpc.call(side==='server'?'stop':'quit',{}, {timeoutMs:5000});
            }catch(e){failures.push(e);}finally{temporary?.close();}
          }
          if(failures.length)throw new AggregateError(failures,'Graceful stop RPC failed');
        }});
      for(const rpc of Object.values(clients))rpc.close();
      const crashes=(await filesBelow(join(session,'instances'))).filter(p=>p.includes('crash-reports')||/hs_err_pid/.test(p));
      if(crashes.length){result.ok=false;result.errors.push({name:'CrashReports',message:'Game crash reports were generated',files:crashes});}
    }
  }catch(error) {
    result={ok:false,errors:[describeError(error)]};
    try{await scope.finish({timeoutMs:0,diagnose});}catch(e){result.errors.push(describeError(e));}
  } finally {
    for(const rpc of Object.values(clients))rpc.close();
    const git=await exec('git',['rev-parse','HEAD'],{cwd:root,windowsHide:true,timeout:5000}).then(r=>r.stdout.trim()).catch(()=>null);
    const worktree=await exec('git',['status','--porcelain=v1'],{cwd:root,windowsHide:true,timeout:5000}).then(r=>r.stdout).catch(()=>null);
    try {
      if((await inputDigest()).sha256!==inputs.sha256){result.ok=false;result.errors.push({name:'InputsChanged',message:'E2E source files changed during the run; evidence is not reproducible'});}
      await pruneRuns(join(stateRoot,'runs'),session);
      await writeJson(join(session,'result.json'),{...result,commit:git,worktree,inputs,node:globalThis.process.version,platform:globalThis.process.platform,args,started,finished:Date.now(),elapsedMs:Date.now()-started,tool:tool?{key:tool.key,manifest:tool.manifest,cacheHit:tool.cacheHit}:null,runtimeJdk:prepared?.runtimeJdk,resources:resourceSummary(scope.samples)});
    }
    finally{signals.dispose();await lock.close();await unlink(lockPath);}
  }
  console.log(JSON.stringify({ok:result.ok,session,elapsedMs:Date.now()-started,errors:result.errors.map(e=>e.message)},null,2));
  globalThis.process.exitCode=signals.exitCode||(result.ok?0:1);
}
main().catch(error=>{console.error(error);process.exitCode=1;});
