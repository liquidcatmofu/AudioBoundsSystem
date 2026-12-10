export function installInterrupts() {
  const controller=new AbortController();let exitCode=0;
  const handlers=new Map(['SIGINT','SIGTERM'].map(name=>[name,()=>{exitCode=name==='SIGINT'?130:143;controller.abort(Error(`Runner interrupted by ${name}`));}]));
  for(const [name,handler] of handlers)process.on(name,handler);
  // An owned Node parent can request portable graceful cancellation over IPC.
  // Windows ChildProcess.kill('SIGINT') terminates the child without JS cleanup.
  const message=value=>{if(value?.type==='abs-e2e-interrupt'&&handlers.has(value.signal))handlers.get(value.signal)();};
  process.on('message',message);process.channel?.unref();
  return {signal:controller.signal,get exitCode(){return exitCode;},dispose(){process.exitCode=exitCode||process.exitCode;for(const [name,handler] of handlers)process.off(name,handler);process.off('message',message);}};
}
export function describeError(error) {
  return {name:error.name,message:error.message,stack:error.stack,details:error.details,errors:error.errors?.map(describeError)};
}
export async function executeSession({scope,body,stop=async()=>{},signal,cleanupMs=30000,diagnose}) {
  const errors=[];let value,cleanup;
  try{value=await body();if(signal?.aborted)throw signal.reason;}catch(error){errors.push(describeError(error));}
  try{await stop();}catch(error){errors.push(describeError(error));}
  try{cleanup=await scope.finish({timeoutMs:cleanupMs,diagnose});}catch(error){errors.push(describeError(error));cleanup=error.details;}
  if(signal?.aborted&&!errors.some(e=>e.message===signal.reason?.message))errors.push(describeError(signal.reason??Error('Runner interrupted')));
  return {ok:errors.length===0,interrupted:!!signal?.aborted,value,cleanup,errors};
}
