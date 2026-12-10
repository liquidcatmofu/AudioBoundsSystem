import assert from 'node:assert/strict';
import {readFile,writeFile,mkdir} from 'node:fs/promises';
import {join} from 'node:path';
import {randomUUID} from 'node:crypto';
import {until,writeJson} from '../lib/util.mjs';

export const rules={doMobSpawning:false,doDaylightCycle:false,doWeatherCycle:false,doFireTick:false,doPatrolSpawning:false,doTraderSpawning:false,doInsomnia:false,randomTickSpeed:0,keepInventory:true};
export async function installWorldFiles(serverDir) {
  const pack=join(serverDir,'world/datapacks/abs_e2e');await mkdir(join(pack,'data/abs_e2e/predicates'),{recursive:true});
  await writeJson(join(pack,'pack.mcmeta'),{pack:{pack_format:15,description:'ABS E2E read-only weather predicate'}});
  await writeJson(join(pack,'data/abs_e2e/predicates/clear.json'),{condition:'minecraft:weather_check',raining:false,thundering:false});
}
export function harness({server,a,b,signal,record,assertRunning,serverDir,clientDirs}) {
  const wait=(fn,label)=>until(async()=>{assertRunning();return fn();},{signal,timeoutMs:15000,label});
  const command=async text=>{const r=await server.call('command',{command:text,ticks:2});assert.equal(r.success,true,JSON.stringify(r));return r;};
  const state=async()=>JSON.parse(await readFile(join(serverDir,'world/abs_speech/management-state.json'),'utf8'));
  const block=pos=>server.call('block',pos);
  const playerCommand=(client,text)=>client.call('command',{command:text,ticks:20});
  async function check(name,body){record({testCase:name,state:'started'});try{const value=await body();record({testCase:name,state:'passed'});return value;}catch(error){record({testCase:name,state:'failed',error:error.message});throw error;}}
  async function widget(client,predicate,label){return wait(async()=>{const s=await client.call('snapshot');const w=s.widgets.find(w=>predicate(w)&&w.visible&&w.active);return w?{screen:s,widget:w}:false;},label);}
  async function click(client,predicate,label){const hit=await widget(client,predicate,label);await client.call('clickWidget',{id:hit.widget.id});return hit;}
  async function edit(client,id,text){await client.call('clickWidget',{id});await client.call('key',{key:'a',modifiers:['ctrl']});await client.call('type',{text:String(text)});}
  async function clientObservation(client) {
    const dir=clientDirs[client===a?'a':'b'],nonce=randomUUID();await writeFile(join(dir,'runtime-probe.request'),nonce);
    return wait(async()=>{try{const p=JSON.parse(await readFile(join(dir,'runtime-probe.json'),'utf8'));if(p.nonce!==nonce)return false;assert(!p.error,JSON.stringify(p));return p;}catch(error){if(error.code==='ENOENT'||error instanceof SyntaxError)return false;throw error;}},'read-only client observation');
  }
  async function closeScreens(client) {
    for(let depth=0;depth<8;depth++){if((await client.call('snapshot')).screen===null)return;await client.call('closeScreen');}
    throw Error('GUI parent chain did not return to the world');
  }
  async function open(client,pos,active){await closeScreens(client);await client.call('useOn',{...pos,face:'south'});return wait(async()=>{const s=await client.call('snapshot');if(!s.widgets.some(w=>w.text==='Save'&&w.active===active))return false;const observed=await clientObservation(client);return observed.accessReady&&observed.canConfigure===active&&observed.screen===s.screen.simpleName?s:false;},`received GUI access active=${active}`);}
  async function visible(client,text){return wait(async()=>{let s=await client.call('snapshot');const w=s.widgets.find(w=>w.text===text&&w.visible);if(w)return w;await client.call('scroll',{amount:-1,x:s.guiWidth/2,y:s.guiHeight/2});return false;},`visible ${text}`);}
  async function save(client,pos,value) {
    const before=await open(client,pos,true);const controller=before.screen.simpleName==='AudioControllerConfigScreen';
    const fields=before.widgets.filter(w=>w.type==='textbox');await edit(client,fields[controller?0:1].id,value);
    const save=await visible(client,'Save');assert(save.active);await client.call('clickWidget',{id:save.id});
    await wait(async()=>(await client.call('snapshot')).screen===null,'configuration save response');
    await wait(async()=>{const nbt=(await block(pos)).blockEntity.nbt;return controller?nbt.includes(`ControllerId:"${value}"`):new RegExp(`Radius:${value}\\.0d`).test(nbt);},'authoritative configuration');
    await wait(async()=>{const nbt=(await client.call('block',{...pos,source:'client'})).blockEntity?.nbt??'';return controller?nbt.includes(`ControllerId:"${value}"`):new RegExp(`Radius:${value}\\.0d`).test(nbt);},'client NBT synchronization');
    const reopened=await open(client,pos,true);assert(reopened.widgets.some(w=>w.type==='textbox'&&w.text===String(controller?value:Number(value).toFixed(1))));await client.call('closeScreen');
  }
  async function transferScreen(client,pos,active) {
    await open(client,pos,active);const s=await client.call('snapshot');
    const title=s.screen.simpleName==='AudioControllerConfigScreen'?'Transfer':'Transfer...';
    const w=await visible(client,title);assert(w.active);await client.call('clickWidget',{id:w.id});
    return wait(async()=>{const s=await client.call('snapshot');return s.screen?.simpleName==='OwnershipTransferScreen'?s:false;},'ownership transfer GUI');
  }
  return {server,a,b,wait,command,state,block,playerCommand,check,click,edit,open,visible,save,transferScreen,clientObservation,record,serverDir};
}
export async function setEnvironment(h) {
  for(const [name,value] of Object.entries(rules))await h.command(`gamerule ${name} ${value}`);
  await h.command('time set noon');await h.command('weather clear');
}
export async function verifyEnvironment(h,clients=true) {
  await h.check('effective-server-environment',async()=>{
    for(const [name,value] of Object.entries(rules)){const r=await h.command(`gamerule ${name}`);assert(r.output.some(s=>s.endsWith(` ${value}`)),JSON.stringify(r));}
    const nonce=randomUUID();await writeFile(join(h.serverDir,'runtime-probe.request'),nonce);
    const runtime=await h.wait(async()=>{try{const p=JSON.parse(await readFile(join(h.serverDir,'runtime-probe.json'),'utf8'));return p.nonce===nonce?p:false;}catch(error){if(error.code==='ENOENT'||error instanceof SyntaxError)return false;throw error;}},'read-only runtime probe');
    assert(!runtime.error,JSON.stringify(runtime));assert.equal(runtime.viewDistance,3);assert.equal(runtime.simulationDistance,5);assert.equal(runtime.dayTime,6000);
    assert.equal(runtime.raining,false);assert.equal(runtime.thundering,false);assert.equal(runtime.difficulty.toLowerCase(),'peaceful');assert.equal(runtime.structures,false);
    assert.match(runtime.generator,/FlatLevelSource$/);assert.deepEqual([...runtime.dimensions].sort(),['minecraft:overworld','minecraft:the_end','minecraft:the_nether']);
    for(const [y,id] of [[-64,'bedrock'],[-63,'dirt'],[-62,'dirt'],[-61,'grass_block']])assert.equal((await h.block({x:0,y,z:0})).id,`minecraft:${id}`);
    await h.command('execute if predicate abs_e2e:clear');await h.command('execute if biome 0 -60 0 minecraft:plains');
    await h.command('execute unless entity @e[type=!minecraft:player]');h.record({effectiveEnvironment:runtime});
  });
  if(clients)for(const [name,client] of [['a',h.a],['b',h.b]])await h.check(`effective-client-${name}-settings`,async()=>{
    const snapshot=await client.call('snapshot');assert.equal(snapshot.guiScale,2);assert.equal(snapshot.guiWidth,480);assert.equal(snapshot.guiHeight,270);
    const runtime=await h.clientObservation(client);for(const [key,value] of Object.entries({simulationDistance:5,renderDistance:3,maxFps:30,guiScale:2,windowWidth:960,windowHeight:540}))assert.equal(runtime[key],value,key);
    h.record({effectiveClient:name,settings:runtime});await client.call('screenshot',{name:`effective-options-${name}`,maxSize:960});
  });
}
