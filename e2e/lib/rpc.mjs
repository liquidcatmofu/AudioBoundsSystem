import {abortError} from './util.mjs';
import {resolve} from 'node:path';

export function assertGameIdentity(status,managed,gameDir,owned) {
  if(managed.closed||managed.identity==null||!owned.some(row=>row.pid===managed.pid&&row.born===managed.identity)
    ||status?.pid!==managed.pid||typeof status.gameDir!=='string'||resolve(status.gameDir)!==resolve(gameDir))
    throw new RpcError('RPC game identity mismatch; refusing to control unknown or exited game','identity');
}

export class RpcError extends Error {constructor(message,kind,remote){super(message);this.name='RpcError';this.kind=kind;this.remote=remote;}}
export class RpcClient {
  constructor(socket,{timeoutMs=10000,signal,onRecord=()=>{}}={}) {
    this.socket=socket;this.timeoutMs=timeoutMs;this.signal=signal;this.onRecord=onRecord;this.next=1;this.pending=new Map();this.failure=null;
    socket.addEventListener('message',event=>this.#message(event.data));
    socket.addEventListener('close',()=>this.#fail(new RpcError('RPC connection closed','disconnect')));
    socket.addEventListener('error',()=>this.#fail(new RpcError('RPC transport error','transport')));
    this.onAbort=()=>{this.#fail(abortError(signal));socket.close();};
    signal?.addEventListener('abort',this.onAbort,{once:true});
  }
  static async connect(port,{connectMs=2000,...options}={}) {
    if(!Number.isInteger(port)||port<1||port>65535)throw Error('Invalid loopback RPC port');
    if(options.signal?.aborted)throw abortError(options.signal);
    const socket=new WebSocket(`ws://127.0.0.1:${port}/`);
    await new Promise((resolve,reject)=>{
      const cleanup=()=>{clearTimeout(timer);socket.removeEventListener('open',open);socket.removeEventListener('error',error);socket.removeEventListener('close',error);options.signal?.removeEventListener('abort',abort);};
      const open=()=>{cleanup();resolve();};
      const error=()=>{cleanup();reject(new RpcError(`RPC port ${port} not available`,'connect'));};
      const abort=()=>{cleanup();socket.close();reject(abortError(options.signal));};
      const timer=setTimeout(()=>{cleanup();socket.close();reject(new RpcError(`RPC connection timeout on ${port}`,'connect'));},connectMs);
      socket.addEventListener('open',open,{once:true});socket.addEventListener('error',error,{once:true});socket.addEventListener('close',error,{once:true});options.signal?.addEventListener('abort',abort,{once:true});
    });
    return new RpcClient(socket,options);
  }
  #fail(error) {
    this.failure??=error;
    for(const p of this.pending.values()){clearTimeout(p.timer);p.reject(error);}
    this.pending.clear();
  }
  #message(data) {
    try {
      if(typeof data!=='string'||data.length>16*1024*1024)throw Error('Unexpected RPC frame type/size');
      const r=JSON.parse(data);
      if(!r||Array.isArray(r)||!Number.isSafeInteger(r.id)||!this.pending.has(r.id))throw Error('Unknown or missing RPC response id');
      const result=Object.hasOwn(r,'result'),error=Object.hasOwn(r,'error');
      if(result===error)throw Error('RPC response must contain exactly one of result/error');
      if(error&&(!r.error||typeof r.error.message!=='string'))throw Error('Malformed RPC error');
      this.onRecord({direction:'response',...r});
      const p=this.pending.get(r.id);this.pending.delete(r.id);clearTimeout(p.timer);
      if(error)p.reject(new RpcError(r.error.message,'remote',r.error));else p.resolve(r.result);
    }catch(error){this.#fail(new RpcError(`Invalid RPC response: ${error.message}`,'protocol'));this.socket.close();}
  }
  call(method,params={}, {timeoutMs=this.timeoutMs}={}) {
    if(this.signal?.aborted)return Promise.reject(abortError(this.signal));
    if(this.failure)return Promise.reject(this.failure);
    if(this.socket.readyState!==WebSocket.OPEN)return Promise.reject(new RpcError('RPC is not open','disconnect'));
    if(!Number.isFinite(timeoutMs)||timeoutMs<=0)return Promise.reject(Error('RPC timeout must be positive and finite'));
    const id=this.next++;
    return new Promise((resolve,reject)=>{
      const timer=setTimeout(()=>{this.#fail(new RpcError(`RPC timeout: ${method} (${timeoutMs} ms)`,'timeout'));this.socket.close();},timeoutMs);
      this.pending.set(id,{resolve,reject,timer});
      try{this.onRecord({direction:'request',id,method,params});this.socket.send(JSON.stringify({id,method,params}));}
      catch(error){this.#fail(error);this.socket.close();}
    });
  }
  close() {this.signal?.removeEventListener('abort',this.onAbort);this.#fail(new RpcError('RPC client closed','disconnect'));this.socket.close();}
}
