import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {readdir,mkdir,readFile} from 'node:fs/promises';
import {join} from 'node:path';
import {root,stateRoot,requireNode,javaEnvironment,writeJson} from './lib/util.mjs';
import {command} from './lib/process.mjs';
import {withRunLock} from './lib/lock.mjs';
import {installInterrupts,describeError} from './lib/lifecycle.mjs';
import {jdk,wrapper} from './prepare.mjs';
import {buildArtifacts} from './distribution.mjs';
import {inputDigest,monitorInputs} from './lib/records.mjs';
import {assertGameTestResult} from './lib/results.mjs';
const exec=promisify(execFile);

requireNode();const [task,...args]=process.argv.slice(2),options={loader:'all',suite:'all',order:'ab','legacy-manifest':null};
if(!['test','gameTest','smokeTest','e2eTest','verifyAll'].includes(task))throw Error('Usage: node e2e/verify.mjs test|gameTest|smokeTest|e2eTest|verifyAll [--loader all|forge|fabric] [--suite all|clean|persistence|minimal|audio-probe|acoustic-probe|acoustic-bounds|acoustic-control|acoustic-sync|audio|dimension|integration] [--order ab|ba] [smokeTest: --legacy-manifest path]');
for(let i=0;i<args.length;i+=2){const key=args[i]?.replace(/^--/,'');if(!Object.hasOwn(options,key)||!args[i+1])throw Error(`Invalid option ${args[i]}`);options[key]=args[i+1];}
if(!['all','forge','fabric'].includes(options.loader)||!['all','clean','persistence','minimal','audio-probe','acoustic-probe','acoustic-bounds','acoustic-control','acoustic-sync','audio','dimension','integration'].includes(options.suite)||!['ab','ba'].includes(options.order))throw Error('Invalid loader, suite or order');
if(options['legacy-manifest']&&task!=='smokeTest')throw Error('--legacy-manifest requires smokeTest');
const signals=installInterrupts();
try {await withRunLock(join(stateRoot,'verification.lock'),async()=>{
  const started=Date.now(),dir=join(stateRoot,'verification',started.toString(36));await mkdir(dir,{recursive:true});const results=[];let failure;
  const commit=await exec('git',['rev-parse','HEAD'],{cwd:root,windowsHide:true,timeout:5000}).then(x=>x.stdout.trim()).catch(()=>null);
  const inputs=await inputDigest(),monitor=monitorInputs(inputs);
  const validateInputs=async()=>{await monitor.flush();if(monitor.errors.length||monitor.changed.size||(await inputDigest()).sha256!==inputs.sha256)throw Error('Verification inputs changed during the aggregate run');};
  const run=async(label,exe,argv,env=process.env)=>{
    const begin=Date.now();console.log(`Starting ${label}`);try {await validateInputs();await command(exe,argv,{cwd:root,env,ipc:exe===process.execPath,signal:signals.signal,timeoutMs:90*60*1000,log:join(dir,label+'.log'),label,onSample:sample=>{results.find(x=>x.label===label).peakSampledRss=Math.max(results.find(x=>x.label===label).peakSampledRss,sample.totalRss);}});await validateInputs();if(label==='gradle'&&['gameTest','verifyAll'].includes(task))results.find(x=>x.label===label).gameTests=assertGameTestResult(await readFile(join(dir,label+'.log'),'utf8'));results.find(x=>x.label===label).ok=true;}
    catch(error){results.find(x=>x.label===label).error=describeError(error);throw error;}
    finally{results.find(x=>x.label===label).elapsedMs=Date.now()-begin;console.log(`${label}: ${results.find(x=>x.label===label).ok?'passed':'failed'}`);}
  };
  const invoke=async(label,exe,argv,env)=>{results.push({label,ok:false,peakSampledRss:0});await run(label,exe,argv,env);};
  const loaders=options.loader==='all'?['forge','fabric']:[options.loader];
  const planned=[...(['test','gameTest','verifyAll'].includes(task)?['gradle']:[]),...(task==='verifyAll'?['runner-tests']:[]),...(['smokeTest','verifyAll'].includes(task)?['distribution-build',...loaders.map(x=>'smoke-'+x)]:[]),...(['e2eTest','verifyAll'].includes(task)?loaders.map(x=>'e2e-'+x):[])];
  try {
    if(['test','gameTest','verifyAll'].includes(task)) {
      if(task==='gameTest'&&options.loader==='fabric')throw Error('No Fabric GameTest implementation; refusing an empty successful check');
      const java=process.env.ABS_JAVA17_HOME??process.env.JAVA_HOME;await jdk(java,17);
      const [exe,prefix]=await wrapper(java,join(root,'gradle/wrapper/gradle-wrapper.jar'),await readFile(join(root,'gradle/wrapper/gradle-wrapper.properties'),'utf8')+'\ndistributionSha256Sum=a4b4158601f8636cdeeab09bd76afb640030bb5b144aafe261a5e8af027dc612\n',join(stateRoot,'cache/abs-wrapper'));
      await invoke('gradle',exe,[...prefix,'-p',root,...(task==='verifyAll'?['test','build','gameTest']:[task]),'--no-daemon','--console=plain','--max-workers=2','-Dorg.gradle.parallel=false','-Dorg.gradle.jvmargs=-Xms128M -Xmx1024M','--gradle-user-home',join(stateRoot,'cache/gradle-abs')],javaEnvironment(java));
    }
    if(task==='verifyAll')await invoke('runner-tests',process.execPath,['--test',...(await readdir(join(root,'e2e/tests'))).filter(x=>x.endsWith('.test.mjs')).map(x=>join(root,'e2e/tests',x))]);
    if(['smokeTest','verifyAll'].includes(task)) {
      const entry={label:'distribution-build',ok:false,peakSampledRss:0},begin=Date.now();results.push(entry);console.log('Starting distribution-build');
      try{await validateInputs();await buildArtifacts({signal:signals.signal,log:join(dir,'distribution-build.log'),onSample:s=>{entry.peakSampledRss=Math.max(entry.peakSampledRss,s.totalRss);}});await validateInputs();entry.ok=true;}
      catch(error){entry.error=describeError(error);throw error;}
      finally{entry.elapsedMs=Date.now()-begin;console.log(`distribution-build: ${entry.ok?'passed':'failed'}`);}
      for(const loader of loaders)await invoke(`smoke-${loader}`,process.execPath,[join(root,'e2e/smoke.mjs'),'--loader',loader,
        ...(options['legacy-manifest']?['--legacy-manifest',options['legacy-manifest']]:[])]);
    }
    if(['e2eTest','verifyAll'].includes(task))for(const loader of loaders)await invoke(`e2e-${loader}`,process.execPath,[join(root,'e2e/runner.mjs'),'--loader',loader,'--suite',options.suite,'--order',options.order]);
  } catch(error){failure=describeError(error);throw error;}
  finally {
    let inputError;try{await validateInputs();}catch(error){inputError=describeError(error);process.exitCode=signals.exitCode||1;}finally{monitor.close();}
    const notRun=planned.filter(label=>!results.some(x=>x.label===label));await writeJson(join(dir,'result.json'),{ok:!failure&&!inputError&&!signals.signal.aborted&&notRun.length===0&&results.length>0&&results.every(x=>x.ok),error:failure,inputError,inputs,commit,node:process.version,platform:process.platform,notRun,task,options,started,elapsedMs:Date.now()-started,results});console.log(`Verification evidence: ${dir}`);
  }
},{signal:signals.signal});}
catch(error){console.error(error);process.exitCode=signals.exitCode||1;}
finally{signals.dispose();}
