import {createServer} from 'node:http';
import {createHash} from 'node:crypto';
export async function rpcServer(handle) {
  const sockets=new Set();const server=createServer();
  server.on('upgrade',(request,socket)=>{
    sockets.add(socket);socket.on('close',()=>sockets.delete(socket));socket.on('error',()=>{});
    const accept=createHash('sha1').update(request.headers['sec-websocket-key']+'258EAFA5-E914-47DA-95CA-C5AB0DC85B11').digest('base64');
    socket.write(`HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${accept}\r\n\r\n`);
    let buffered=Buffer.alloc(0);
    socket.on('data',chunk=>{
      buffered=Buffer.concat([buffered,chunk]);
      while(buffered.length>=2) {
        const opcode=buffered[0]&15,masked=!!(buffered[1]&128);let len=buffered[1]&127,offset=2;
        if(len===126){if(buffered.length<4)return;len=buffered.readUInt16BE(2);offset=4;}
        if(len===127){socket.destroy();return;}
        if(buffered.length<offset+(masked?4:0)+len)return;
        const mask=masked?buffered.subarray(offset,offset+4):null;offset+=masked?4:0;
        const payload=Buffer.from(buffered.subarray(offset,offset+len));buffered=buffered.subarray(offset+len);
        if(mask)for(let i=0;i<payload.length;i++)payload[i]^=mask[i%4];
        if(opcode===8){socket.end(Buffer.from([0x88,0]));return;}
        if(opcode!==1)continue;
        const send=(data,opcode=1)=>{
          const bytes=Buffer.from(typeof data==='string'?data:JSON.stringify(data));
          const header=bytes.length<126?Buffer.from([0x80|opcode,bytes.length]):Buffer.from([0x80|opcode,126,bytes.length>>8,bytes.length&255]);
          socket.write(Buffer.concat([header,bytes]));
        };
        handle(JSON.parse(payload.toString()),send,socket);
      }
    });
  });
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  return {port:server.address().port,async close(){for(const s of sockets)s.destroy();await new Promise(resolve=>server.close(resolve));}};
}
