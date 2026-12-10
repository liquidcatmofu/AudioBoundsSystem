import assert from 'node:assert/strict';

// MCTest's protected-block gesture can finish either via local prediction or
// its explicit "not broken" response. Neither proves server-side denial.
export async function attemptBreak(client,pos,{allowProtected=false}={}) {
  const player=await client.call('player');assert.equal(player.gamemode,'creative');
  assert(Math.hypot(player.pos.x-pos.x-.5,player.pos.y+1.62-pos.y-.5,player.pos.z-pos.z-.5)<4.5,'break target is outside guaranteed reach');
  try {
    const result=await client.call('breakBlock',{...pos,timeoutTicks:20},{timeoutMs:5000});
    assert.equal(typeof result?.broken,'boolean','Malformed break response');return result;
  }catch(error){
    if(allowProtected&&error.kind==='remote'&&/not broken after 20 ticks/.test(error.message))return {broken:false,toolRejection:error.message};
    throw error;
  }
}
