import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import {join} from 'node:path';
import {root, hash} from '../lib/util.mjs';
import {harness} from './support.mjs';
import {openWebUi,ownedRoot} from './web-session.mjs';
import {observe} from './audio-observation.mjs';

const all = ['READ','WRITE','CONFIGURE'];
const headers = {'Content-Type':'application/json','X-ABS-CSRF':'1'};
async function call(web, path, method='GET', body, expected=200) {
  const response = await web.request('/api/library'+path,{method,headers,body:JSON.stringify(body)});
  assert.equal(response.status,expected,method+' '+path+' returned '+response.status);
  if (expected < 300) return response.json();
}
async function permissions(web,id,organization,others) {
  const path = '/'+id+'/permissions';
  const {revision} = await call(web,path);
  await call(web,path,'PATCH',{revision,organization,others,confirmOthersConfigure:true,confirmSelfLoss:true});
}
async function propose(web,id,kind,target,status=200) {
  const {revision} = await call(web,'/'+id+'/permissions');
  const result = await call(web,'/'+id+'/changes','POST',{kind,target,revision,minutes:5},status);
  return result && '/'+id+'/changes/'+result.request;
}
const commit = (web,path,status) => call(web,path+'/commit','POST',{},status);
async function upload(web,id,name) {
  const response = await web.request('/api/library/'+id+'/audio',{method:'POST',timeoutMs:70000,
    headers:{'X-ABS-CSRF':'1','X-Filename':name+'.ogg'},
    body:await readFile(join(root,'e2e/fixtures/audio',name+'.ogg'))});
  assert.equal(response.status,201);
  return response.json();
}
async function sessions(context,h) {
  const players=(await h.server.call('players')).players;
  assert.equal(players.length,2);
  assert(players.every(p=>!p.op));
  const one=players.find(p=>p.name==='PlayerOne').uuid, two=players.find(p=>p.name==='PlayerTwo').uuid;
  const a=await openWebUi(h,context.clientDirs.a);
  const b=await openWebUi(h,context.clientDirs.b,undefined,h.b);
  return {one,two,a,b};
}

export async function libraryAcceptance(context) {
  const h=harness(context);
  const {one,two,a,b}=await sessions(context,h);
  const folder=await ownedRoot(a,one), original=await ownedRoot(b,two);
  const id=folder.id, base='/'+id;
  const child = (parentId,displayName) => call(a,'','POST',{parentId,displayName},201);
  const short=await upload(a,id,'alternate'), long=await upload(a,id,'long');
  const ref=entry=>'lib:'+id+'/audio/'+entry.id;
  const audio=base+'/audio/'+short.id;
  await h.check('library-private-ancestry-copy-and-independent-rights',async()=>{
    assert.equal(folder.accessClass,'OWNER');
    assert.deepEqual(folder.permissions,all);
    await call(b,audio,'GET',undefined,404);
    await call(b,audio+'/preview','GET',undefined,404);
    const parent=await child(id,'PrivateAncestor');
    await permissions(a,parent.id,[],['READ']);
    const leaf=await child(parent.id,'VisibleDescendant');
    await permissions(a,parent.id,[],[]);
    const visible=await call(b,'');
    assert(visible.some(f=>f.id===leaf.id && !f.parentId && !f.root));
    assert(!JSON.stringify(visible).includes(parent.id));
    assert(!visible.some(f=>f.id===id));
    const path='/'+leaf.id;
    await call(b,path,'PATCH',{displayName:'denied'},404);
    await permissions(a,leaf.id,[],['WRITE']);
    const ack=await call(b,path,'PATCH',{displayName:'WriteOnly'});
    assert.deepEqual(ack,{ok:true});
    await call(b,path,'GET',undefined,404);
    const uploaded=await upload(b,leaf.id,'alternate');
    assert.deepEqual(uploaded,{ok:true});
    const [entry]=await call(a,path+'/audio');
    await permissions(a,leaf.id,[],['CONFIGURE']);
    await call(b,path+'/audio','GET',undefined,404);
    const projection=await call(b,path+'/permissions');
    assert.deepEqual(Object.keys(projection).sort(),['accessClass','organization','others','permissions','revision']);
    await call(b,path+'/audio/'+entry.id,'DELETE',{},200);
    await permissions(b,leaf.id,[],[]);
    assert.equal((await call(a,path)).ownerUuid,one);
    await call(b,path+'/permissions','GET',undefined,404);
  });

  await h.check('library-membership-and-exclusive-organization-class',async()=>{
    await propose(a,id,'LINK','orgb',404);
    await permissions(a,id,all,['READ']);
    const link=await propose(a,id,'LINK','orga');
    assert.equal((await commit(a,link)).status,'COMPLETE');
    const linked=await call(a,base);
    assert.deepEqual(linked.organization,[]);
    assert.deepEqual(linked.others,['READ']);
    assert.equal((await call(b,base)).accessClass,'OTHERS');
    for (const role of ['VIEWER','MANAGER']) {
      await h.command('abs organization member set orga PlayerTwo '+role);
      await call(b,audio,'GET',undefined,404);
      await call(b,base+'/permissions','GET',undefined,404);
      await permissions(a,id,['READ'],all);
      assert.equal((await call(b,base)).accessClass,'ORGANIZATION');
      await call(b,audio,'PATCH',{displayName:'denied'},404);
      await call(b,base+'/permissions','GET',undefined,404);
      await permissions(a,id,[],['READ']);
    }
    await h.command('abs organization member remove orga PlayerTwo');
    assert.equal((await call(b,base)).accessClass,'OTHERS');
    await permissions(a,id,['READ'],[]);
  });

  await h.check('library-op-cannot-lend-read-to-personal-speaker',async()=>{
    const pos={x:0,y:-60,z:0};
    const before=(await h.block(pos)).blockEntity.nbt;
    await h.command('op PlayerOne');
    try {
      const response=await a.request('/api/blocks/speakers/assign',{method:'POST',headers,
        body:JSON.stringify({...pos,dim:'minecraft:overworld',audioRef:ref(short)})});
      assert.equal(response.status,403);
      assert.equal((await h.block(pos)).blockEntity.nbt,before);
    } finally { await h.command('deop PlayerOne'); }
  });

  await h.check('library-organization-loop-and-controller-public-target',async()=>{
    const org='WorldObjectOwner:{Kind:"ORGANIZATION",OrganizationId:"orga"},OwnershipRevision:0L';
    const state=x=>observe(h.serverDir,h.wait,'audio',{dimension:'minecraft:overworld',x,y:-60,z:4});
    const signal=(x,on)=>h.command('setblock '+x+' -60 5 minecraft:'+(on?'redstone_block':'air'));
    const untilSilent=async(x,started)=>{
      await h.wait(async()=>{
        const current=await state(x);
        if (current.playing) assert.equal(current.startedAtNanos,started.startedAtNanos);
        return current.gameTick>=started.gameTick+started.remainingTicks+12 && !current.playing;
      },'expired interval cannot loop or advance');
    };
    await h.command('setblock 1 -60 4 abs:speaker{WorldObjectId:[I;0,0,0,81],'+org+',AudioFile:"'+ref(short)+'",RedstoneMode:"LEVEL"}');
    await signal(1,true);
    const first=await state(1);
    assert(first.playing && first.content===ref(short));
    await permissions(a,id,[],[]);
    assert((await state(1)).playing);
    await untilSilent(1,first);
    await signal(1,false);
    await permissions(a,id,['READ'],[]);
    const sequence=await call(a,base+'/sequences','POST',{displayName:'Two steps',
      steps:[{audioRef:ref(short)},{audioRef:ref(long)}]},201);
    await h.command('setblock 4 -60 4 abs:speaker{WorldObjectId:[I;0,0,0,82],WorldObjectOwner:{Kind:"PUBLIC"},OwnershipRevision:0L}');
    await h.command('setblock 6 -60 4 abs:audio_controller{WorldObjectId:[I;0,0,0,83],'+org+
      ',TargetSpeakers:[{X:-2,Y:0,Z:0}],RedstoneMode:"PULSE",RedstoneQueues:{"15":["lib:'+id+'/sequence/'+sequence.id+'"]}}');
    await signal(6,true);
    assert(!(await state(4)).playing);
    await signal(6,false);
    await permissions(a,id,['READ'],['READ']);
    await signal(6,true);
    const step=await state(4);
    assert(step.playing && step.content===ref(short));
    await permissions(a,id,['READ'],[]);
    assert((await state(4)).playing);
    await untilSilent(4,step);
    await signal(6,false);
  });

  return h.check('library-bilateral-root-transfer-and-independent-root-creation',async()=>{
    const path=await propose(a,id,'TRANSFER',two);
    await call(b,path+'/approve','POST',{});
    await commit(a,path,404);
    await call(a,path+'/approve','POST',{});
    assert.equal((await commit(a,path)).status,'COMPLETE');
    const roots=(await call(b,'')).filter(f=>f.root && f.ownerUuid===two);
    assert.deepEqual(roots.map(f=>f.id).sort(),[original.id,id].sort());
    const next=await ownedRoot(a,one);
    assert.notEqual(next.id,id);
    assert.equal((await call(b,audio)).contentHash,short.contentHash);
    const state=await h.state();
    const audit=state.auditEvents.filter(event=>event.targetId===path.split('/').at(-1));
    assert.deepEqual(audit.map(event=>event.action),['library.propose','library.approve','library.approve','library.decide','library.applied']);
    return {id,next:next.id,original:original.id,ref:ref(short),contentHash:short.contentHash,audit};
  });
}

export async function verifyLibraryRestart(context,expected) {
  const h=harness(context);
  await h.check('library-restart-preserves-roots-reference-rights-and-audit',async()=>{
    const {one,two,a,b}=await sessions(context,h);
    assert.equal((await ownedRoot(a,one)).id,expected.next);
    const roots=(await call(b,'')).filter(f=>f.root && f.ownerUuid===two);
    assert.deepEqual(roots.map(f=>f.id).sort(),[expected.original,expected.id].sort());
    const transferred=roots.find(f=>f.id===expected.id);
    assert.deepEqual(transferred.organization,['READ']);
    assert.deepEqual(transferred.others,[]);
    const response=await b.request('/api/library/'+expected.ref.slice(4)+'/preview');
    assert.equal(response.status,200);
    assert.equal(hash(new Uint8Array(await response.arrayBuffer())),expected.contentHash);
    const audit=(await h.state()).auditEvents.filter(event=>event.targetId===expected.audit[0].targetId);
    assert.deepEqual(audit,expected.audit);
  });
}
