import {connections} from '../dist/connection.js';
import {canon,makeGraph} from '../dist/network.js';
import {hm} from '../dist/jc-data.js';
import {boardFor,getNetwork,ops} from './rail.js';

const json=(value,status=200)=>Response.json(value,{status,headers:{'Cache-Control':'private, no-store','X-Content-Type-Options':'nosniff'}});

// Compact route summary for the Android home-screen widget:
// GET /api/summary?a=国分寺&b=渋谷[&via=新宿][&transfer=3]
export async function railSummary(req,env){
 const q=new URL(req.url).searchParams;
 const a=canon(q.get('a')||''),b=canon(q.get('b')||''),via=canon(q.get('via')||'');
 const transfer=[0,3,5,10].includes(+q.get('transfer'))?+q.get('transfer'):3;
 if(!a||!b||a===b)return json({error:'乗車駅と降車駅を指定してください。'},400);
 try{
  const lines=(await Promise.all(Object.keys(ops).map(op=>getNetwork(env,op).catch(()=>[])))).flat();
  if(!lines.length)return json({error:'路線情報を取得できません。'},502);
  const graph=makeGraph(lines);
  if(!graph.stations.has(a)||!graph.stations.has(b)||(via&&!graph.stations.has(via)))
   return json({error:'駅が見つかりません。'},404);
  const paths=graph.search(a,b,via);
  if(!paths.length)return json({error:'経路が見つかりません。'},404);
  const legs=paths[0];
  const name=k=>graph.stations.get(k)?.name||k;
  const parts=await Promise.all(legs.map(leg=>boardFor(env,leg.line,leg.from,leg.to).catch(()=>null)));
  const now=Date.now();
  const {stages}=connections(parts,[],now,transfer);
  const first=stages[0]?.picked,last=stages.at(-1)?.picked;
  const delayMax=Math.max(0,...stages.flatMap(s=>s.rows.slice(0,5).map(t=>t.delay||0)));
  return json({
   label:name(a)+' → '+name(b),
   updatedAt:now,
   depart:first?hm(first.depart):null,
   arrive:last&&last.arrive!==null?hm(last.arrive):null,
   duration:first&&last&&last.arrive!==null?last.arrive-first.depart:null,
   delayMax,
   transfers:legs.length-1,
   minutesUntil:first?Math.max(0,first.depart-Math.floor(((now+9*3600000)%86400000)/60000)):null,
   around:(()=>{const leg=legs[0],line=graph.byId.get(leg.line);if(!line)return[];
    const dir=Math.sign(leg.to-leg.from)||1;
    return [leg.from-dir,leg.from,leg.from+dir].map(i=>line.stops[i]?.[1]||'');})(),
   legs:legs.map((leg,i)=>({
    line:graph.byId.get(leg.line)?.name||leg.line,
    code:graph.byId.get(leg.line)?.code||'',
    color:graph.byId.get(leg.line)?.color||'#317859',
    from:name(leg.a),to:name(leg.b),
    depart:stages[i]?.picked?hm(stages[i].picked.depart):null,
    delay:stages[i]?.picked?.delay??null
   })),
   trains:(stages[0]?.rows||[]).slice(0,3).map(t=>({
    depart:hm(t.depart),time:hm(t.time),kind:t.kind,end:t.end||'行先不明',
    delay:t.delay,loc:t.loc
   }))
  });
 }catch{
  return json({error:'情報を取得できません。'},502);
 }
}
