import test from 'node:test';
import assert from 'node:assert/strict';
import {ProcessScope,CleanupError} from '../lib/process.mjs';
import {executeSession} from '../lib/lifecycle.mjs';
import {delay,until} from '../lib/util.mjs';
const fixture=import.meta.dirname+'/fixtures/process.mjs';

test('restarted root reusing an old PID retains ownership of its new descendants',async()=>{
  const rows=[{pid:123,ppid:0,group:123,born:200,rss:0,peak:0,cpuMs:0},{pid:124,ppid:123,group:123,born:201,rss:0,peak:0,cpuMs:0}];
  const scope=new ProcessScope({snapshot:async()=>rows});
  scope.roots.push({pid:123,identity:100,label:'old',closed:true,started:0,ended:100},{pid:123,identity:200,label:'new',closed:false,started:200});
  scope.known.set('123:100',{...rows[0],born:100,label:'old'});scope.known.set('123:200',{...rows[0],label:'new'});
  assert.equal((await scope.sample()).find(row=>row.pid===124).label,'new');
});

test('slow stale inventory is revalidated before claiming forced termination',async()=>{
  let queries=0,kills=0;
  const scope=new ProcessScope({snapshot:async()=>{await delay(10);return ++queries===1?[{pid:123,ppid:0,born:456,rss:0,peak:0,cpuMs:0}]:[];},kill:async()=>{kills++;}});
  scope.roots.push({pid:123,identity:456,label:'already exited',closed:true,code:0,signal:null});
  scope.known.set('123:456',{pid:123,born:456,label:'already exited'});
  const result=await scope.finish({timeoutMs:1});
  assert.equal(result.forced,false);assert.deepEqual(result.remaining,[]);assert.equal(kills,0);
});

test('failed process spawn is a failure, not an empty successful run',async()=>{
  const scope=new ProcessScope();
  await assert.rejects(scope.start('abs-e2e-command-does-not-exist-714',[]));
  await assert.rejects(scope.finish({timeoutMs:100}),CleanupError);
});
test('normal exit is observed, including its code',async()=>{
  const scope=new ProcessScope();const child=await scope.start(process.execPath,[fixture,'idle']);
  child.child.stdin.write('stop\n');await scope.wait(child,{timeoutMs:3000});
  assert.equal((await scope.finish({timeoutMs:100})).forced,false);
});
test('nonzero process exit fails cleanup even if no processes remain',async()=>{
  const scope=new ProcessScope();const child=await scope.start(process.execPath,[fixture,'exit']);
  await assert.rejects(scope.wait(child,{timeoutMs:3000}),/unsuccessfully/);
  await assert.rejects(scope.finish({timeoutMs:100}),CleanupError);
});
test('normally exiting descendant gets its shutdown deadline after parent exits',async()=>{
  const scope=new ProcessScope();const parent=await scope.start(process.execPath,[fixture,'delayed-parent']);
  await until(async()=>(await scope.sample()).some(p=>p.ppid===parent.pid),{timeoutMs:5000});
  parent.child.stdin.write('stop\n');await scope.wait(parent,{timeoutMs:3000});
  assert.equal((await scope.finish({timeoutMs:6000})).forced,false);
});
test('hung process requires forced termination and cannot pass',async()=>{
  const scope=new ProcessScope();const child=await scope.start(process.execPath,[fixture,'ignore']);
  await assert.rejects(scope.finish({timeoutMs:50,forceMs:1000}),e=>e instanceof CleanupError&&e.details.forced&&e.details.remaining.length===0);
  assert(child.closed);
});
test('orphan descendant is detected; an unrelated process is preserved',async()=>{
  const other=new ProcessScope();const bystander=await other.start(process.execPath,[fixture,'idle']);
  const scope=new ProcessScope();
  try {
    const parent=await scope.start(process.execPath,[fixture,'orphan']);
    await until(async()=>{const rows=await scope.sample();return rows.some(p=>p.ppid===parent.pid);},{timeoutMs:5000,label:'orphan fixture child'});
    parent.child.stdin.write('stop\n');await scope.wait(parent,{timeoutMs:3000});
    await assert.rejects(scope.finish({timeoutMs:50,forceMs:1000}),e=>e.details.forced);
    assert(!bystander.closed);assert.equal(process.kill(bystander.pid,0),true);
  } finally {bystander.child.stdin.write('stop\n');await other.finish({timeoutMs:3000});}
});
test('unremovable residual process is reported explicitly',async()=>{
  const scope=new ProcessScope({snapshot:async()=>[{pid:10,ppid:1,born:42,rss:1,peak:1,cpuMs:0},{pid:11,ppid:10,born:43,rss:1,peak:1,cpuMs:0}],kill:async()=>{}});
  scope.known.set('10:42',{pid:10,born:42,label:'fake'});
  await assert.rejects(scope.finish({timeoutMs:0,forceMs:50}),e=>e.details.remaining.some(p=>p.pid===11));
});
test('PID reuse cannot select an unrelated process for termination',async()=>{
  let signalled=false;
  const scope=new ProcessScope({snapshot:async()=>[{pid:10,ppid:1,born:99,rss:1,peak:1,cpuMs:0}],kill:async()=>{signalled=true;}});
  scope.known.set('10:42',{pid:10,born:42,label:'old'});
  await scope.finish({timeoutMs:0});assert.equal(signalled,false);
});
test('inventory failure still terminates the owned root and cannot claim clean descendants',async()=>{
  let fail=false;const {processSnapshot}=await import('../lib/process.mjs');
  const scope=new ProcessScope({snapshot:()=>fail?Promise.reject(Error('inventory unavailable')):processSnapshot()});
  const child=await scope.start(process.execPath,[fixture,'idle']);fail=true;
  await assert.rejects(scope.finish({timeoutMs:0}),e=>e.details.inventoryKnown===false&&e.details.remaining===null);
  assert(child.closed);
});
test('assertion failure survives successful cleanup',async()=>{
  const scope=new ProcessScope();
  const result=await executeSession({scope,body:async()=>assert.equal(1,2)});
  assert.equal(result.ok,false);assert.equal(result.errors[0].name,'AssertionError');
});
test('runner cancellation drains owned children and remains failed',async()=>{
  const scope=new ProcessScope();const controller=new AbortController();let child;
  const result=await executeSession({scope,signal:controller.signal,cleanupMs:3000,
    body:async()=>{child=await scope.start(process.execPath,[fixture,'idle']);controller.abort(Error('interrupted'));await delay(1000,controller.signal);},
    stop:async()=>{child?.child.stdin.write('stop\n');}});
  assert.equal(result.ok,false);assert.equal(result.interrupted,true);assert(child.closed);
});
test('interrupt during shutdown cannot produce a successful result',async()=>{
  const controller=new AbortController();const scope=new ProcessScope();
  const result=await executeSession({scope,signal:controller.signal,body:async()=>0,stop:async()=>controller.abort(Error('late interrupt'))});
  assert.equal(result.ok,false);assert.equal(result.interrupted,true);
});
