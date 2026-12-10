import {spawn, execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {openSync, closeSync} from 'node:fs';
import {readdir, readFile} from 'node:fs/promises';
import {delay, abortError} from './util.mjs';

const exec = promisify(execFile);
let linuxUnits;
export async function processSnapshot() {
  if(process.platform==='win32') {
    const script = `Get-CimInstance Win32_Process | ForEach-Object { [pscustomobject]@{ pid=$_.ProcessId; ppid=$_.ParentProcessId; born=([DateTimeOffset]$_.CreationDate).ToUnixTimeMilliseconds(); rss=[double]$_.WorkingSetSize; peak=[double]$_.PeakWorkingSetSize*1024; cpuMs=([double]$_.KernelModeTime+[double]$_.UserModeTime)/10000 } } | ConvertTo-Json -Compress`;
    const {stdout}=await exec('powershell.exe',['-NoProfile','-NonInteractive','-Command',script],{windowsHide:true,timeout:15000,maxBuffer:8*1024*1024});
    const rows=JSON.parse(stdout || '[]');return Array.isArray(rows)?rows:[rows];
  }
  if(process.platform!=='linux')throw Error('Process supervision supports Windows and Linux only');
  linuxUnits ??= Promise.all(['CLK_TCK','PAGESIZE'].map(x=>exec('getconf',[x]).then(r=>Number(r.stdout))));
  const [hz,page]=await linuxUnits;
  const rows=await Promise.all((await readdir('/proc')).filter(x=>/^\d+$/.test(x)).map(async id=>{
    try {
      const stat=await readFile(`/proc/${id}/stat`,'utf8');const f=stat.slice(stat.lastIndexOf(')')+2).split(' ');
      const status=await readFile(`/proc/${id}/status`,'utf8');
      return {pid:Number(id),ppid:Number(f[1]),group:Number(f[2]),born:Number(f[19]),state:f[0],rss:Number(f[21])*page,peak:Number(status.match(/^VmHWM:\s+(\d+)/m)?.[1]??0)*1024,cpuMs:(Number(f[11])+Number(f[12]))*1000/hz};
    } catch(error) { if(['ENOENT','ESRCH','EACCES'].includes(error.code))return null;throw error; }
  }));
  return rows.filter(Boolean);
}

export class CleanupError extends Error {
  constructor(message, details) {super(message);this.name='CleanupError';this.details=details;}
}

// Roots are direct children. Descendants are discovered by birth identity, parentage,
// and (Linux) a private process group, never by Java names or repository-wide searches.
export class ProcessScope {
  constructor({snapshot=processSnapshot, kill, onSample=()=>{}, sampleMs=2000}={}) {
    this.roots=[];this.known=new Map();this.snapshot=snapshot;this.killOverride=kill;
    this.onSample=onSample;this.sampleMs=sampleMs;this.samples=[];this.timer=null;this.inFlight=null;this.monitorError=null;
  }
  async start(command,args=[],{cwd,env=process.env,log,label=command,ipc=false}={}) {
    const fd=log?openSync(log,'a'):null;
    const started=Date.now();
    const child=spawn(command,args,{cwd,env,windowsHide:true,detached:process.platform==='linux',stdio:['pipe',fd??'ignore',fd??'ignore',...(ipc?['ipc']:[])]});
    const item={child,pid:child.pid,label,started,closed:false};this.roots.push(item);
    child.once('exit',()=>{item.ended=Date.now();});
    item.done=new Promise(resolve=>{
      child.once('error',error=>{item.error=error;});
      child.once('close',(code,signal)=>{item.closed=true;item.code=code;item.signal=signal;item.ended??=Date.now();if(fd!==null)closeSync(fd);resolve(item);});
    });
    await new Promise((resolve,reject)=>{child.once('spawn',resolve);child.once('error',reject);});
    await this.sample();
    if(!this.timer)this.timer=setInterval(()=>this.sample().catch(e=>{this.monitorError=e;}),this.sampleMs).unref();
    return item;
  }
  async sample() {
    if(this.inFlight)return this.inFlight;
    this.inFlight=this.#sample();
    try{return await this.inFlight;}finally{this.inFlight=null;}
  }
  async #sample() {
    const rows=await this.snapshot();const alive=rows.filter(r=>r.state!=='Z');
    for(const root of this.roots) {
      const row=alive.find(r=>r.pid===root.pid);
      if(!root.identity&&row&&!root.closed){root.identity=row.born;this.known.set(`${row.pid}:${row.born}`,{...row,label:root.label});}
    }
    let changed=true;
    while(changed) {
      changed=false;
      for(const row of alive) {
        const key=`${row.pid}:${row.born}`;if(this.known.has(key))continue;
        const parent=[...this.known.values()].find(p=>p.pid===row.ppid&&row.born>=p.born&&alive.some(a=>a.pid===p.pid&&a.born===p.born));
        const root=this.roots.findLast(p=>p.pid===row.ppid&&row.born>=p.started-1000&&(!p.ended||row.born<=p.ended));
        const directOrphan=process.platform==='win32'&&root&&row.born>=root.started-1000&&(!root.ended||row.born<=root.ended);
        const validParent=parent&&alive.some(p=>p.pid===parent.pid&&p.born===parent.born);
        const group=process.platform==='linux'&&this.roots.findLast(p=>p.pid===row.group&&(p.identity==null||row.born>=p.identity));
        if(validParent||group||directOrphan){this.known.set(key,{...row,label:parent?.label??group?.label??root.label});changed=true;}
      }
    }
    const owned=alive.filter(r=>this.known.has(`${r.pid}:${r.born}`)).map(r=>({...r,label:this.known.get(`${r.pid}:${r.born}`).label}));
    const runner=rows.find(r=>r.pid===process.pid);
    const controllerTree=new Set([process.pid]);let more=true;
    while(more){more=false;for(const row of alive)if(controllerTree.has(row.ppid)&&!controllerTree.has(row.pid)){controllerTree.add(row.pid);more=true;}}
    const helpers=alive.filter(r=>r.pid!==process.pid&&controllerTree.has(r.pid)&&!owned.some(p=>p.pid===r.pid&&p.born===r.born)).map(r=>({...r,label:'controller-helper'}));
    const observed=[...owned,...helpers];
    const sample={at:Date.now(),processes:observed,runner,totalRss:observed.reduce((s,r)=>s+r.rss,runner?.rss??0)};
    this.samples.push(sample);try{this.onSample(sample);}catch(error){this.monitorError=error;}return owned;
  }
  assertRunning() {
    if(this.monitorError)throw this.monitorError;
    for(const root of this.roots)if(root.closed&&!(root.expectedComplete&&root.code===0&&!root.signal))throw Error(`${root.label} exited early (code=${root.code}, signal=${root.signal}, ${root.error?.message??''})`);
  }
  async wait(item,{timeoutMs=60000,signal}={}) {
    const end=performance.now()+timeoutMs;
    while(!item.closed){if(signal?.aborted)throw abortError(signal);if(performance.now()>=end)throw Error(`${item.label} exit timeout (${timeoutMs} ms)`);await delay(50,signal);}
    if(item.error)throw item.error;
    if(item.code!==0||item.signal)throw Error(`${item.label} exited unsuccessfully (code=${item.code}, signal=${item.signal})`);
    return item;
  }
  async #kill(signal) {
    const rows=await this.sample();
    if(this.killOverride){for(const row of rows)await this.killOverride(row,signal);return;}
    if(process.platform==='linux') {
      for(const root of this.roots)if(rows.some(r=>r.group===root.pid)) {
        try{process.kill(-root.pid,signal);}catch(error){if(error.code!=='ESRCH')throw error;}
      }
      for(const old of rows.filter(r=>!this.roots.some(root=>root.pid===r.group))) {
        const current=(await this.snapshot()).find(r=>r.pid===old.pid&&r.born===old.born);
        if(current)try{process.kill(current.pid,signal);}catch(error){if(error.code!=='ESRCH')throw error;}
      }
    }else {
      // Revalidate every identity immediately before signalling; never use taskkill /IM.
      for(const old of rows.reverse()) {
        const current=(await this.snapshot()).find(r=>r.pid===old.pid&&r.born===old.born);
        if(current)try{process.kill(current.pid,signal);}catch(error){if(error.code!=='ESRCH')throw error;}
      }
    }
  }
  async finish({timeoutMs=30000,forceMs=5000,diagnose=async()=>{}}={}) {
    const failures=[];const end=performance.now()+timeoutMs;
    try {
      let remaining=await this.sample();
      while((this.roots.some(r=>!r.closed)||remaining.length)&&performance.now()<end){await delay(50);remaining=await this.sample();}
      // An inventory query can outlive the deadline and return a process which
      // exited while the query was running. Confirm it still exists before
      // classifying cleanup as forced (the signal path revalidates again).
      if(remaining.length&&performance.now()>=end)remaining=await this.sample();
      const forced=remaining.length>0;
      if(forced) {
        failures.push('normal shutdown timed out or left descendants');
        try{await diagnose(remaining);}catch(error){failures.push(`diagnostics: ${error.message}`);}
        await this.#kill('SIGTERM');
        const termEnd=performance.now()+Math.min(forceMs,1000);
        do {remaining=await this.sample();if(!remaining.length)break;await delay(50);}while(performance.now()<termEnd);
        if(remaining.length)await this.#kill('SIGKILL');
        const killEnd=performance.now()+forceMs;
        do {remaining=await this.sample();if(!remaining.length&&this.roots.every(r=>r.closed))break;await delay(50);}while(performance.now()<killEnd);
      }
      for(const r of this.roots)if(r.error||r.code!==0||r.signal||!r.closed)failures.push(`${r.label}: code=${r.code}, signal=${r.signal}, closed=${r.closed}, error=${r.error?.message??''}`);
      if(remaining.length)failures.push(`remaining processes: ${remaining.map(r=>r.pid).join(',')}`);
      if(this.monitorError)failures.push(`monitor: ${this.monitorError.message}`);
      if(failures.length)throw new CleanupError(failures.join('; '),{forced,remaining,roots:this.roots.map(({pid,label,code,signal,closed})=>({pid,label,code,signal,closed}))});
      return {forced:false,remaining:[],roots:this.roots.map(({pid,label,code,signal,closed})=>({pid,label,code,signal,closed}))};
    }catch(error) {
      if(error instanceof CleanupError)throw error;
      // Inventory/diagnostic failures must not bypass cleanup. Direct ChildProcess
      // handles are still ours; when inventory is unavailable we cannot claim that
      // every descendant disappeared, and explicitly fail rather than report zero.
      for(const root of this.roots)if(!root.closed&&root.child.exitCode===null&&root.child.signalCode===null) {
        try {
          if(process.platform==='linux')process.kill(-root.pid,'SIGKILL');
          else root.child.kill('SIGKILL');
        }catch{}
      }
      const deadline=performance.now()+2000;
      while(this.roots.some(r=>!r.closed)&&performance.now()<deadline)await delay(25);
      throw new CleanupError(`Process supervision failed: ${error.message}; descendant inventory is unknown`,{forced:true,remaining:null,inventoryKnown:false});
    }finally{clearInterval(this.timer);this.timer=null;}
  }
}

export async function command(command,args,options={}) {
  const scope=new ProcessScope({onSample:options.onSample,sampleMs:options.sampleMs});
  let failure,item;
  try {item=await scope.start(command,args,options);await scope.wait(item,options);}
  catch(error){
    failure=error;
    if(options.signal?.aborted&&options.ipc&&item?.child.connected&&!item.closed) {
      try {
        item.child.send({type:'abs-e2e-interrupt',signal:options.signal.reason?.message?.includes('SIGTERM')?'SIGTERM':'SIGINT'});
        await scope.wait(item,{timeoutMs:60000});
      }catch(interruption){if(!item.closed)failure=new AggregateError([error,interruption],'Owned runner failed to drain after interrupt');}
    }
  }
  try{await scope.finish({timeoutMs:failure?0:10000});}catch(error){failure=failure?new AggregateError([failure,error],'Command and cleanup failed'):error;}
  if(failure)throw failure;
  return scope.samples;
}
