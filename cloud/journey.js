import {allowedLine,boardFor,getNetwork} from './rail.js';
import {connections,candidatePair} from '../dist/connection.js';
import {routeBoard} from '../dist/station-estimates.js';
import {compare} from '../dist/decision.js';
import {service} from '../dist/jc-data.js';
import {canon} from '../dist/network.js';

const json=(v,s=200)=>Response.json(v,{status:s,headers:{'Cache-Control':'private, no-store'}});
const valid=(n,min,max)=>Number.isInteger(n)&&min<=n&&n<=max;
// Bounds also cap the number of upstream requests. A client can request
// comparisons, never supply live predictions or change trip state.
export async function journey(req,env){
 if(env.JOURNEY_COMPARISON==='off')return json({error:'disabled'},404);
 if(req.method!=='POST')return json({error:'method'},405);
 if(!req.headers.get('content-type')?.startsWith('application/json'))return json({error:'json'},415);
 const raw=await req.text();
 if(raw.length>8192)return json({error:'size'},413);
 let q;try{q=JSON.parse(raw)}catch{return json({error:'json'},400)}
 const now=Date.now(),day=service(now);
 const {routes,walk=0,transfer=3,deadline=null,leave=day.minute}=q||{};
 if(!Array.isArray(routes)||!valid(routes.length,1,4)||!valid(walk,0,60)||!valid(transfer,0,30)||
    !valid(leave,day.minute,1619)||deadline!=null&&!valid(deadline,leave,1799)||
    q.day&&q.day!==day.ymd||!routes.every(path=>Array.isArray(path)&&valid(path.length,1,4)&&
      path.every(l=>typeof l?.line==='string'&&l.line.length<=90&&allowedLine(l.line)&&
       valid(l.from,0,299)&&valid(l.to,0,299)&&l.from!==l.to)))return json({error:'conditions'},400);
 const pending=new Map();
 const request=l=>{
  const k=[l.line,l.from,l.to].join('/');
  if(!pending.has(k))pending.set(k,boardFor(env,l.line,l.from,l.to).catch(()=>null));
  return pending.get(k);
 };
 const providers=[...new Set(routes.flat().map(l=>l.line.split('.')[0]))];
 const network=(await Promise.all(providers.map(op=>getNetwork(env,op).catch(()=>[])))).flat();
 const station=(l,key)=>canon(network.find(x=>x.id===l.line)?.stops[l[key]]?.[1]||'');
 const first=station(routes[0][0],'from'),last=station(routes[0].at(-1),'to');
 if(!first||!last)return json({error:'stations'},422);
 const data=await Promise.all(routes.map(async path=>{
  if(station(path[0],'from')!==first||station(path.at(-1),'to')!==last||
    path.some((l,i)=>!station(l,'to')||i&&station(l,'from')!==station(path[i-1],'to')))return null;
  return Promise.all(path.map(request));
 }));
 const asOf=Date.now();
 if(service(asOf).ymd!==day.ymd)return json({error:'serviceDay'},409);
 let expiresAt=asOf+60000;
 const stopId=(l,side)=>l.line+'.'+network.find(x=>x.id===l.line).stops[l[side]][0];
 function compact(r,route){
  if(!r)return null;
  expiresAt=Math.min(expiresAt,r.expires);
  const path=r.path.map((t,i)=>{
   const l=route[i],from=stopId(l,'from'),to=stopId(l,'to');
   const tripId=[day.ymd,from,to,t.time,t.number,t.end].join('/');
   return {tripId,from,to,number:t.number,time:t.time,end:t.end,depart:t.depart,arrival:t.arrival,arrive:t.arrive,
    proxy:!!t.departureProxy,known:t.delay!=null,observedAt:t.at??null,until:t.until??null,stopVerified:true,
    evidence:{stop:'verified',delay:t.delay==null?'unknown':'observed',arrival:t.departureProxy?'departureProxy':
     t.delay==null?'timetable':'calculated'},minimumTransfer:i?transfer:0};
  });
  return {arrival:r.end,slack:r.slack,fragile:r.fragile,proxy:r.proxy,schedule:r.schedule,
   eventKey:path.map(t=>t.tripId).join('|')+'@'+r.end,path};
 }
 const results=data.map((parts,index)=>{
  if(!parts||parts.some(p=>!p||p.unavailable==='table'))return {index,unavailable:true};
  const c=compare(parts,asOf,{walk,transfer,deadline,leave});
  const row=r=>compact(r,routes[index]);
  // Reuse the same snapshots for the departure boards. Bound the response
  // to two trains per leg, including when more routes are compared.
  const boards=parts.map((part,i)=>{
   const {line,from,to}=routes[index][i];
   return routeBoard(part,network.find(x=>x.id===line),from,to);
  });
  boards[0]={...boards[0],since:Math.max(leave,service(asOf).minute)+walk};
  const {stages,nextExpiry}=connections(boards,[],asOf,transfer);
  expiresAt=Math.min(expiresAt,nextExpiry);
  const candidates=stages.map(stage=>candidatePair(stage).map(t=>({
   number:t.number,kind:t.kind,end:t.end,time:t.time,depart:t.depart,
   arrival:t.arrival,arrive:t.arrive,known:Number.isInteger(t.delay),proxy:!!t.departureProxy,
   ...(t.stationEstimate?{stationEstimate:true}:{})
  })));
  return {index,candidates,leaveBy:c.leaveBy,first:row(c.first),next:row(c.next),
   options:c.options.map(o=>({start:o.start,chosen:row(o.chosen)}))};
 });
 const selected=results[0].options?.[0].chosen??null;
 const alternative=results.slice(1).flatMap(r=>{
  const x=r.options?.[0].chosen;
  return x&&!x.fragile&&selected&&selected.arrival-x.arrival>=5?[{index:r.index,...x}]:[];
 }).sort((a,b)=>a.arrival-b.arrival)[0];
 const best=alternative||selected;
 return json({version:1,revision:String(asOf),day:day.ymd,asOf,expiresAt,deadline,results,
  phase:'beforeLeaving',selection:results[0].first??null,suggestion:best?{index:best.index??0,arrival:best.arrival,
   tripIds:best.path.map(t=>t.tripId),firstDeparture:best.path[0].depart,eventKey:best.eventKey}:null,
  impact:{deadline,savedMinutes:best&&selected?selected.arrival-best.arrival:null,
   usualLateBy:deadline!=null&&selected?Math.max(0,selected.arrival-deadline):null},coverage:{scope:'comparedRoutes',complete:false}});
}
