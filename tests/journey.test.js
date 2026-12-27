import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {compare,missed,checkedBoard,branchGain,transferOffer} from '../dist/decision.js';
import {evaluate,decide} from '../dist/commute.js';
import worker from '../worker.js';
import {makeGraph} from '../dist/network.js';
const f=JSON.parse(readFileSync(new URL('journey.fixture.json',import.meta.url)));
const now=Date.parse('2026-12-25T07:30:00+09:00');
const train=(number,time,arrival,delay=0)=>({number,time,arrival,kind:'各駅停車',delay,at:now,until:now+60000});
const boards=(delay={})=>f.legs.map(leg=>({ts:now,rows:leg.map(([id,a,b])=>train(id,a,b,delay[id]))}));
for(const x of f.cases)test('十条→池袋→高田馬場 '+x.leave+' '+JSON.stringify(x.delay),()=>{
 const r=compare(boards(x.delay),now,{...f,leave:x.leave});
 const pick=r.chosen;
 assert.deepEqual(pick.path.map(t=>t.number),x.path);
 assert.equal(pick.end,x.eta);assert.equal(pick.slack,x.slack);
 assert.equal(pick.fragile,x.slack<=1);
});
test('比較、乗り遅れ、前倒しの境界を区別する',()=>{
 const plan=compare(boards(),now,{...f,leave:455});
 assert.deepEqual(plan.options.map(o=>o.chosen.end),[486,486,494]);
 assert.equal(plan.leaveBy,460);
 assert.equal(missed(boards(),plan.chosen.path,1,now,4).end,494);
 assert.equal(compare(boards({B:3}),now,{...f,leave:455}).leaveBy,455);
 const p={walk:10,to:2,threshold:3,watch:{step:3,transfer:4,deadline:490,leave:460,advance:true,urgent:true}};
 const assess=b=>evaluate(p,b,[],{series:[0,0]},now);
 const s=assess(boards({B:3}));
 assert.equal(s.option.advanceBy,5);assert.equal(s.arrival-s.option.end,8);
 const weak=boards({B:3});weak[0].rows[1].departureProxy=true;
 assert.equal(assess(weak).option,undefined);
 const strict={...p,watch:{...p.watch,sensitivity:2}};
 assert.equal(decide(strict,assess(weak)).kind,"delay");
 assert.equal(decide(strict,{...assess(weak),arrival:486}),null);
 const last=decide(p,s);
 assert.equal(decide(p,assess(boards({B:3,Y1:2})),last),null);
});
test('代理時刻と駅数概算を区別し、通過便を推薦しない',()=>{
 const board={ts:now,rows:[{...train('x',452,464),approx:true,kind:'特急'},
  {...train('a',455,485),departureProxy:true},{...train('b',461,481),departureProxy:true}]};
 const c=compare([board],now);
 assert.equal(c.first.end-c.chosen.end,4);
 assert.equal(c.chosen.proxy,true);
 assert.equal(checkedBoard(board).rows.length,2);
 assert.equal(checkedBoard(board).unverified,true);
});
test('徒歩の境界、期限切れ、前営業日、欠測',()=>{
 const b={ts:now,rows:[train('1',469,500),train('2',468,490,2)]};
 assert.equal(compare([b],now,{walk:10,leave:460}).chosen.t.number,'2');
 assert.equal(compare([b],now+60000,{walk:10,leave:460}).chosen,null);
 assert.equal(compare([b],now+86400000).chosen,null);
 assert.equal(compare([null],now).chosen,null);
});
test('通過前の分岐候補と僅差の維持',()=>{
 const line=(id,stops)=>({id,stops:stops.map(x=>[x,x]),name:id});
 const g=makeGraph([line('JR-East.SaikyoKawagoe',['十条','池袋','渋谷']),line('JR-East.Yamanote',['池袋','渋谷','池袋'])]);
 assert.ok(g.search('十条','渋谷').some(v=>v.length===2&&v[1].a==='池袋'));
 assert.ok(branchGain({end:509},{end:503}));
 assert.ok(!branchGain({end:504},{end:503}));
 assert.ok(!branchGain({end:509},{end:503,proxy:true}));
});
test('比較APIは未対応の路線や条件を取得前に拒否',async()=>{
 for(const body of ['%',JSON.stringify({routes:[]}),JSON.stringify({routes:[[{line:'unknown',from:1,to:2}]]})]){
  const r=await worker.fetch(new Request('https://test/api/v1/journey/evaluate',{method:'POST',headers:{'Content-Type':'application/json'},body}),{});
  assert.equal(r.status,400);
 }
});
test('駅時刻表の行先だけで小平への停車を判断しない',async t=>{
 t.mock.method(Date,'now',()=>now);
 const id='Seibu.Shinjuku',railway='odpt.Railway:'+id;
 const station=n=>'odpt.Station:'+id+'.'+n;
 t.mock.method(globalThis,'fetch',async value=>{
  const url=new URL(value),type=url.pathname.split(':').at(-1);
  if(type==='Railway')return Response.json([{'owl:sameAs':railway,'odpt:ascendingRailDirection':'out',
   'odpt:stationOrder':['高田馬場','小平','本川越'].map(n=>({'odpt:station':station(n),'odpt:stationTitle':{ja:n}}))}]);
  if(type!=='StationTimetable')return Response.json([]);
  const at=url.searchParams.get('odpt:station')===station('高田馬場');
  const row=(kind,no)=>({'odpt:departureTime':at?'07:50':'08:20','odpt:trainNumber':no,
   'odpt:trainType':'odpt.TrainType:Seibu.'+kind,'odpt:destinationStation':[station('本川越')]});
  return Response.json([{'odpt:railway':railway,'odpt:railDirection':'out','odpt:stationTimetableObject':
   at?[row('LimitedExpress',''),row('Local','777')]:[row('Local','777')]}]);
 });
 const env={ODPT_CHALLENGE_KEY:'test'};
 const options={line:id,from:0,to:1};
 const board=await worker.fetch(new Request('https://test/api/departures?line='+id+'&from=0&to=1'),env);
 assert.deepEqual((await board.json()).rows.map(t=>t.kind),['各駅停車']);
 const all=await worker.fetch(new Request('https://test/api/station?line='+id+'&from=0&dir=1'),env);
 assert.equal((await all.json()).rows.length,2);
 const r=await worker.fetch(new Request('https://test/api/v1/journey/evaluate',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({routes:[[options]]})}),env);
 assert.equal(r.status,200);
 const out=await r.json();
 assert.equal(out.results[0].first.proxy,true);
 assert.deepEqual(out.results[0].candidates[0].map(t=>[t.depart,t.arrive,t.proxy]),[[470,500,true]]);
 assert.equal(out.results[0].first.arrival,500);
 assert.equal(out.selection.path[0].evidence.arrival,'departureProxy');
 assert.equal(out.suggestion.tripIds[0],out.selection.path[0].tripId);
 assert.equal(out.impact.usualLateBy,null);
});
test('直通からの乗換は同一列車で分岐前かつ時刻が確かな場合のみ',()=>{
 const current={...train('B',445,489),loc:'板橋 → 池袋'};
 const stop={...current,arrival:456,remainingStops:1},next={ts:now,rows:[train('Y1',462,483)]};
 const check=t=>transferOffer(current,{inTransit:[t]},next,now,4,null);
 assert.equal(check(stop).next.number,'Y1');
 for(const patch of [{remainingStops:0},{loc:'池袋付近'},{number:'A'},{until:now},{departureProxy:true}]){
  assert.equal(check({...stop,...patch}),null);
 }
 assert.equal(transferOffer(current,{inTransit:[stop,stop]},next,now,4,null),null);
});

test('サーバー比較の停止時も既存の機能照会は有効',async()=>{
 const env={JOURNEY_COMPARISON:'off'};
 const r=await worker.fetch(new Request('https://test/api/capabilities'),env);
 assert.equal((await r.json()).journey,0);
 const off=await worker.fetch(new Request('https://test/api/v1/journey/evaluate',{method:'POST'}),env);
 assert.equal(off.status,404);
});
