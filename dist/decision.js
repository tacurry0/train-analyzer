// All instants are minutes since midnight on the service day, except epoch ms
// for observation times. Only the caller can select a train or report boarding.
import {fastest} from './boards.js';
import {service} from './jc-data.js';

export function checkedBoard(part){
 if(!part?.rows)return part;
 const safe=t=>!t.stationEstimate&&!t.approx&&t.stopVerified!==false;
 const rows=part.rows.filter(safe);
 return {...part,rows,unverified:!!part.unverified||rows.length<part.rows.length,
  inTransit:part.inTransit?.filter(safe),past:part.past?.filter(safe)};
}

export function margin(path,transfer){
 const slack=path.slice(1).map((t,i)=>t.depart-path[i].arrive-transfer);
 return slack.length?Math.min(...slack):null;
}
export function fragile(path,transfer){
 return path.slice(1).some((t,i)=>t.depart-path[i].arrive-transfer<2||
  t.time-path[i].arrive-transfer<0);
}
const paid=t=>t.paid||/特急|ライナー|有料|指定席|S-TRAIN|THトレイン/.test(t.kind);
export function rank(parts,now,transfer){
 if(!parts.length||parts.some(p=>!p?.rows||p.unavailable==='table'))return [];
 const data=parts.map(p=>{
  const b=checkedBoard(p);
  return {...b,rows:b.rows.filter(t=>!t.leftStation&&!t.past&&!paid(t))};
 });
 return fastest(data,now,transfer).map(({t,end,path})=>({
  t,end,path,slack:margin(path,transfer),fragile:fragile(path,transfer),
  proxy:path.some(r=>r.departureProxy),schedule:path.some(r=>r.delay==null),
  expires:Math.min(now+60000,...path.filter(r=>r.at&&r.until>now).map(r=>r.until))
 }));
}
export function bestOf(paths,deadline=null){
 if(!paths.length)return null;
 const end=Math.min(...paths.map(x=>x.end));
 const eligible=paths.filter(x=>x.end<=end+2&&(deadline==null||end>deadline||x.end<=deadline));
 return eligible.sort((a,b)=>Number(a.fragile)-Number(b.fragile)||a.path.length-b.path.length||
  a.end-b.end||a.t.depart-b.t.depart)[0];
}
export function compare(parts,now,{walk=0,transfer=3,deadline=null,leave=service(now).minute}={}){
 const clock=service(now).minute;
 const rows=rank(parts,now,transfer);
 const options=[0,5,10].map(offset=>{
  const start=Math.max(clock,leave)+offset;
  const candidates=rows.filter(x=>x.t.depart>=start+walk);
  const chosen=bestOf(candidates,deadline);
  return {start,chosen,first:candidates[0]||null};
 });
 const {first,chosen}=options[0];
 const limit=deadline??chosen?.end;
 const safe=rows.filter(r=>!r.fragile&&r.end<=limit&&r.t.time>=clock+walk&&
  r.path.slice(1).every((t,i)=>t.time-r.path[i].arrive>=transfer));
 const leaveBy=safe.length?Math.max(...safe.map(r=>r.t.time))-walk:null;
 const next=first?bestOf(rows.filter(x=>x.t.depart>=first.t.depart&&x.t.id!==first.t.id),deadline):null;
 return {options,first,chosen,next,leaveBy,deadline};
}
// Re-run the whole remaining itinerary, not just the next departure.
export function missed(parts,path,index,now,transfer){
 if(!path[index])return null;
 const rest=parts.slice(index);
 const clock=service(now).minute;
 const cutoff=index?path[index-1].arrive+transfer:clock;
 if(!rest[0]?.rows)return null;
 rest[0]={...rest[0],since:Math.max(cutoff,path[index].depart,clock)};
 return bestOf(rank(rest,now,transfer).filter(r=>r.t.id!==path[index].id));
}
export function branchGain(current,alternative,deadline=null){
 if(!current||!alternative||alternative.fragile||alternative.proxy||current.proxy||
  current.schedule||alternative.schedule)return false;
 return current.end-alternative.end>=5||
  (deadline!=null&&current.end>deadline&&alternative.end<=deadline);
}

// Only a confirmed arrival at an upcoming call on the very same run can
// justify interrupting a direct ride. Never infer progress from the clock.
export function transferOffer(current,via,outgoing,now,transfer,deadline){
 const valid=t=>t?.at>0&&t.at<=now+10000&&t.until>now&&Number.isInteger(t.delay)&&t.delay>=0&&
  Number.isInteger(t.arrival)&&!t.departureProxy&&!t.cancelled&&!t.approx&&t.stopVerified!==false;
 if(!valid(current)||!current.number||!current.loc||current.loc==='位置未確認'||!via?.inTransit)return null;
 const same=via.inTransit.filter(t=>t.number===current.number&&t.time===current.time&&t.end===current.end);
 if(same.length!==1||!valid(same[0]))return null;
 const stop=same[0],arrive=stop.arrival+stop.delay,left=arrive-service(now).minute;
 if(stop.loc!==current.loc||stop.delay!==current.delay||!(stop.remainingStops>=1)||left<1||left>12)return null;
 const next=bestOf(rank([outgoing],now,transfer).filter(x=>valid(x.t)&&x.t.time>=arrive+transfer&&x.t.depart>=arrive+transfer+2),deadline);
 if(!branchGain({end:current.arrival+current.delay},next,deadline))return null;
 return {stop,next:next.t,until:Math.min(current.until,stop.until,next.expires,now+45000)};
}
