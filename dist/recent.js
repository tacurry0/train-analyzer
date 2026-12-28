// Only restore past calls. A previously seen timetable is not proof that a
// future service is still running, nor that an observed delay remains live.
import {service} from './jc-data.js';

const key=t=>[t.time,t.number||'',t.kind,t.end].join('/');
export function withHistory(fresh,saved){
 if(!fresh?.rows||!Number.isFinite(fresh.ts))return fresh;
 const day=service(fresh.ts),start=Math.max(180,day.minute-180);
 const reusable=saved?.rows&&saved.ts<=fresh.ts&&fresh.ts-saved.ts<=10800000&&service(saved.ts).ymd===day.ymd;
 const prior=reusable?[...(saved.past||[]),...saved.rows,...(saved.stationEstimates||[]),...(saved.inTransit||[])]:[];
 const past=new Map();
 const current=new Set([...fresh.rows,...(fresh.inTransit||[])].map(key));
 for(const t of [...prior,...(fresh.past||[])]){
  if(!Number.isInteger(t.time)||t.time>=day.minute||t.approx||t.stopVerified===false||current.has(key(t)))continue;
  const previous=past.get(key(t));
  const observed=t.at>0&&t.at<=fresh.ts+10000&&t.until>t.at&&Number.isInteger(t.delay)&&t.delay>=0;
  const lag=observed?t.delay:t.pastDelay??previous?.pastDelay;
  if(t.time+(lag||0)<start)continue;
  const row={...t,at:null,until:0,delay:null,seconds:null,loc:'位置未確認'};
  if(Number.isInteger(lag)&&lag>=0&&!t.stationEstimate)row.pastDelay=lag;
  if(t.cancelled||previous?.wasCancelled)row.wasCancelled=true;
  past.set(key(t),row);
 }
 const since=fresh.historyMinutes===180?start:Math.max(start,Math.min(fresh.historyStart??day.minute,
  reusable?(saved.historyStart??service(saved.ts).minute):day.minute));
 return {...fresh,past:[...past.values()].sort((a,b)=>a.time-b.time),historyStart:since};
}
