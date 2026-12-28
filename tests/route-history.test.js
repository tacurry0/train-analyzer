import {test} from 'node:test';
import assert from 'node:assert/strict';
import {connections} from '../dist/connection.js';
import {withHistory} from '../dist/recent.js';
import {searchBoards,withPast} from '../dist/boards.js';
import {routeBoard} from '../dist/station-estimates.js';
import {checkedBoard} from '../dist/decision.js';
import worker from '../worker.js';

const ts=Date.parse('2026-12-29T08:14:00+09:00');
const stops=Array.from({length:19},(_,i)=>['s'+i,'駅'+i]);
stops[0]=['SeibuShinjuku','西武新宿'];
stops[1]=['Takadanobaba','高田馬場'];
stops[18]=['Kodaira','小平'];
const line={id:'Seibu.Shinjuku',stops};
const row=(time,kind='準急')=>({time,kind,number:'',end:'西武新宿',arrival:time+26,from:18,to:1,approx:true,departureProxy:true});
const legacy={ts,scheduled:true,station:true,rows:[row(494),row(499,'各駅停車'),row(502,'急行'),row(508),row(512,'各駅停車')]};
const path=(board,choice=[])=>{
 const part=(...pairs)=>({ts,rows:pairs.map(([time,arrival])=>({time,arrival,number:String(time)}))});
 const parts=[board,part([508,519],[530,541]),part([523,530],[547,554])];
 const data=searchBoards(parts,ts,4,'depart',470);
 return connections(data,choice,ts,4).stages;
};
test('08:14 cold start, 07:50 departure request and overtaking express in a three-leg route',()=>{
 const board=routeBoard(legacy,line,18,1);
 assert.ok(board.rows.every(t=>t.time>=494));
 assert.equal(checkedBoard(board).past.length,0);
 const first=path(board);
 assert.deepEqual(first[0].rows.slice(0,2).map(t=>[t.depart,t.arrive,t.delay,t.past]),[[472,524,null,true],[474,504,null,true]]);
 assert.deepEqual(first.map(s=>s.picked.depart),[472,530,547]);
 assert.deepEqual(path(board,[first[0].rows[1]]).map(s=>s.picked.depart),[474,508,523]);
 assert.equal(board.rows[0].arrival,526);
});
test('legacy fallback respects changes of timetable, service day, direction and explicit non-stops',()=>{
 for(const altered of [{rows:legacy.rows.slice(1)},{historyMinutes:180},{ts:ts+86400000},{ts:Date.parse('2027-03-15T08:14:00+09:00')}]){
  assert.equal(routeBoard({...legacy,...altered},line,18,1).past.length,0);
 }
 assert.equal(routeBoard(legacy,line,1,18).past.length,0);
 const cancelled={...row(472,'各駅停車'),wasCancelled:true};
 const rejected={...row(474,'急行'),stopVerified:false};
 assert.ok(!routeBoard({...legacy,past:[cancelled,rejected]},line,18,1).past.some(t=>[472,474].includes(t.time)));
});
test('estimated history from either Android or the Worker remains selectable only in past mode',()=>{
 for(const source of [{past:[row(483)]},{stationEstimates:[{...row(483),stationEstimate:true,approx:false}]}]){
  const b=routeBoard({...legacy,...source,rows:[],historyMinutes:180},line,18,1);
  assert.equal(b.rows.length,0);
  assert.equal(connections([b],[],ts).stages[0].picked,null);
  assert.equal(connections([withPast(b,ts,470)],[],ts).stages[0].picked.depart,483);
 }
});
test('refresh merges cached schedules with fresh history, without stale live position or cancelled trains',()=>{
 const cached={ts:ts-30*60000,rows:[{time:468,arrival:480,number:'A',at:ts-1800000,until:ts-1740000,delay:3,loc:'小平'},
  {time:475,arrival:500,number:'B',cancelled:true},{time:490,arrival:523,number:'C'}]};
 const current={ts,rows:[],past:[{time:468,arrival:480,number:'A'},{time:475,arrival:500,number:'B'}]};
 const b=withHistory(current,cached);
 const history=connections([withPast(b,ts,470)],[],ts).stages[0].rows;
 assert.deepEqual(history.map(t=>t.depart),[471,490]);
 assert.equal(history[0].delay,null);
 assert.equal(history[0].loc,'位置未確認');
 assert.equal(withHistory({ts,rows:[]},{...cached,ts:ts-181*60000}).past.length,0);
 const early=Date.parse('2026-12-29T03:01:00+09:00');
 assert.equal(withHistory({ts:early,rows:[]},{ts:early-120000,rows:[{time:180}]}).past.length,0);
});
test('Worker queries without observation history include past station estimates only with history=180',async t=>{
 t.mock.method(Date,'now',()=>ts);
 const railway='odpt.Railway:'+line.id,station=i=>'odpt.Station:'+line.id+'.'+stops[i][0];
 t.mock.method(globalThis,'fetch',async value=>{
  const u=new URL(value),type=u.pathname.split(':').at(-1);
  if(type==='Railway')return Response.json([{'owl:sameAs':railway,'odpt:descendingRailDirection':'in',
   'odpt:stationOrder':stops.map(([,ja],i)=>({'odpt:station':station(i),'odpt:stationTitle':{ja}}))}]);
  if(type!=='StationTimetable')return Response.json([]);
  const origin=u.searchParams.get('odpt:station')===station(18);
  const r=(time,kind)=>({'odpt:departureTime':time,'odpt:trainType':'odpt.TrainType:Seibu.'+kind,'odpt:destinationStation':[station(0)]});
  return Response.json([{'odpt:railway':railway,'odpt:railDirection':'in',
   'odpt:stationTimetableObject':[r(origin?'07:54':'08:24','Express'),r(origin?'08:14':'08:46','SemiExpress')]}]);
 });
 for(const history of [false,true]){
  const url='https://test/api/departures?line=Seibu.Shinjuku&from=18&to=1'+(history?'&history=180':'');
  const resp=await worker.fetch(new Request(url),{ODPT_CHALLENGE_KEY:'test'});
  const data=await resp.json();
  assert.deepEqual(data.stationEstimates.map(t=>t.time),history?[474,494]:[494]);
  assert.equal(data.historyMinutes,history?180:undefined);
  assert.equal(data.rows.length,0);
 }
});
