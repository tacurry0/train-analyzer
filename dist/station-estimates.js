// A station timetable can give an exact departure but no train ID. Never
// promote a time-based match to a verified train, position or delay.
import {checkedBoard} from './decision.js';
import {connections} from './connection.js';
import {service} from './jc-data.js';

// Only use the regular Seibu Shinjuku stopping patterns below. In particular
// an express toward Seibu-Shinjuku cannot be assumed to stop at Nakai.
export function serves(line,from,to,t){
 if(line.id!=='Seibu.Shinjuku'||t.stopVerified===false||t.cancelled||t.leftStation||t.past)return false;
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
 const legacy=body.rows.filter(t=>t.approx&&t.departureProxy&&t.from===from&&t.to===to);
 const times=other?.station&&other.scheduled&&Array.isArray(other.rows)&&service(other.ts).ymd===service(body.ts).ymd
  ?other.rows.filter(t=>t.from===to&&Math.sign(t.to-t.from)===Math.sign(to-from)):[];
 const estimates=estimateCalls(line,from,to,legacy,times);
 const extra=[...estimates,...(Array.isArray(body.stationEstimates)?body.stationEstimates:[])].filter(t=>
  t.stationEstimate&&t.from===from&&t.to===to&&serves(line,from,to,t)&&Number.isInteger(t.time)&&
  Number.isInteger(t.arrival)&&t.arrival>t.time&&!verified.rows.some(r=>r.time===t.time&&r.end===t.end));
 return extra.length?{...verified,rows:[...verified.rows,...extra].sort((a,b)=>a.time-b.time)}:verified;
}

// Disconnected timetables are for reference only. Never feed their picks
// back to the itinerary, the destination arrival or the notification bridge.
export function standaloneStage(part,now,since){
 if(!part?.rows?.length)return null;
 const {stages:[stage]}=connections([{...part,since}],[],now);
 return stage.picked?{...stage,independent:true}:null;
}
