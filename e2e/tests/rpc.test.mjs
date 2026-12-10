import test from 'node:test';
import assert from 'node:assert/strict';
import {RpcClient,assertGameIdentity} from '../lib/rpc.mjs';
import {rpcServer} from './fixtures/rpc-server.mjs';

test('RPC control rejects a different game directory, exited process and reused PID',()=>{
  const managed={pid:123,identity:456,closed:false};const rows=[{pid:123,born:456}];
  assert.doesNotThrow(()=>assertGameIdentity({pid:123,gameDir:'.'},managed,'.',rows));
  for(const [status,root,owned] of [
    [{pid:124,gameDir:'.'},managed,rows],
    [{pid:123,gameDir:'other'},managed,rows],
    [{pid:123},managed,rows],
    [{pid:123,gameDir:'.'},{...managed,closed:true},rows],
    [{pid:123,gameDir:'.'},managed,[{pid:123,born:789}]],
    [{pid:123,gameDir:'.'},managed,[]],
  ])assert.throws(()=>assertGameIdentity(status,root,'.',owned),{kind:'identity'});
});

async function withServer(t,handler,options={}) {
  const server=await rpcServer(handler);t.after(()=>server.close());
  const client=await RpcClient.connect(server.port,{timeoutMs:100,...options});t.after(()=>client.close());return client;
}
test('matches out-of-order concurrent replies by id',async t=>{
  let first;const rpc=await withServer(t,(r,send)=>{if(!first)first=r;else{send({id:r.id,result:'second'});send({id:first.id,result:'first'});}});
  assert.deepEqual(await Promise.all([rpc.call('one'),rpc.call('two')]),['first','second']);
});
test('RPC timeout rejects every pending call and poisons the connection',async t=>{
  const rpc=await withServer(t,()=>{});
  const results=await Promise.allSettled([rpc.call('one'),rpc.call('two')]);
  assert(results.every(r=>r.status==='rejected'&&r.reason.kind==='timeout'));
  await assert.rejects(rpc.call('three'),{kind:'timeout'});
});
test('disconnect rejects immediately instead of waiting for timeout',async t=>{
  const rpc=await withServer(t,(_r,_send,s)=>s.destroy(),{timeoutMs:5000});
  await assert.rejects(rpc.call('one'),e=>['disconnect','transport'].includes(e.kind));
});
for(const [label,reply] of Object.entries({json:'{',id:{id:999,result:0},missing:{id:1},both:{id:1,result:0,error:{message:'x'}},error:{id:1,error:{message:4}},array:[]})) {
  test(`invalid RPC ${label} rejects pending call`,async t=>{
    const rpc=await withServer(t,(_r,send)=>send(reply));await assert.rejects(rpc.call('one'),{kind:'protocol'});
  });
}
test('remote failure is distinct from malformed data',async t=>{
  const rpc=await withServer(t,(r,send)=>send({id:r.id,error:{message:'permission denied',type:'Denied'}}));
  await assert.rejects(rpc.call('one'),e=>e.kind==='remote'&&e.remote.type==='Denied');
});
test('interruption cancels pending RPC',async t=>{
  const c=new AbortController();const rpc=await withServer(t,()=>{},{signal:c.signal});
  const call=rpc.call('one');c.abort(Error('test interrupt'));await assert.rejects(call,/test interrupt/);
});
test('recording failure cannot leave an unresolved promise',async t=>{
  const rpc=await withServer(t,(r,send)=>send({id:r.id,result:0}),{onRecord:r=>{if(r.direction==='response')throw Error('disk full');}});
  await assert.rejects(rpc.call('one'),/disk full/);
});
