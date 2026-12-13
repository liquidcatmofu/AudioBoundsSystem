import assert from 'node:assert/strict';
import {libraryAcceptance, verifyLibraryRestart} from './library.mjs';
import {minimalScenario} from './minimal.mjs';
import {harness,verifyEnvironment} from './support.mjs';
import {attemptBreak} from '../lib/actions.mjs';

const speaker={x:0,y:-60,z:0},controller={x:3,y:-60,z:0};
const targets=[['speaker',speaker],['controller',controller]];
function semantic(state){return {organizations:state.organizations,memberships:state.memberships,ownershipTransfers:state.ownershipTransfers};}

export async function authorizationScenario(context) {
  const h=harness(context);
  await h.check('speaker-placement-configuration-denial-and-grant',()=>minimalScenario(context));
  await verifyEnvironment(h);
  await h.command('abs organization member set orga PlayerOne MANAGER');
  await h.command('abs organization member remove orga PlayerTwo');
  await h.check('controller-normal-placement-and-configuration',async()=>{
    await h.command('give PlayerOne abs:audio_controller');
    await h.wait(async()=>((await h.a.call('player')).inventory??[]).some(i=>i.item==='abs:audio_controller'),'controller inventory');
    await h.a.call('selectItem',{item:'abs:audio_controller'});await h.a.call('useOn',{x:3,y:-61,z:0,face:'up'});
    await h.server.call('waitFor',{condition:'block:3,-60,0=abs:audio_controller',timeoutTicks:100});
    assert((await h.block(controller)).blockEntity.nbt.includes('OrganizationId:"orga"'));
    await h.save(h.a,controller,'Phase3Controller');
  });
  await h.check('controller-other-player-GUI-and-break-denied',async()=>{
    const before=await h.block(controller);await h.open(h.b,controller,false);await h.b.call('screenshot',{name:'controller-denied',maxSize:960});await h.b.call('closeScreen');
    await attemptBreak(h.b,controller,{allowProtected:true});await h.server.call('waitFor',{condition:'ticks:10',timeoutTicks:30});assert.deepEqual(await h.block(controller),before);
  });
  for(const [name,pos] of targets) {
    const original=(await h.block(pos)).blockEntity.nbt;
    async function request() {
      const screen=await h.transferScreen(h.a,pos,true);const field=screen.widgets.filter(w=>w.type==='textbox')[0];
      await h.edit(h.a,field.id,'PlayerTwo');await h.click(h.a,w=>w.text==='移転を依頼','request transfer');
      const pending=await h.wait(async()=>{const state=await h.state();return state.ownershipTransfers.find(t=>t.status==='PENDING');},'persisted pending transfer');
      return pending.requestId;
    }
    await h.check(`${name}-transfer-request-and-cancel`,async()=>{
      const id=await request();await h.click(h.a,w=>w.text==='取消','cancel transfer');
      await h.wait(async()=>(await h.state()).ownershipTransfers.some(t=>t.requestId===id&&t.status==='CANCELLED'),'cancelled transfer');
      assert.equal((await h.block(pos)).blockEntity.nbt,original);await h.a.call('closeScreen');
    });
    let id;
    await h.check(`${name}-invalid-accept-rejected-on-server`,async()=>{
      id=await request();const screen=await h.a.call('snapshot');assert(screen.widgets.some(w=>w.text==='承認'&&!w.active));
      await h.a.call('closeScreen');
      const response=await h.playerCommand(h.a,`abs ownership transfer accept ${id}`);
      assert(response.output.some(s=>s.text?.includes('操作が拒否されました')),JSON.stringify(response));
      assert((await h.state()).ownershipTransfers.some(t=>t.requestId===id&&t.status==='PENDING'));
      assert.equal((await h.block(pos)).blockEntity.nbt,original);h.record({serverRejection:{object:name,requestId:id,response}});
    });
    await h.check(`${name}-rightful-GUI-accept`,async()=>{
      await h.transferScreen(h.b,pos,false);await h.click(h.b,w=>w.text==='承認','rightful accept');
      await h.wait(async()=>(await h.state()).ownershipTransfers.some(t=>t.requestId===id&&t.status==='COMPLETED'),'completed transfer');
      await h.b.call('closeScreen');const now=(await h.block(pos)).blockEntity.nbt;
      assert(now.includes('PERSONAL'));assert(!now.includes('OrganizationId:"orga"'));assert.notEqual(now,original);
      assert.equal(now.match(/WorldObjectId:\[I;[^\]]+\]/)?.[0],original.match(/WorldObjectId:\[I;[^\]]+\]/)?.[0]);
      assert.equal(Number(now.match(/OwnershipRevision:(\d+)L/)[1]),Number(original.match(/OwnershipRevision:(\d+)L/)[1])+1);
    });
    await h.check(`${name}-old-owner-denied-new-owner-configures`,async()=>{
      await h.open(h.a,pos,false);await h.a.call('closeScreen');
      const before=await h.block(pos);await attemptBreak(h.a,pos,{allowProtected:true});await h.server.call('waitFor',{condition:'ticks:10',timeoutTicks:30});assert.deepEqual(await h.block(pos),before);
      await h.save(h.b,pos,name==='speaker'?13:'TransferredController');
      const players=(await h.server.call('players')).players;assert.equal(players.length,2);assert(players.every(p=>!p.op));
    });
  }
  const library = context.persistence ? await libraryAcceptance(context) : undefined;
  const blocks={};for(const [name,pos] of targets)blocks[name]=(await h.block(pos)).blockEntity.nbt;
  const expected={blocks,library,management:semantic(await h.state())};h.record({persistenceExpected:expected});return expected;
}

export async function persistenceScenario(context,expected) {
  const h=harness(context);
  for(const client of context.order==='ba'?[h.b,h.a]:[h.a,h.b])await client.call('connect',{address:'127.0.0.1:25665'},{timeoutMs:45000});
  await h.check('restart-preserves-NBT-ownership-organizations-and-transfers',async()=>{
    for(const [name,pos] of targets)assert.equal((await h.block(pos)).blockEntity.nbt,expected.blocks[name]);
    assert.deepEqual(semantic(await h.state()),expected.management);
    const players=(await h.server.call('players')).players;assert.equal(players.length,2);assert(players.every(p=>!p.op));
  });
  await verifyEnvironment(h);
  for(const [name,pos] of targets)await h.check(`${name}-reconnected-client-permissions-and-save`,async()=>{
    await h.open(h.a,pos,false);await h.a.call('closeScreen');
    const before=await h.block(pos);await attemptBreak(h.a,pos,{allowProtected:true});await h.server.call('waitFor',{condition:'ticks:10',timeoutTicks:30});assert.deepEqual(await h.block(pos),before);
    await h.save(h.b,pos,name==='speaker'?15:'AfterRestartController');
  });
  for(const [name,pos] of targets)await h.check(`${name}-new-owner-normal-break-succeeds`,async()=>{
    await attemptBreak(h.b,pos);await h.server.call('waitFor',{condition:`block:${pos.x},${pos.y},${pos.z}=minecraft:air`,timeoutTicks:100});assert.equal((await h.block(pos)).id,'minecraft:air');
  });
  await verifyLibraryRestart(context,expected.library);
  return {restored:true};
}
