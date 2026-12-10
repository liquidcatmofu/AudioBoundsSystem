import assert from 'node:assert/strict';
import {mkdir,readFile,writeFile,copyFile,readdir,cp} from 'node:fs/promises';
import {join,delimiter} from 'node:path';
import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {randomUUID} from 'node:crypto';
import {appendFileSync} from 'node:fs';
import {root,stateRoot,requireNode,json,writeJson,fileHash,javaEnvironment,javaArg,until} from './lib/util.mjs';
import {ProcessScope,command} from './lib/process.mjs';
import {RpcClient,assertGameIdentity} from './lib/rpc.mjs';
import {withRunLock} from './lib/lock.mjs';
import {installInterrupts,executeSession,describeError} from './lib/lifecycle.mjs';
import {prepareTool,javaBin} from './prepare.mjs';
import {prepareDistribution} from './distribution.mjs';
import {inputDigest,monitorInputs} from './lib/records.mjs';
import {installWorldFiles} from './scenarios/support.mjs';
const exec=promisify(execFile);
requireNode();const argv=process.argv.slice(2);if(argv.length!==2||argv[0]!=='--loader'||!['forge','fabric'].includes(argv[1]))throw Error('Usage: node e2e/smoke.mjs --loader forge|fabric (build artifacts with verify.mjs first)');
const loader=argv[1],signals=installInterrupts(),java=process.env.ABS_JAVA17_HOME??process.env.JAVA_HOME;
try {await withRunLock(join(stateRoot,'run.lock'),async()=>{
  const started=Date.now(),session=join(stateRoot,'smoke',`${started.toString(36)}-${loader}`);await mkdir(session,{recursive:true});
  const inputs=await inputDigest(),monitor=monitorInputs(inputs),cases=[],runs=[];let distribution,tool,failure;
  const checkInputs=async()=>{await monitor.flush();if(monitor.errors.length||monitor.changed.size||(await inputDigest()).sha256!==inputs.sha256)throw Error('Inputs changed during distribution smoke');signals.signal.throwIfAborted();};
  try {
    const artifacts=await json(join(stateRoot,'distribution-artifacts.json'));
    for(const item of Object.values(artifacts))assert.equal(await fileHash(item.path),item.sha256,'Distribution artifact changed after preparation');
    distribution=await prepareDistribution(loader,{signal:signals.signal,onSample:s=>appendFileSync(join(session,'preparation-resources.jsonl'),JSON.stringify(s)+'\n')});
    tool=await prepareTool(loader,{signal:signals.signal});
    const launch=await json(join(distribution.dir,'launch.json')),launcher=join(session,'launcher');await mkdir(launcher);
    await command(javaBin(java,'javac'),['--release','17','-encoding','UTF-8','-d',launcher,...['ServerLauncher','ClientLauncher','RuntimeProbe','ArgFileWriter'].map(x=>join(root,'e2e/launcher',x+'.java'))],{signal:signals.signal,timeoutMs:30000,log:join(session,'compile.log'),label:'smoke-launcher-compile'});
    for(const addon of [false,true]) {
      await checkInputs();const fixture=addon?'tts':'base',base=join(session,fixture),serverDir=join(base,'server'),clientDir=join(base,'client');
      await mkdir(serverDir,{recursive:true});await mkdir(clientDir,{recursive:true});
      // Server-relative official library paths are kept unchanged in this private instance.
      await cp(join(distribution.dir,'server'),serverDir,{recursive:true});
      for(const cwd of [serverDir,clientDir]) {
        await mkdir(join(cwd,'mods'),{recursive:true});
        for(const name of await readdir(join(distribution.dir,'mods')))await copyFile(join(distribution.dir,'mods',name),join(cwd,'mods',name));
        await copyFile(artifacts[loader].path,join(cwd,'mods','abs.jar'));
        if(addon)await copyFile(artifacts['tts-addon-'+loader].path,join(cwd,'mods','abs-tts.jar'));
        await copyFile(join(tool.dir,'distribution.jar'),join(cwd,'mods','mctest.jar'));
      }
      await writeFile(join(serverDir,'eula.txt'),'eula=true\n');await copyFile(join(root,'e2e/config/server.properties'),join(serverDir,'server.properties'));await installWorldFiles(serverDir);
      const ownershipFile=join(serverDir,'world/serverconfig/abs-authorization.toml');await mkdir(join(serverDir,'world/serverconfig'),{recursive:true});
      await writeFile(ownershipFile,'# Existing TOML / 既存設定\n[ownership]\npublic_requires_op = true\ndefault_placement_owner = "personal"\n');
      if(addon)for(const cwd of [serverDir,clientDir]) {
        await mkdir(join(cwd,'config'),{recursive:true});
        await writeFile(join(cwd,'config/abs-tts.toml'),'# Existing addon TOML\n[ffmpeg]\npath = "ffmpeg"\n[cache]\nmaxSizeMiB = 17\n[engines]\nvoicevox = "http://127.0.0.1:50021/"\n');
      }
      await copyFile(join(root,'e2e/config/options.txt'),join(clientDir,'options.txt'));
      const scope=new ProcessScope({onSample:s=>appendFileSync(join(base,'resources.jsonl'),JSON.stringify(s)+'\n')}),rpc={},managed={};let stop,completed=false;
      const record=row=>appendFileSync(join(base,'events.jsonl'),JSON.stringify({at:Date.now(),...row})+'\n');
      async function start(side,jvm,main,args,cwd,port) {
        const arg=join(base,side+'.args'),utf8=arg+'.utf8';await writeFile(utf8,[...jvm,main,...args].map(javaArg).join('\n')+'\n');
        const writer=await scope.start(javaBin(java),['-Xms16M','-Xmx64M','-cp',launcher,'abs.e2e.ArgFileWriter',utf8,arg],{cwd,env:javaEnvironment(java),label:'args-'+side,log:join(base,side+'-encoding.log')});await scope.wait(writer,{timeoutMs:10000,signal:signals.signal});writer.expectedComplete=true;
        const child=await scope.start(javaBin(java),['@'+arg],{cwd,env:javaEnvironment(java),label:side,log:join(base,side+'.log')});managed[side]=child;
        await until(async()=>{scope.assertRunning();let r;try{r=await RpcClient.connect(port,{signal:signals.signal,onRecord:x=>record({side,...x})});const status=await r.call('status');if(!status.ready){r.close();return false;}assertGameIdentity(status,child,cwd,await scope.sample());rpc[side]=r;
          assert(status.mods.some(x=>x.id==='abs'));assert.equal(status.mods.some(x=>x.id==='abs_tts'),addon);
          const flags=await exec(javaBin(java,'jcmd'),[String(child.pid),'VM.flags'],{windowsHide:true,timeout:10000});await writeFile(join(base,side+'-vm-flags.txt'),flags.stdout);
          assert.equal(Number(flags.stdout.match(/\bMaxHeapSize=(\d+)/)?.[1]),(side==='server'?1024:1536)*1024*1024);return true;}catch(e){r?.close();if(e.kind==='connect')return false;throw e;}},{signal:signals.signal,timeoutMs:180000,label:side+' readiness'});
      }
      const result=await executeSession({scope,signal:signals.signal,body:async()=>{
        let jvm=['-Xms128M','-Xmx1024M','-Dmctest.autoOp=false','-Dmctest.serverPort=25698'];let delegate,args=[];
        if(loader==='forge') {
          const text=await readFile(join(serverDir,`libraries/net/minecraftforge/forge/1.20.1-47.4.10/${process.platform==='win32'?'win':'unix'}_args.txt`),'utf8');
          const lines=text.trim().split(/\r?\n/),index=lines.indexOf('cpw.mods.bootstraplauncher.BootstrapLauncher');if(index<0)throw Error('Unexpected official Forge server arguments');
          for(const line of lines.slice(0,index)){if(line.startsWith('-D'))jvm.push(line);else jvm.push(...line.split(/\s+/));}
          jvm.push('-cp',launcher);delegate=lines[index];args=lines.slice(index+1).flatMap(x=>x.split(/\s+/));
        } else {jvm.push('-cp',[launcher,launch.server.jar].join(delimiter));delegate='net.fabricmc.loader.impl.launch.server.FabricServerLauncher';}
        await start('server',jvm,'abs.e2e.ServerLauncher',[delegate,...args,'nogui'],serverDir,25698);
        // LWJGL/JNA can extract additional flat DLL/SO files at runtime. These
        // writes belong to the instance, never the verified immutable cache.
        const client=launch.client,instanceNatives=join(clientDir,'natives');await cp(client.natives,instanceNatives,{recursive:true});
        const replace=value=>String(value).replace(/\$\{([^}]+)\}/g,(_,key)=>{
          const values={natives_directory:instanceNatives,launcher_name:'ABS-distribution-smoke',launcher_version:'1',classpath:[launcher,...client.classpath].join(delimiter),library_directory:join(distribution.dir,'client/libraries'),classpath_separator:delimiter,version_name:client.version,game_directory:clientDir,assets_root:client.assets,assets_index_name:client.assetIndex,auth_player_name:'PlayerOne',auth_uuid:'9fcfeca6a91530cab4d590473e8e3017',auth_access_token:'0',clientid:'',auth_xuid:'',user_type:'legacy',version_type:'release',user_properties:'{}'};
          if(!Object.hasOwn(values,key))throw Error(`Unknown official launcher variable ${key}`);return values[key];
        });
        const vanilla=await json(join(distribution.dir,'client/versions/1.20.1/1.20.1.json'));
        const vanillaJvm=vanilla.arguments.jvm.filter(x=>typeof x==='string');
        await start('client',['-Xms128M','-Xmx1536M','-Dmctest.port=25699',...vanillaJvm.map(replace),...client.jvm.map(replace)],'abs.e2e.ClientLauncher',[client.main,...client.args.map(replace),'--width','960','--height','540'],clientDir,25699);
        // No connection retry, even in a smoke check.
        let connectionDiagnostic;
        const connectionTimer=setTimeout(()=>{
          record({connectionDiagnostic:{afterMs:10000}});
          connectionDiagnostic=(async()=>{for(const [side,child] of Object.entries(managed))if(!child.closed)try{
            const dump=await exec(javaBin(java,'jcmd'),[String(child.pid),'Thread.print'],{timeout:10000,maxBuffer:8*1024*1024,windowsHide:true});
            await writeFile(join(base,side+'-connect-pending-threads.txt'),dump.stdout);
          }catch(error){record({diagnosticError:error.message,side});}})();
        },10000).unref();
        try{await rpc.client.call('connect',{address:'127.0.0.1:25665'},{timeoutMs:45000});}
        finally{clearTimeout(connectionTimer);await connectionDiagnostic;}
        const players=(await rpc.server.call('players')).players;assert.equal(players.length,1);assert.equal(players[0].op,false);
        for(const block of ['speaker','audio_controller']) {
          const result=await rpc.server.call('command',{command:`setblock 0 -60 0 abs:${block}`,ticks:2});assert.equal(result.success,true);assert.equal((await rpc.server.call('block',{x:0,y:-60,z:0})).id,'abs:'+block);
        }
        const serverLog=await readFile(join(base,'server.log'),'utf8');assert.equal(serverLog.includes('ABS TTS Addon initialized'),addon,'TTS addon presence differs from requested combination');
        assert(serverLog.includes('ownership config loaded (publicRequiresOp=true, defaultOwner=PERSONAL)'),'Existing ownership TOML was not applied');
        const ownership=await readFile(ownershipFile,'utf8');assert.match(ownership,/public_requires_op\s*=\s*true/);assert.match(ownership,/default_placement_owner\s*=\s*"PERSONAL"/);assert(ownership.includes('When true, only Minecraft operators'),'Ownership TOML was not rewritten by its existing serializer');
        if(addon)for(const side of ['server','client']) {
          const cwd=side==='server'?serverDir:clientDir,config=await readFile(join(cwd,'config/abs-tts.toml'),'utf8'),log=await readFile(join(base,side+'.log'),'utf8');
          assert(log.includes('(cache 17 MiB)'),'Existing addon TOML was not applied');assert.match(config,/maxSizeMiB\s*=\s*17/);assert.match(config,/voicevox\s*=\s*"http:\/\/127\.0\.0\.1:50021"/);assert(config.includes('Maximum pre-synthesis TTS cache size'),'Addon TOML was not rewritten');
        }
        await rpc.client.call('screenshot',{name:'distribution-'+fixture,maxSize:960});
        cases.push({name:fixture,passed:true});completed=true;return {fixture,artifact:artifacts[loader],addon:addon?artifacts['tts-addon-'+loader]:null};
      },stop:async()=>{
        if(!completed) {
          if(rpc.client&&!rpc.client.failure)try{await rpc.client.call('screenshot',{name:'failure',maxSize:960},{timeoutMs:3000});}catch{}
          for(const [side,child] of Object.entries(managed))if(!child.closed)try{const dump=await exec(javaBin(java,'jcmd'),[String(child.pid),'Thread.print'],{timeout:10000,maxBuffer:8*1024*1024,windowsHide:true});await writeFile(join(base,side+'-threads.txt'),dump.stdout);}catch{}
        }
        const errors=[];
        try{if(rpc.client)await rpc.client.call('quit',{}, {timeoutMs:5000});}catch(error){errors.push(error);}
        try{if(rpc.server){await writeFile(join(serverDir,'stop-requested'),String(managed.server.pid));stop={requestedAt:Date.now(),response:await rpc.server.call('stop',{}, {timeoutMs:5000})};assert.equal(stop.response.stopping,true);}}catch(error){errors.push(error);}
        if(errors.length)throw new AggregateError(errors,'Distribution normal stop failed');
      },diagnose:async()=>{
        for(const [side,child] of Object.entries(managed))if(!child.closed)try{const dump=await exec(javaBin(java,'jcmd'),[String(child.pid),'Thread.print'],{timeout:10000,maxBuffer:8*1024*1024,windowsHide:true});await writeFile(join(base,side+'-threads.txt'),dump.stdout);}catch{}
      }});
      for(const r of Object.values(rpc))r.close();
      const entry={fixture,...result,stop,resources:{peakTotalSampledRssIncludingRunner:Math.max(0,...scope.samples.map(s=>s.totalRss))}};runs.push(entry);
      if(result.ok) {
        const lifecycle=await json(join(serverDir,'server-lifecycle.json'));entry.lifecycle=lifecycle;assert(stop);assert.equal(lifecycle.pid,managed.server.pid);assert.equal(lifecycle.normalStopRequested,true);assert.equal(lifecycle.serverThreadEnded,true);assert.equal(lifecycle.delegateReturned,true);assert.equal(lifecycle.exitCode,0);assert.equal(lifecycle.failure,null);assert.deepEqual(lifecycle.unknownThreads,[]);
      }
      if(!result.ok)throw Error(`Distribution ${fixture} failed: ${result.errors.map(x=>x.message).join('; ')}`);
      for(const cwd of [serverDir,clientDir]) {
        assert.equal((await readdir(cwd)).filter(x=>x.startsWith('hs_err_pid')).length,0);
        try{assert.equal((await readdir(join(cwd,'crash-reports'))).length,0);}catch(error){if(error.code!=='ENOENT')throw error;}
      }
    }
    await checkInputs();
  } catch(error){failure=describeError(error);throw error;}
  finally {
    monitor.close();await writeJson(join(session,'result.json'),{ok:!failure&&cases.length===2,loader,started,elapsedMs:Date.now()-started,inputs,cases,runs,error:failure,distribution:distribution?{key:distribution.key,cacheHit:distribution.cacheHit}:null,tool:tool?{key:tool.key,cacheHit:tool.cacheHit}:null});console.log(`Distribution smoke evidence: ${session}`);
  }
},{signal:signals.signal});}
catch(error){console.error(error);process.exitCode=signals.exitCode||1;}
finally{signals.dispose();}
