import {spawn} from 'node:child_process';
const mode=process.argv[2];
if(mode==='exit')process.exit(7);
if(mode==='orphan')spawn(process.execPath,[import.meta.filename,'orphan-child'],{stdio:'ignore',windowsHide:true,detached:true}).unref();
const delayed=mode==='delayed-parent'?spawn(process.execPath,[import.meta.filename,'delayed-child'],{stdio:['pipe','ignore','ignore'],windowsHide:true}):null;
if(mode==='ignore')process.on('SIGTERM',()=>{});
if(mode!=='orphan-child'){process.stdin.setEncoding('utf8');process.stdin.on('data',data=>{if(data.includes('stop')){
  if(delayed)delayed.stdin.write('stop\n',()=>process.exit(0));
  else if(mode==='delayed-child')setTimeout(()=>process.exit(0),3000);
  else process.exit(0);
}});}
setInterval(()=>{},1000);
