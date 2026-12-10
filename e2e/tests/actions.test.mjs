import test from 'node:test';
import assert from 'node:assert/strict';
import {attemptBreak} from '../lib/actions.mjs';

test('protected break distinguishes tool denial from RPC timeout and malformed responses',async()=>{
  const pos={x:0,y:-60,z:0},player={gamemode:'creative',pos:{x:1,y:-60,z:2}};
  const make=out=>({call:async(method,params,options)=>{if(method==='player')return player;assert.equal(params.timeoutTicks,20);assert.equal(options.timeoutMs,5000);if(out instanceof Error)throw out;return out;}});
  const remote=Object.assign(Error('Block not broken after 20 ticks (protected?)'),{kind:'remote'});
  assert.equal((await attemptBreak(make(remote),pos,{allowProtected:true})).broken,false);
  await assert.rejects(attemptBreak(make(remote),pos));
  for(const error of [Object.assign(Error(remote.message),{kind:'timeout'}),Object.assign(Error('other error'),{kind:'remote'})])await assert.rejects(attemptBreak(make(error),pos,{allowProtected:true}));
  await assert.rejects(attemptBreak(make({}),pos,{allowProtected:true}),/Malformed/);
  assert.equal((await attemptBreak(make({broken:true}),pos)).broken,true);
});
