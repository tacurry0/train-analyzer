// Shared observations are indexed by service day, line, station and direction.
// Never store a device id, destination, access key or complete ODPT response in this cache.
import {boardFor,allowedLine} from './rail.js';
import {service} from '../dist/jc-data.js';
import {observe,signals,evaluate} from '../dist/commute.js';
export {observe,signals,evaluate,decide} from '../dist/commute.js';
import {eligibleKind} from './widget.js';

const int=(v,a,b)=>Number.isSafeInteger(v)&&v>=a&&v<=b;
const leg=x=>x&&typeof x.line==='string'&&x.line.length<=90&&allowedLine(x.line)&&
 int(x.from,0,299)&&[1,-1].includes(x.dir)&&(x.to==null||int(x.to,0,299)&&x.to!==x.from);
export function validMorning(p){
 const w=p.watch;
 const route=xs=>Array.isArray(xs)&&xs.length<=6&&xs.every(x=>leg(x)&&x.to!=null);
 return w&&int(w.leave,0,1439)&&int(w.deadline,-1,1439)&&[3,5,7].includes(w.count)&&
  [1,3,5,10].includes(w.step)&&int(w.transfer,0,30)&&int(w.sensitivity,0,2)&&
  ['recovery','advance','urgent','normal'].every(k=>typeof w[k]==='boolean')&&
  ['initial','growth'].every(k=>w[k]===undefined||typeof w[k]==='boolean')&&
  route(w.onward)&&w.onward.length<6&&route(w.alt)&&
  (p.to!=null||(!w.onward.length&&!w.alt.length&&w.deadline===-1))&&
  (w.leave-p.start+1440)%1440<p.duration;
}
export function watchCycle(env,now,load=boardFor){
 const boards=new Map(),traces=new Map();
 function board(l){
  const key=[l.line,l.from,l.to,l.dir].join('/');
  if(!boards.has(key))boards.set(key,load(env,l.line,l.from,l.to??null,l.dir).catch(()=>null));
  return boards.get(key);
 }
 async function history(p){
  const key=['watch-line',service(now).ymd,p.line,p.from,p.dir].join(':');
  if(!traces.has(key))traces.set(key,(async()=>{
   const b=await board({...p,to:null});
   if(!b||b.scheduled||b.unavailable)return [];
   const old=JSON.parse(await env.SUBS.get(key)||'[]');
   const rows=observe(old,b,now);
   if(rows.length&&rows[0].at!==old[0]?.at)
    await env.SUBS.put(key,JSON.stringify(rows),{expirationTtl:3600});
   return rows;
  })());
  return traces.get(key);
 }
 return async p=>{
  const w=p.watch;
  const [records,first,onward,alt]=await Promise.all([history(p).catch(()=>[]),board(p),
   Promise.all(w.onward.map(board)),Promise.all(w.alt.map(board))]);
  const m=service(now).minute,leave=w.leave<180?w.leave+1440:w.leave;
  const signal=signals(records,now,Math.max(leave,m)+p.walk,w.count);
  if(!first||first.unavailable==='table')return null;
  // Keep cancelled trains as evidence of a disrupted plan, never as a ride candidate.
  const kinds=first.rows.filter(t=>eligibleKind(t,p));
  const parts=[{...first,rows:kinds},...onward];
  return evaluate(p,parts,alt,signal,now);
 };
}
