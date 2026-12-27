import {allowedLine,boardFor} from './rail.js';
import {service} from '../dist/jc-data.js';
import {connections} from '../dist/connection.js';

export function eligibleKind(t,{kinds=[],excludePaid=false,line=""}){
 return (!kinds.length||kinds.includes(t.kind))&&
   !(excludePaid&&(t.paid||/有料|ライナー|指定席|S-TRAIN|THトレイン/.test(t.kind)||
     (t.kind==='特急'&&/^(JR-East|Seibu|Tobu)\./.test(line))));
}
export function selectWidget(board,{walk=0,ready=0,arrival=false,kinds=[],excludePaid=false,line="",limit=2},now){
 const minute=service(now).minute;
 const threshold=minute+(ready?Math.max(0,Math.floor(ready/60000)-Math.floor(now/60000)):walk);
 const {stages:[{rows}]}=connections([board],[],now);
 const eligible=rows.filter(t=>t.depart>=threshold&&eligibleKind(t,{kinds,excludePaid,line})&&(!arrival||t.arrive!=null));
 if(arrival)eligible.sort((a,b)=>a.arrive-b.arrive||a.depart-b.depart);
 const rowsOut=eligible.slice(0,limit);
 const liveCount=rowsOut.filter(t=>Number.isInteger(t.delay)&&t.delay>=0&&t.until>now&&t.at).length;
 const status=board.unavailable==='live'?'error':!liveCount?'timetable':liveCount===rowsOut.length?'live':'partial';
 return {ts:now,status,source:board.station?'station':'train',threshold,scheduled:board.scheduled,unavailable:board.unavailable,
  kinds:[...new Set(board.rows.map(t=>t.kind))],rows:rowsOut};
}

export async function railWidget(req,env){
 const q=new URL(req.url).searchParams,id=q.get('line'),dir=Number(q.get('dir'));
 const to=q.has('to')?Number(q.get('to')):null,walk=Number(q.get('walk')),ready=Number(q.get('ready'));
 const limit=Number(q.get('limit')||2),kinds=q.getAll('kind');
 const json=(data,status=200)=>Response.json(data,{status,headers:{'Cache-Control':'private, no-store'}});
 if(!allowedLine(id)||!/^\d{1,3}$/.test(q.get('from'))||![1,-1].includes(dir)||
   (to!=null&&!/^\d{1,3}$/.test(q.get('to')))||!Number.isInteger(walk)||walk<0||walk>60||
   !Number.isSafeInteger(ready)||ready<0||ready>Date.now()+3660000||![1,2,3].includes(limit)||
   kinds.length>60||kinds.some(x=>!x||x.length>48))return json({error:'表示条件を確認してください。'},400);
 try{
  const board=await boardFor(env,id,Number(q.get('from')),to,dir);
  if(board.unavailable==='table')return json({error:'時刻表を取得できません。'},502);
  return json(selectWidget(board,{walk,ready,arrival:to!=null,kinds,line:id,excludePaid:q.get('paid')==='0',limit},Date.now()));
 }catch(e){return json({error:'路線と方面を確認してください。'},e.status===400?400:502)}
}
