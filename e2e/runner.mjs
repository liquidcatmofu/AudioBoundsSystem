import {mkdir,writeFile,readFile,readdir,unlink,copyFile} from 'node:fs/promises';
import {appendFileSync} from 'node:fs';
import {addAbortListener} from 'node:events';
import {join,dirname} from 'node:path';
import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {randomUUID} from 'node:crypto';
import {createServer} from 'node:net';
import assert from 'node:assert/strict';
import {root,stateRoot,requireNode,writeJson,json,javaArg,javaEnvironment,until} from './lib/util.mjs';
import {ProcessScope} from './lib/process.mjs';
import {RpcClient,assertGameIdentity} from './lib/rpc.mjs';
import {executeSession,installInterrupts,describeError} from './lib/lifecycle.mjs';
import {withRunLock} from './lib/lock.mjs';
import {prepareTool,prepareAbs,javaBin} from './prepare.mjs';
import {minimalScenario} from './scenarios/minimal.mjs';
import {observe as observeFixture} from './scenarios/audio-observation.mjs';
import {audioProbeScenario} from './scenarios/audio-probe.mjs';
import {audioScenario} from './scenarios/audio.mjs';
import {dimensionScenario} from './scenarios/dimension.mjs';
import {integrationScenario} from './scenarios/integration.mjs';
import {startFixedProvider} from './scenarios/fixed-voicevox.mjs';
import {authorizationScenario,persistenceScenario} from './scenarios/authorization.mjs';
import {harness,installWorldFiles,setEnvironment,verifyEnvironment} from './scenarios/support.mjs';
import {inputDigest,monitorInputs,pruneRuns} from './lib/records.mjs';
import {countAudioTransferReads} from './lib/audio-transfer-reads.mjs';
import {captureMonitor,configureWave,quietWaveOptions,waveDevice,waveFile,waveOptions} from './lib/wave-probe.mjs';
import {acousticProbeScenario} from './scenarios/acoustic-probe.mjs';
import {inspectCalibration,assertCalibration} from './lib/acoustic-calibration.mjs';
import {acousticBoundsScenario} from './scenarios/acoustic-bounds.mjs';
import {inspectBounds} from './lib/acoustic-bounds.mjs';
import {acousticControlScenario} from './scenarios/acoustic-control.mjs';
import {acousticSyncScenario} from './scenarios/acoustic-sync.mjs';
import {inspectPlayback} from './lib/acoustic-playback.mjs';
import {inspectToast} from './lib/toast-diagnostic.mjs';
const waveSuites=['acoustic-probe','acoustic-bounds','acoustic-control','acoustic-sync'];
const exec=promisify(execFile);

function options(argv) {
  const result={loader:'forge',order:'ab',suite:'all',serverHeap:1024,clientHeap:1536};
  const keys={'--loader':'loader','--order':'order','--suite':'suite','--server-heap':'serverHeap','--client-heap':'clientHeap'};
  for(let i=0;i<argv.length;i++) {
    const key=keys[argv[i]];
    if(key){if(!argv[i+1]||argv[i+1].startsWith('--'))throw Error(`Missing value for ${argv[i]}`);result[key]=argv[++i];}
    else if(['--prepare-only','--server-only','--raw-server'].includes(argv[i]))result[argv[i].slice(2)]=true;
    else throw Error(`Unknown argument: ${argv[i]}`);
  }
  if(!['forge','fabric'].includes(result.loader)||!['ab','ba'].includes(result.order)||!['all','clean','persistence','minimal','audio-probe',...waveSuites,'audio','dimension','integration'].includes(result.suite))throw Error('Expected loader forge|fabric, order ab|ba, suite all|clean|persistence|minimal|audio-probe|acoustic-probe|acoustic-bounds|acoustic-control|acoustic-sync|audio|dimension|integration');
  result.serverHeap=Number(result.serverHeap);result.clientHeap=Number(result.clientHeap);
  if(result.serverHeap>1024||result.clientHeap>1536)throw Error('Heap budgets exceed approved limits');
  if(result['raw-server']&&!result['server-only'])throw Error('--raw-server requires --server-only');
  return result;
}
async function freePort(port) {
  await new Promise((resolve,reject)=>{const server=createServer();server.once('error',()=>reject(Error(`Required loopback port ${port} is busy; refusing to control another instance`)));server.listen(port,'127.0.0.1',()=>server.close(resolve));});
}
async function filesBelow(dir) {
  let rows;try{rows=await readdir(dir,{withFileTypes:true});}catch(error){if(error.code==='ENOENT')return [];throw error;}
  return (await Promise.all(rows.map(row=>row.isDirectory()?filesBelow(join(dir,row.name)):[join(dir,row.name)]))).flat();
}
function resourceSummary(samples) {
  const processes=new Map();let peak=0;
  for(const sample of samples){peak=Math.max(peak,sample.totalRss);for(const row of sample.processes){const key=`${row.pid}:${row.born}`,old=processes.get(key)??{pid:row.pid,label:row.label,peakSampledRss:0,osPeakRss:0,cpuMs:0};old.peakSampledRss=Math.max(old.peakSampledRss,row.rss);old.osPeakRss=Math.max(old.osPeakRss,row.peak);old.cpuMs=Math.max(old.cpuMs,row.cpuMs);processes.set(key,old);}}
  return {peakTotalSampledRssIncludingRunner:peak,processes:[...processes.values()],sampleCount:samples.length};
}
async function run(args,signals) {
  const session=join(stateRoot,'runs',`${Date.now().toString(36)}-${args.loader}-${randomUUID().slice(0,6)}`);
  await mkdir(session,{recursive:true});const started=Date.now();
  await writeJson(join(session,'run.json'),{kind:'abs-e2e',schema:1,id:session.split(/[\\/]/).at(-1),started});
  const inputs=await inputDigest(),monitor=monitorInputs(inputs);let fixture='initialization',stage='prepare';
  const tests=[],connectionTimers=new Map(),diagnosticTasks=new Set();
  const record=entry=>{
    const row={at:Date.now(),fixture,stage,...entry};appendFileSync(join(session,'events.jsonl'),JSON.stringify(row)+'\n');if(row.testCase&&row.state!=='started')tests.push(row);
    const key=`${fixture}:${stage}:${entry.side}:${entry.generation}:${entry.id}`;
    if(entry.direction==='request'&&entry.method==='connect')connectionTimers.set(key,setTimeout(()=>{
      let task;task=(async()=>{try{if(connectionTimers.has(key)){record({connectionDiagnostic:{key,afterMs:10000}});await diagnose(await scope.sample());}}catch(error){try{record({diagnosticError:error.message});}catch{}}})().finally(()=>diagnosticTasks.delete(task));diagnosticTasks.add(task);
    },10000).unref());
    if(entry.direction==='response'&&connectionTimers.has(key)){clearTimeout(connectionTimers.get(key));connectionTimers.delete(key);}
  };
  const capture=waveSuites.includes(args.suite)?captureMonitor(session):null;
  const captureSide=args.suite==='acoustic-sync'?'client-b':'client-a';
  const runSignal=capture?AbortSignal.any([signals.signal,capture.signal]):signals.signal;
  let capturePath;
  const scope=new ProcessScope({onSample:s=>{
    if(capture)Object.assign(s,capture.sample(capturePath));
    appendFileSync(join(session,'runtime-resources.jsonl'),JSON.stringify(s)+'\n');
  }});
  const clients={},managed={},serverRuns=[],fixtures=[];let tool,prepared,result,fixtureDir,serverGeneration=0;
  async function diagnose(rows) {
    for(const row of rows.filter(r=>Object.values(managed).some(m=>m.pid===r.pid)))try {
      const dump=await exec(javaBin(process.env.ABS_JAVA17_HOME??process.env.JAVA_HOME,'jcmd'),[String(row.pid),'Thread.print'],{windowsHide:true,timeout:10000,maxBuffer:8*1024*1024});
      await writeFile(join(session,`${row.label}-threads.txt`),dump.stdout);
    }catch(error){record({diagnosticError:error.message,pid:row.pid});}
  }
  async function validateInputs() {
    await monitor.flush();
    runSignal.throwIfAborted();
    if(monitor.errors.length||monitor.changed.size||(await inputDigest()).sha256!==inputs.sha256)throw Error(`Test inputs changed: ${[...monitor.changed].join(', ')} ${monitor.errors.join(', ')}`);
  }
  async function start(side) {
    await validateInputs();const source=prepared.launch[side],cwd=join(fixtureDir,'instances',side);
    const rewrite=value=>String(value).replaceAll(source.cwd,cwd);
    const launch={...source,cwd,jvm:source.jvm.map(rewrite),args:source.args.map(rewrite),environment:Object.fromEntries(Object.entries(source.environment).map(([k,v])=>[k,rewrite(v)]))};
    await mkdir(cwd,{recursive:true});const generation=side==='server'?++serverGeneration:1,label=`${fixture}-${side}-${generation}`;
    if(side==='server') {
      if(['audio','acoustic-sync'].includes(fixture))launch.jvm.push('-Dabs.e2e.audioFileReads=true');
      if(generation===1){await writeFile(join(cwd,'eula.txt'),'eula=true\n');await writeFile(join(cwd,'server.properties'),await readFile(join(root,'e2e/config/server.properties')));await installWorldFiles(cwd);}
      for(const name of ['stop-requested','server-lifecycle.json','runtime-probe.request','runtime-probe.json','post-server-threads.txt','thread-origins.jfr'])try{await unlink(join(cwd,name));}catch(error){if(error.code!=='ENOENT')throw error;}
    }else {
      const clientOptions=await readFile(join(root,'e2e/config/options.txt'),'utf8');
      if(fixture==='acoustic-control')launch.jvm.push('-Dabs.e2e.audioControl=true');
      const capture=waveSuites.includes(fixture)&&side===captureSide;
      const toastDiagnostic=fixture==='acoustic-control'&&!!process.env.ABS_E2E_TOAST_EXCERPT;
      await writeFile(join(cwd,'options.txt'),clientOptions+(capture?waveOptions+await quietWaveOptions(cwd,toastDiagnostic):''));
      if(capture){
        capturePath=join(cwd,waveFile);
        Object.assign(launch.environment,await configureWave(cwd));
      }
    }
    await writeJson(join(fixtureDir,`${side}-${generation}.launch.json`),launch);
    const argfile=join(fixtureDir,`${side}-${generation}.args`),utf8=argfile+'.utf8';await writeFile(utf8,[...launch.jvm,launch.main,...launch.args].map(javaArg).join('\n')+'\n');
    const environment={...javaEnvironment(dirname(dirname(launch.java))),...launch.environment};
    const writer=await scope.start(launch.java,['-Xms16M','-Xmx64M','-cp',join(session,'launcher'),'abs.e2e.ArgFileWriter',utf8,argfile],{cwd,env:environment,log:join(session,`${label}-encoding.log`),label:`args-${label}`});
    await scope.wait(writer,{timeoutMs:10000,signal:signals.signal});writer.expectedComplete=true;
    const child=await scope.start(launch.java,['@'+argfile],{cwd,env:environment,log:join(session,`${label}.log`),label});managed[side]=child;child.launch=launch;
    if(side==='server')serverRuns.push({fixture,generation,pid:child.pid,cwd,label});
    return until(async()=>{
      scope.assertRunning();let rpc;
      try {
        rpc=await RpcClient.connect(launch.port,{signal:signals.signal,timeoutMs:10000,onRecord:r=>record({side,generation,...r})});
        const status=await rpc.call('status');if(!status.ready){rpc.close();return false;}
        assertGameIdentity(status,child,cwd,await scope.sample());clients[side]=rpc;record({milestone:`${side}-ready`,generation,elapsedMs:Date.now()-started,status});
        const flags=await exec(javaBin(process.env.ABS_JAVA17_HOME??process.env.JAVA_HOME,'jcmd'),[String(child.pid),'VM.flags'],{windowsHide:true,timeout:10000});
        const heap=Number(flags.stdout.match(/\bMaxHeapSize=(\d+)/)?.[1]);
        await writeFile(join(session,`${label}-vm-flags.txt`),flags.stdout);record({side,generation,observedMaxHeapBytes:heap});
        assert.equal(heap,(side==='server'?args.serverHeap:args.clientHeap)*1024*1024,'effective JVM heap differs from requested budget');return rpc;
      }catch(error){rpc?.close();if(error.kind==='connect')return false;throw error;}
    },{timeoutMs:180000,intervalMs:250,signal:runSignal,label:`${label} readiness`});
  }
  async function stopOne(side) {
    const child=managed[side];if(!child||child.expectedComplete||child.closed)return;
    if(!clients[side]&&!(capture?.signal.aborted&&side===captureSide))return;
    let rpc=clients[side],temporary;const shutdown={side,pid:child.pid,requestedAt:Date.now()};
    if(side==='server'){await writeFile(join(child.launch.cwd,'stop-requested'),String(child.pid));Object.assign(serverRuns.find(r=>r.pid===child.pid),{stop:shutdown});}
    try {
      if(!rpc||rpc.failure){const original=rpc?.failure;temporary=await RpcClient.connect(child.launch.port,{connectMs:1500,timeoutMs:3000});assertGameIdentity(await temporary.call('status'),child,child.launch.cwd,await scope.sample());rpc=temporary;if(original)shutdown.previousRpcFailure=describeError(original);}
      shutdown.response=await rpc.call(side==='server'?'stop':'quit',{}, {timeoutMs:5000});shutdown.acknowledgedAt=Date.now();
      if(side==='server')assert.equal(shutdown.response.stopping,true);
      if(shutdown.previousRpcFailure)throw Error('Cleanup reconnected after a failed RPC; original failure remains');
    }catch(error){shutdown.error=describeError(error);throw error;}finally{temporary?.close();record({shutdown});}
  }
  async function collectServer(run) {
    if(run.lifecycle)return;
    const lifecycle=await json(join(run.cwd,'server-lifecycle.json'));assert.equal(lifecycle.pid,run.pid);
    run.lifecycle=lifecycle;await writeJson(join(session,`${run.label}-lifecycle.json`),lifecycle);
    for(const file of ['post-server-threads.txt','thread-origins.jfr'])await copyFile(join(run.cwd,file),join(session,`${run.label}-${file}`));
    assert(run.stop?.acknowledgedAt&&!run.stop.error,'Missing normal stop acknowledgement');
    assert.equal(lifecycle.normalStopRequested,true);assert.equal(lifecycle.serverThreadEnded,true);assert.equal(lifecycle.delegateReturned,true);
    assert.equal(lifecycle.exitCode,0);assert.equal(lifecycle.failure,null);assert.deepEqual(lifecycle.unknownThreads,[]);
  }
  async function stopAll() {
    const errors=[];for(const side of ['client-b','client-a','server'])try{await stopOne(side);}catch(error){errors.push(error);}
    if(errors.length)throw new AggregateError(errors,'Normal stop requests failed');
  }
  let provider, partialControl;
  const singleClient=['audio-probe',...waveSuites.filter(suite=>suite!=='acoustic-sync'),'integration'].includes(args.suite);
  async function connectClient(client) {
    runSignal.throwIfAborted();
    let listener;
    try {
      await Promise.race([client.call('connect',{address:'127.0.0.1:25665'},{timeoutMs:45000}),
        new Promise((_,reject)=>{listener=addAbortListener(runSignal,()=>reject(runSignal.reason));})]);
    } finally {listener?.[Symbol.dispose]();}
  }
  const context=()=>({server:clients.server,a:clients['client-a'],b:clients['client-b'],signal:runSignal,record,assertRunning:()=>{runSignal.throwIfAborted();scope.assertRunning();},order:args.order,serverDir:managed.server.launch.cwd,clientDirs:{a:managed['client-a']?.launch.cwd,b:managed['client-b']?.launch.cwd},provider,connectClient,controlProgress:value=>{partialControl=value;}});
  try {
    await validateInputs();
    const ports=singleClient?[25665,25698,25699]:[25665,25698,25699,25700];
    for(const port of ports)await freePort(port);
    tool=await prepareTool(args.loader,{signal:signals.signal});record({toolCacheHit:tool.cacheHit,key:tool.key});
    console.log(`MCTest ${args.loader}: ${tool.cacheHit?'verified cache hit':'built and verified'} ${tool.key}`);
    prepared=await prepareAbs(args.loader,tool,session,{signal:signals.signal,rawServer:args['raw-server'],serverHeap:args.serverHeap,clientHeap:args.clientHeap});
    if(args['prepare-only'])result={ok:true,preparedOnly:true,errors:[]};
    else result=await executeSession({scope,signal:signals.signal,cleanupMs:30000,diagnose,
      body:async()=>{try{
        const names=args['server-only']?['diagnostic']:args.suite==='all'?['clean','persistence']:[args.suite];
        for(let index=0;index<names.length;index++) {
          fixture=names[index];stage='seed';fixtureDir=join(session,'fixtures',fixture);serverGeneration=0;await mkdir(fixtureDir,{recursive:true});
          if(fixture==='integration'){
            provider=await startFixedProvider();
            const config=join(fixtureDir,'instances/server/config');
            await mkdir(config,{recursive:true});
            await writeFile(join(config,'abs-tts.toml'),provider.config);
          }
          await start('server');await setEnvironment(harness(context()));
          if (['audio','dimension','audio-probe',...waveSuites].includes(fixture)) {
            const h = harness(context());
            const setup = await observeFixture(h.serverDir,h.wait,'library-fixture');
            if (!setup.fixture) throw Error('Static Library fixture setup failed');
            record({fixture, staticLibraryRollout:'isolated test server only'});
          }
          if(args['server-only']){await verifyEnvironment(harness(context()),false);return {serverOnly:true};}
          await start('client-a');
          if(!singleClient)await start('client-b');
          const begin=Date.now();
          const scenarios={minimal:minimalScenario,'audio-probe':audioProbeScenario,'acoustic-probe':acousticProbeScenario,
            'acoustic-bounds':acousticBoundsScenario,'acoustic-control':acousticControlScenario,'acoustic-sync':acousticSyncScenario,
            audio:audioScenario,dimension:dimensionScenario,integration:integrationScenario};
          const value=await (scenarios[fixture]??authorizationScenario)(context());
          const entry={name:fixture,value};fixtures.push(entry);
          if(fixture==='persistence') {
            await stopOne('server');const child=managed.server;await scope.wait(child,{timeoutMs:30000,signal:signals.signal});
            await until(async()=>!(await scope.sample()).some(row=>row.label===child.label),{timeoutMs:30000,signal:signals.signal,label:'old server descendants ended'});
            await collectServer(serverRuns.find(r=>r.pid===child.pid));child.expectedComplete=true;clients.server.close();delete clients.server;
            await validateInputs();stage='reload';await start('server');entry.reload=await persistenceScenario(context(),value);
          }
          entry.elapsedMs=Date.now()-begin;
          if(index<names.length-1) {
            await stopAll();entry.cleanup=await scope.finish({timeoutMs:30000,diagnose});
            for(const run of serverRuns.filter(r=>r.fixture===fixture))await collectServer(run);
            for(const child of scope.roots)child.expectedComplete=true;
            for(const key of Object.keys(clients)){clients[key].close();delete clients[key];delete managed[key];}
          }
        }
        return fixtures;
      }catch(error){
        record({scenarioFailure:describeError(error)});
        for(const side of ['client-a','client-b'])if(clients[side]&&!clients[side].failure)try{await clients[side].call('screenshot',{name:`failure-${stage}`,maxSize:960},{timeoutMs:3000});}catch(diagnostic){record({side,screenshotFailure:diagnostic.message});}
        try{await diagnose(await scope.sample());}catch(diagnostic){record({diagnosticError:diagnostic.message});}
        throw error;
      }},stop:stopAll});
    if(!args['prepare-only']) {
      const acoustic=fixtures.find(entry=>waveSuites.includes(entry.name))??
        (partialControl?.stages.length?{name:'acoustic-control',value:{...partialControl,partial:true}}:null);
      if(acoustic){
        try {
          await harness(context()).check(`${acoustic.name}-finalized-pcm`,async()=>{
            assert(result.cleanup?.roots.some(row=>row.label===`${acoustic.name}-${captureSide}-1`&&row.closed&&row.code===0)&&!result.cleanup.forced,'Missing normal client exit');
            // The native logfile is buffered on Linux until OpenAL exits.
            const device=await waveDevice(dirname(capturePath));
            record({waveDevice:device});
            const bounds=acoustic.name==='acoustic-bounds';
            const calibration=acoustic.name==='acoustic-probe';
            if(acoustic.value.toastReference) {
              await writeJson(join(session,'toast-comparison.json'),await inspectToast(capturePath,{...acoustic.value,device}));
              return;
            }
            const measurement=await (bounds?inspectBounds:calibration?inspectCalibration:inspectPlayback)(capturePath,{...acoustic.value,device},session);
            await writeJson(join(session,`${acoustic.name}.json`),measurement);
            if(bounds) {
              const failed=measurement.points.filter(point=>point.error);
              assert(!failed.length,failed.map(({name,error})=>`${name}: ${error}`).join('\n'));
            }else if(calibration)assertCalibration(measurement);
            else assert(!measurement.errors.length,measurement.errors.join('\n'));
          });
        }catch(error){result.ok=false;result.errors.push(describeError(error));}
      }
      for(const run of serverRuns)try{await collectServer(run);}catch(error){result.ok=false;result.errors.push(describeError(error));}
      const transfer=fixtures.find(entry=>entry.value?.transferWindows);
      const windows=transfer?.value.transferWindows;
      if(windows){
        const audioRun=serverRuns.find(run=>run.fixture===transfer.name);
        try {
          const capture=await json(join(audioRun.cwd,'audio-transfer-reads.json'));
          const measured = countAudioTransferReads(capture,windows);
          for (const kind of ['start','header','transfer']) {
            const reads = capture.reads.filter(read => read.kind === kind);
            record({audioReadKind:kind, count:reads.length, bytes:reads.reduce((n, read) => n + read.bytes, 0)});
          }
          for(const {id,files} of measured){
            if (['cold','warm','cold-pattern'].includes(id) && files.some(file => file.startBytes === 0))
              throw Error('Missing JFR playback start in ' + id);
            const mismatches=files.filter(({expected,observed})=>observed!==expected);
            record({testCase:`audio-server-reads: ${id}`,state:mismatches.length?'failed':'passed',files});
            for(const {file,expected,observed} of mismatches){
              result.ok=false;
              result.errors.push({name:'AudioTransferReads',message:`${id}/${file}: expected ${expected} transfer bytes, observed ${observed}`});
            }
          }
        } catch(error) {
          record({testCase:'audio-server-reads: JFR boundaries',state:'failed',error:error.message});
          result.ok=false;
          result.errors.push(describeError(error));
        }
      }
      const crashes=(await filesBelow(join(session,'fixtures'))).filter(path=>path.includes('crash-reports')||/hs_err_pid/.test(path));
      if(crashes.length){result.ok=false;result.errors.push({name:'CrashReports',message:'Game crash information exists',files:crashes});}
    }
  }catch(error) {
    result={ok:false,errors:[describeError(error)]};try{await scope.finish({timeoutMs:0,diagnose});}catch(cleanup){result.errors.push(describeError(cleanup));result.cleanup=cleanup.details;}
  }finally{
    if(capture)try {
      capture.sample(capturePath);
      result.captureResources=capture.summary(scope.sampleMs);
      if(capture.signal.aborted&&!result.errors.some(error=>error.message===capture.signal.reason.message)){
        result.ok=false;result.errors.push(describeError(capture.signal.reason));
      }
      if(capturePath&&result.cleanup?.remaining?.length===0&&managed[captureSide]?.closed){
        try{await unlink(capturePath);}catch(error){if(error.code!=='ENOENT')throw error;}
      }
    }catch(error){result.ok=false;result.errors.push(describeError(error));}
    if(provider)try{await provider.close();}catch(error){result.ok=false;result.errors.push(describeError(error));}
    for(const timer of connectionTimers.values())clearTimeout(timer);connectionTimers.clear();await Promise.allSettled([...diagnosticTasks]);
    for(const rpc of Object.values(clients))rpc.close();
    try {
      const git=await exec('git',['rev-parse','HEAD'],{cwd:root,windowsHide:true,timeout:5000}).then(r=>r.stdout.trim()).catch(()=>null);
      const worktree=await exec('git',['status','--porcelain=v1'],{cwd:root,windowsHide:true,timeout:5000}).then(r=>r.stdout).catch(()=>null);
      try{await monitor.flush();if(monitor.errors.length||monitor.changed.size||(await inputDigest()).sha256!==inputs.sha256)throw Error(`ABS/E2E source or build inputs changed: ${[...monitor.changed].join(', ')}`);}catch(error){result.ok=false;result.errors.push(describeError(error));}
      await pruneRuns(join(stateRoot,'runs'),session);
      await writeJson(join(session,'result.json'),{...result,serverRuns,tests:{passed:tests.filter(t=>t.state==='passed').length,failed:tests.filter(t=>t.state==='failed').length,cases:tests},commit:git,worktree,inputs,node:process.version,platform:process.platform,args,started,finished:Date.now(),elapsedMs:Date.now()-started,tool:tool?{key:tool.key,manifest:tool.manifest,cacheHit:tool.cacheHit}:null,runtimeJdk:prepared?.runtimeJdk,resources:resourceSummary(scope.samples)});
    }finally{monitor.close();}
  }
  console.log(JSON.stringify({ok:result.ok,session,elapsedMs:Date.now()-started,errors:result.errors.map(e=>e.message)},null,2));process.exitCode=signals.exitCode||(result.ok?0:1);
}
async function main() {
  requireNode();const args=options(process.argv.slice(2)),signals=installInterrupts();
  try{await withRunLock(join(stateRoot,'run.lock'),()=>run(args,signals),{signal:signals.signal});}
  finally{process.exitCode=signals.exitCode||process.exitCode;signals.dispose();}
}
main().catch(error=>{console.error(error);process.exitCode=process.exitCode||1;});
