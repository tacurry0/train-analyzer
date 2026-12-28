import {morningCalls} from './morning-calls.js';
// A station timetable can give an exact departure but no train ID. Never
// promote a time-based match to a verified train, position or delay.
import {checkedBoard} from './decision.js';
import {connections} from './connection.js';
import {service} from './jc-data.js';

// Only use the regular Seibu Shinjuku stopping patterns below. In particular
// an express toward Seibu-Shinjuku cannot be assumed to stop at Nakai.
export function serves(line,from,to,t){
 if(line.id!=='Seibu.Shinjuku'||t.stopVerified===false||t.cancelled||t.wasCancelled||t.leftStation)return false;
 const names=line.stops.map(s=>s[1]),end=names.indexOf(t.end);
 if(!names[from]||!names[to]||from===to||end<0||(end-to)*(to-from)<0)return false;
 if(!['各駅停車','急行','準急'].includes(t.kind))return false;
 return t.kind==='各駅停車'||end===to||['高田馬場','小平'].includes(names[to]);
}

// Only consider calls of the same type and destination, in service-day
// order, and never reuse a call for two trains. The destination station's
// departure is a proxy, not an observed arrival.
export function estimateCalls(line,from,to,source,target){
 const result=[],last=new Map();
 for(const t of [...source].sort((a,b)=>a.time-b.time)){
  if(!serves(line,from,to,t)||!Number.isInteger(t.time)||t.time<180||t.time>=1620)continue;
  const key=t.kind+'|'+t.end,span=Math.abs(to-from);
  const prior=Number.isInteger(t.arrival)&&t.arrival>t.time?t.arrival:null;
  const center=prior??t.time+span*(t.kind==='各駅停車'?2.25:1.55);
  const window=Math.max(3,Math.ceil(span*.65));
  const call=target.filter(c=>c.kind===t.kind&&c.end===t.end&&Number.isInteger(c.time)&&
    c.time>Math.max(t.time,last.get(key)??0)&&Math.abs(c.time-center)<=window&&!c.cancelled&&
    (!c.number||!t.number||c.number===t.number))
   .sort((a,b)=>Math.abs(a.time-center)-Math.abs(b.time-center)||a.time-b.time)[0];
  const arrival=call?.time??prior;
  if(!arrival||arrival>=1800||arrival<=(last.get(key)??0)||Math.abs(arrival-t.time)>span*4+10)continue;
  last.set(key,arrival);
  result.push({time:t.time,arrival,from,to,number:'',end:t.end,kind:t.kind,stationEstimate:true,
   departureProxy:true,delay:null,loc:'位置未確認'});
 }
 return result;
}

// Only the visible timetable can use estimates. checkedBoard() excludes them
// when ranking, suggesting an earlier departure or evaluating notifications.
export function routeBoard(body,line,from,to,other=null){
 const verified=checkedBoard(body);
 if(!verified?.rows||line.id!=='Seibu.Shinjuku'||!body.station||!body.scheduled)return verified;
 const day=service(body.ts);
 const raw=[...(body.past||[]),...body.rows];
 const legacy=raw.filter(t=>t.approx&&t.departureProxy&&t.from===from&&t.to===to);
 const supplied=Array.isArray(body.stationEstimates)?body.stationEstimates:[];
 const times=other?.station&&other.scheduled&&Array.isArray(other.rows)&&service(other.ts).ymd===day.ymd
  ?[...(other.past||[]),...other.rows].filter(t=>t.from===to&&Math.sign(t.to-t.from)===Math.sign(to-from)):[];
 const reference=morningCalls(line,from,to,day,[...body.rows,...supplied]);
 const key=t=>t.time+'/'+t.kind+'/'+t.end;
 const durations=new Map(reference.map(t=>[key(t),t.arrival]));
 const estimates=new Map();
 for(const t of [...estimateCalls(line,from,to,legacy,times),...supplied]){
  if(!t.stationEstimate||t.from!==from||t.to!==to||!serves(line,from,to,t)||!Number.isInteger(t.time)||
    !Number.isInteger(t.arrival)||t.arrival<=t.time)continue;
  estimates.set(key(t),{...t,arrival:durations.get(key(t))??t.arrival});
 }
 // A cold start cannot recover live observations. Only fill timetable gaps
 // when the legacy service omits the historical schedule entirely.
 if(body.historyMinutes!==180){
  for(const t of reference){
   if(t.time>=day.minute||t.time<day.minute-180||estimates.has(key(t)))continue;
   estimates.set(key(t),{...t,number:'',from,to,stationEstimate:true,departureProxy:true,delay:null});
  }
 }
 for(const t of [...raw,...(body.inTransit||[])]){
  if(!t.approx||t.cancelled||t.wasCancelled||t.stopVerified===false)estimates.delete(key(t));
 }
 const rows=[...verified.rows],past=[...(verified.past||[])];
 for(const t of estimates.values()){
  if(t.time>=day.minute)rows.push(t);
  else if(t.time>=day.minute-180)past.push(t);
 }
 const order=(a,b)=>a.time-b.time;
 return {...verified,rows:rows.sort(order),past:past.sort(order),
  ...(reference.length?{historyStart:Math.max(180,day.minute-180)}:{})};
}

// Disconnected timetables are for reference only. Never feed their picks
// back to the itinerary, the destination arrival or the notification bridge.
export function standaloneStage(part,now,since){
 if(!part?.rows?.length)return null;
 const {stages:[stage]}=connections([{...part,since}],[],now);
 return stage.picked?{...stage,independent:true}:null;
}
