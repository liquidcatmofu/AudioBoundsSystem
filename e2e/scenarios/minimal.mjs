import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {until} from '../lib/util.mjs';
import {attemptBreak} from '../lib/actions.mjs';

function offlineUuid(name) {
  const b=createHash('md5').update(`OfflinePlayer:${name}`).digest();b[6]=(b[6]&15)|48;b[8]=(b[8]&63)|128;
  const h=b.toString('hex');return `${h.slice(0,8)}-${h.slice(8,12)}-${h.slice(12,16)}-${h.slice(16,20)}-${h.slice(20)}`;
}
function numericOutput(result) {
  const text=result.output?.find(s=>/:\s*-?\d+(?:\.\d+)?[df]?$/.test(s));
  if(!text)throw Error(`Not a numeric NBT observation: ${JSON.stringify(result)}`);
  return Number(text.match(/:\s*(-?\d+(?:\.\d+)?)[df]?$/)[1]);
}
function clientRadius(block) {
  const bounds=block.blockEntity?.nbt?.match(/(?:^|[,{])Bounds:\{([^{}]*)\}/)?.[1];
  return Number(bounds?.match(/(?:^|,)Radius:([\d.]+)d(?:,|$)/)?.[1]);
}

export async function minimalScenario({server,a,b,signal,record,assertRunning,order='ab'}) {
  const wait=(fn,label)=>until(async()=>{assertRunning();return fn();},{signal,timeoutMs:15000,label});
  const command=async(command)=>{const r=await server.call('command',{command,ticks:2});assert.equal(r.success,true,JSON.stringify(r));return r;};
  // No game-connection retries. A failed first connection remains a failed run.
  for(const client of order==='ab'?[a,b]:[b,a])await client.call('connect',{address:'127.0.0.1:25665'},{timeoutMs:45000});
  const checkPlayers=async()=>{
    const players=(await server.call('players')).players;assert.equal(players.length,2);
    for(const name of ['PlayerOne','PlayerTwo']){const p=players.find(p=>p.name===name);assert(p);assert.equal(p.uuid,offlineUuid(name));assert.equal(p.op,false);}
    assert.notEqual(players[0].uuid,players[1].uuid);return players;
  };
  record({milestone:'two-non-op-players',players:await checkPlayers()});
  for(const rule of ['doMobSpawning false','doDaylightCycle false','doWeatherCycle false','doFireTick false','doPatrolSpawning false','doTraderSpawning false','doInsomnia false','randomTickSpeed 0','keepInventory true'])await command(`gamerule ${rule}`);
  await command('time set noon');await command('weather clear');
  await command('abs organization create orga Organization A');await command('abs organization create orgb Organization B');
  await command('abs organization member set orga PlayerOne BUILDER');await command('abs organization member set orgb PlayerTwo VIEWER');
  await command('tp PlayerOne 1.5 -60 2.5');await command('tp PlayerTwo 2.5 -60 2.5');
  await command('give PlayerOne abs:speaker');
  await wait(async()=>((await a.call('player')).inventory??[]).some(item=>item.item==='abs:speaker'),'speaker inventory sync');
  await a.call('command',{command:'abs ownership place organization orga'});
  await checkPlayers();await a.call('selectItem',{item:'abs:speaker'});
  await a.call('useOn',{x:0,y:-61,z:0,face:'up'});
  await server.call('waitFor',{condition:'block:0,-60,0=abs:speaker',timeoutTicks:100});
  assert.equal((await server.call('block',{x:0,y:-60,z:0})).id,'abs:speaker');
  const owner=await command('data get block 0 -60 0 WorldObjectOwner.OrganizationId');assert(owner.output.some(x=>/:\s*"orga"$/.test(x)));
  const object=await command('data get block 0 -60 0 WorldObjectId');assert(object.output.some(x=>/\[I;\s*-?\d+,\s*-?\d+,\s*-?\d+,\s*-?\d+\]$/.test(x)));
  const block=()=>server.call('block',{x:0,y:-60,z:0});
  const radius=()=>command('data get block 0 -60 0 Bounds.Radius').then(numericOutput);
  async function open(client,active) {
    await client.call('useOn',{x:0,y:-60,z:0,face:'south'});
    return wait(async()=>{const s=await client.call('snapshot');return s.screen?.simpleName==='SpeakerConfigScreen'&&s.widgets.some(w=>w.text==='Save'&&w.active===active)?s:false;},`GUI access active=${active}`);
  }
  async function save(client,value) {
    const snap=await open(client,true);assert.equal(snap.guiWidth,480);assert.equal(snap.guiHeight,270);assert.equal(snap.guiScale,2);
    const edit=snap.widgets.filter(w=>w.type==='textbox')[1];assert(edit?.visible);
    await client.call('clickWidget',{id:edit.id});await client.call('key',{key:'a',modifiers:['ctrl']});await client.call('type',{text:String(value)});
    const scrolled=await wait(async()=>{await client.call('scroll',{amount:-1,x:snap.guiWidth/2,y:snap.guiHeight/2});const s=await client.call('snapshot');return s.widgets.some(w=>w.text==='Save'&&w.active&&w.visible)?s:false;},'visible Save widget');
    await client.call('clickWidget',{id:scrolled.widgets.find(w=>w.text==='Save').id});
    await wait(async()=>(await radius())===value,'authoritative saved radius');
    await wait(async()=>(await client.call('snapshot')).screen===null,'SAVE result closes GUI');
    await wait(async()=>clientRadius(await client.call('block',{x:0,y:-60,z:0,source:'client'}))===value,'client block-entity sync');
  }
  await save(a,9);
  const reopened=await open(a,true);assert(reopened.widgets.some(w=>w.type==='textbox'&&Number(w.text)===9));
  await a.call('screenshot',{name:'saved-radius-9',maxSize:960});await a.call('closeScreen');
  const actual=await radius();assert.throws(()=>assert.equal(actual,8));record({milestone:'incorrect-expectation-failed',actual,incorrect:8});
  const before=(await block()).blockEntity;await checkPlayers();
  const denied=await open(b,false);assert(denied.widgets.some(w=>w.text==='Save'&&!w.active));
  await b.call('screenshot',{name:'save-denied',maxSize:960});await b.call('closeScreen');
  await attemptBreak(b,{x:0,y:-60,z:0},{allowProtected:true});await server.call('waitFor',{condition:'ticks:10',timeoutTicks:30});
  assert.equal((await block()).id,'abs:speaker');assert.deepEqual((await block()).blockEntity,before);
  record({milestone:'other-player-configuration-and-break-denied'});
  await command('abs organization member set orga PlayerTwo BUILDER');await checkPlayers();await save(b,11);
  assert.deepEqual((await command('data get block 0 -60 0 WorldObjectId')).output,object.output);
  assert.deepEqual((await command('data get block 0 -60 0 WorldObjectOwner.OrganizationId')).output,owner.output);
  record({milestone:'granted-non-op-player-save-succeeded',radius:11});
  return {players:await checkPlayers(),radius:await radius(),serverBlock:await block()};
}
