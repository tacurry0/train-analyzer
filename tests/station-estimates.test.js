import {test} from 'node:test';
import assert from 'node:assert/strict';
import {connections,candidatePair} from '../dist/connection.js';
import {rank,checkedBoard} from '../dist/decision.js';
import {routeBoard,standaloneStage,estimateCalls} from '../dist/station-estimates.js';
import worker from '../worker.js';

const ts=Date.parse('2026-12-29T08:00:00+09:00');
const stops=Array.from({length:19},(_,i)=>['s'+i,({0:'西武新宿',1:'高田馬場',3:'中井',18:'小平'})[i]||'駅'+i]);
const line={id:'Seibu.Shinjuku',stops};
const train=(time,arrival)=>({number:'',kind:'準急',end:'西武新宿',time,arrival,from:18,to:1,approx:true,departureProxy:true});
const ss={ts,station:true,scheduled:true,rows:[train(483,509),train(488,514)]};
const baba={...ss,rows:[499,514,519,526].map(time=>({...train(time,time+4),from:1,to:0}))};
const leg=(...times)=>({ts,rows:times.map(([time,arrival])=>({number:String(time),time,arrival}))});
const toz=leg([518,529],[520,531],[525,536]),toe=leg([533,540],[537,544],[542,549]);

test('小平→高田馬場→九段下→馬喰横山: legacy timetable, choose next, recalculate both connections',()=>{
 const board=routeBoard(ss,line,18,1,baba);
 const path=[board,toz,toe];
 const walk=choice=>connections(path,choice,ts,4).stages;
 const first=walk([]);
 const pair=candidatePair(first[0]);
 assert.deepEqual(pair.map(t=>[t.depart,t.arrive,t.delay]),[[483,514,null],[488,519,null]]);
 assert.deepEqual(first.map(s=>s.picked.depart),[483,518,533]);
 assert.deepEqual(walk([pair[1]]).map(s=>s.picked.depart),[488,525,542]);
 assert.equal(checkedBoard(board).rows.length,0);
 assert.equal(rank(path,ts,4).length,0);
 assert.equal(routeBoard(ss,line,18,1,{...baba,ts:ts-86400000}).rows[0].arrival,509);
});

test('missing upstream board keeps downstream reference timetables out of the itinerary',()=>{
 const path=connections([null,toz,toe],[],ts,4);
 assert.ok(path.stages.every(s=>!s.picked));
 assert.equal(standaloneStage(toz,ts,480).independent,true);
 assert.equal(standaloneStage(toe,ts,480).picked.depart,533);
 assert.equal(standaloneStage(toz,ts+86400000,480),null);
});

test('no express at 中井, cancelled or excluded stops, wrong line, short turns, or duplicate calls',()=>{
 const t=ss.rows[0];
 assert.deepEqual(estimateCalls(line,18,3,[t],baba.rows),[]);
 assert.deepEqual(estimateCalls(line,18,1,[{...t,kind:'特急'},{...t,end:'中井'},{...t,cancelled:true},{...t,stopVerified:false}],baba.rows),[]);
 assert.equal(routeBoard(ss,{...line,id:'Seibu.Ikebukuro'},18,1,baba).rows.length,0);
 const departures=ss.rows.map(r=>({...r,arrival:null}));
 assert.equal(estimateCalls(line,18,1,departures,[baba.rows[1]]).length,1);
 assert.equal(estimateCalls(line,18,1,departures,[]).length,0);
});

test('Worker keeps timetable estimates separate and gives exact references priority',async t=>{
 t.mock.method(Date,'now',()=>ts);
 const id=line.id,railway='odpt.Railway:'+id,station=i=>'odpt.Station:'+id+'.s'+i;
 t.mock.method(globalThis,'fetch',async value=>{
  const u=new URL(value),type=u.pathname.split(':').at(-1);
  if(type==='Railway')return Response.json([{'owl:sameAs':railway,'odpt:descendingRailDirection':'in',
   'odpt:stationOrder':stops.map(([,ja],i)=>({'odpt:station':station(i),'odpt:stationTitle':{ja}}))}]);
  if(type!=='StationTimetable')return Response.json([]);
  const source=u.searchParams.get('odpt:station')===station(18);
  const row=(time,ref)=>({'odpt:departureTime':time,'odpt:trainTimetable':ref,
   'odpt:trainType':'odpt.TrainType:Seibu.SemiExpress','odpt:destinationStation':[station(0)]});
  return Response.json([{'odpt:railway':railway,'odpt:railDirection':'in',
   'odpt:stationTimetableObject':[row(source?'08:03':'08:34'),row(source?'08:08':'08:39','odpt.TrainTimetable:Seibu.ref')]}]);
 });
 const env={ODPT_CHALLENGE_KEY:'test'};
 const result=await worker.fetch(new Request('https://test/api/departures?line='+id+'&from=18&to=1'),env);
 const data=await result.json();
 assert.deepEqual(data.rows.map(t=>t.time),[488]);
 assert.deepEqual(data.stationEstimates.map(t=>[t.time,t.arrival]),[[483,514]]);
 const r=await worker.fetch(new Request('https://test/api/v1/journey/evaluate',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({routes:[[{line:id,from:18,to:1}]]})}),env);
 const out=await r.json();
 assert.equal(out.results[0].candidates[0][0].stationEstimate,true);
 assert.equal(out.selection.path[0].time,488);
});
