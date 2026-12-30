import {connections} from './connection.js';
import {service} from './jc-data.js';
// Symbols keep the line colour. Text also needs contrast on the dark sign.
export function railColor(line){
 return /^#[0-9a-f]{6}$/i.test(line?.color)?line.color:'#99aabd';
}
export function railText(line){
 const rgb=railColor(line).slice(1).match(/../g).map(channel=>parseInt(channel,16));
 const luma=.2126*rgb[0]+.7152*rgb[1]+.0722*rgb[2];
 const mix=luma>=154 ? .24 : Math.max(.24,(154-luma)/(255-luma));
 return 'rgb('+rgb.map(v=>Math.round(v+(255-v)*mix)).join(',')+')';
}
// Only used when the scheduled and displayed departure minute match.
export function departureSignal(t){
 if(!Number.isInteger(t.delay)||t.delay!==0)return 'unknown';
 return t.seconds>0?'slight':'checked';
}

export function atStation(graph,key){
 const result=new Map();
 for(const {line,i} of graph.stations.get(key)?.members||[]){
  for(const dir of [1,-1]){
   if(!line.stops[i+dir])continue;
   const id=line.id+'/'+dir;
   if(result.has(id))continue;
   const stops=line.stops.filter((_,j)=>(j-i)*dir>0);
   if(dir<0)stops.reverse();
   const hubs=stops.map(s=>s[1]).filter(n=>/^(新宿|東京|池袋|上野|渋谷|品川|立川|八王子|大宮|千葉|横浜|大崎|川崎|赤羽|三鷹|小川|萩山|中野|大手町|所沢|東村山)$/.test(n));
   const loop=line.id==='JR-East.Yamanote';
   const end=line.id==='JR-East.ChuoRapid'&&dir>0&&stops.some(s=>s[1]==='高尾')?'高尾':stops.at(-1)[1];
   const hub=line.code==='JC'&&hubs.includes('新宿')?'新宿':hubs[0];
   const dirName=loop?(line.asc&&/Inner/i.test(dir>0?line.asc:line.desc)?'内回り':'外回り')+'・'+stops[0][1]:
    [...new Set([hub||stops[0][1],end])].join('・');
   result.set(id,{id,line,from:i,dir,to:i+dir,direction:dirName+'方面'});
  }
 }
 return [...result.values()];
}
let legacyUntil=0;
export async function loadBoard(b,signal){
 const {line,from,dir}=b;
 if(Date.now()>=legacyUntil){
  const r=await fetch('./api/station?'+new URLSearchParams({line:line.id,from,dir,history:180}),{signal,cache:'no-store'});
  if(r.ok)return r.json();
  if(r.status!==404)throw Error();
  legacyUntil=Date.now()+300000;
 }
 const loop=line.id==='JR-East.Yamanote';
 const ids=line.stops.map((_,j)=>j).filter(j=>(j-from)*dir>0);
 if(dir<0)ids.reverse();
 const major=ids.slice(1).find(i=>/^(新宿|東京|立川|八王子|池袋|渋谷|大宮|品川|横浜|大手町|上野|三鷹|千葉|所沢)$/.test(line.stops[i][1]));
 const targets=loop?[ids[0]]:[...new Set([ids[0],major,ids.at(-1)].filter(Number.isInteger))];
 const parts=await Promise.all(targets.map(async to=>{
  try{
   const r=await fetch('./api/departures?'+new URLSearchParams({line:line.id,from,to,history:180}),{signal,cache:'no-store'});
   const data=await r.json();
   if(r.ok&&Array.isArray(data.rows)&&data.unavailable!=='table')return data;
  }catch{}
  return null;
 }));
 const ok=parts.filter(Boolean);
 if(!ok.length)throw Error();
 const map=new Map();
 for(const t of ok.flatMap(b=>b.rows)){
  const key=[t.number,t.time,t.kind,t.end].join('/');
  if(!map.has(key)||map.get(key).at<t.at)map.set(key,{...t,arrival:null});
 }
 return {...ok[0],rows:[...map.values()],legacy:true,
  past:ok.flatMap(x=>x.past||[]),inTransit:ok.flatMap(x=>x.inTransit||[])};

}
// Calculate the earliest possible final arrival for every first-leg departure.
// Each successive service is ranked by final arrival, including overtaking trains.
export function fastest(parts,now,buffer){
 const stages=parts.map(part=>connections([part],[],now,0).stages[0]);
 let onward=null;
 for(let i=stages.length-1;i>=0;i--){
  const c=[];
  for(const t of stages[i].rows){
   if(t.arrive==null)continue;
   if(!onward){c.push({t,end:t.arrive,path:[t]});continue}
   let lo=0,hi=onward.length;
   while(lo<hi){const m=(lo+hi)>>1;if(onward[m].t.depart<t.arrive+buffer)lo=m+1;else hi=m}
   const next=onward[lo]?.best;
   if(next)c.push({t,end:next.end,path:[t,...next.path]});
  }
  let best=null;
  for(let j=c.length-1;j>=0;j--){
   const entry=c[j];
   if(!best||entry.end<=best.end)best={end:entry.end,path:entry.path};
   entry.best=best;
  }
  onward=c;
 }
 return onward||[];
}
export function baseline(parts,first,now,buffer){
 if(!first)return [];
 const day=service(now);
 const chosen=[first];let t=first;
 for(const b of parts.slice(1)){
  if(!b?.rows||service(b.ts).ymd!==day.ymd||t.arrival==null)break;
  t=b.rows.filter(x=>x.time>=t.arrival+buffer).sort((a,b)=>a.time-b.time)[0];
  if(!t)break;
  chosen.push(t);
 }
 return chosen;
}

// Keep the observation clock real even when the requested boarding time is in the past.
export function withPast(part,now,since){
 if(!part?.rows||service(part.ts).ymd!==service(now).ymd)return part;
 const minute=service(now).minute;
 const map=new Map();
 for(const t of [...(part.past||[]),...(part.inTransit||[]),...part.rows]){
  const key=[t.time,t.number,t.end].join('/');
  const live=t.until>now&&t.at;
  const delay=live?t.delay:t.pastDelay;
  if(t.time+(Number.isInteger(delay)?delay:0)<minute-180)continue;
  const past=t.time+(Number.isInteger(delay)?delay:0)<minute||(part.inTransit||[]).includes(t);
  if(!live&&past&&t.wasCancelled)continue;
  const existing=map.get(key);
  if(existing?.until>now&&!live)continue;
  if(existing?.wasCancelled&&!live)continue;
  // Older feeds may include the same call in all three lists.
  const departed=!!(t.leftStation||existing?.leftStation||(part.inTransit||[]).includes(t));
  const row={...existing,...t,leftStation:departed,past:past||departed};
  if(!live&&Number.isInteger(row.pastDelay)&&row.time+row.pastDelay>=minute&&!departed&&!part.rows.includes(t)){
   map.delete(key);continue;
  }
  map.set(key,row);
 }
 return {...part,since:Math.max(180,minute-180,since),rows:[...map.values()]};
}
// Only keep departures with a feasible path to the destination for deadline searches.
export function searchBoards(parts,now,buffer,mode,time){
 if(mode==='now'||!parts.length)return parts;
 const minute=service(now).minute;
 if((mode==='depart'||mode==='arrive')&&time<=minute){
  if(time<minute-180)return parts.map(b=>b?.rows?{...b,rows:[],outOfRange:true}:b);
  parts=parts.map(b=>withPast(b,now,mode==='depart'?time:minute-180));
 }
 if(mode==='depart'){
  const ids=new Set(connections([parts[0]],[],now).stages[0].rows.filter(t=>t.depart>=time).map(t=>t.number+'|'+t.time+'|'+t.end));
  return parts.map((b,i)=>i||!b?.rows?b:{...b,rows:b.rows.filter(t=>ids.has(t.number+'|'+t.time+'|'+t.end))});
 }
 let latest=mode==='last'?Infinity:time;
 const result=parts.slice();
 for(let i=parts.length-1;i>=0;i--){
  const part=parts[i];
  if(!part?.rows||part.unavailable==='table')return parts;
  const eligible=connections([part],[],now).stages[0].rows.filter(t=>t.arrive!=null&&t.arrive<=latest);
  const ids=new Set(eligible.map(t=>t.number+'|'+t.time+'|'+t.arrival+'|'+t.end));
  result[i]={...part,rows:part.rows.filter(t=>ids.has(t.number+'|'+t.time+'|'+t.arrival+'|'+t.end))};
  latest=(eligible.at(-1)?.depart??-Infinity)-buffer;
  if(!i&&eligible.length)result[i].latest=eligible.at(-1);
 }
 return result;
}
