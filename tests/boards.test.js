import test from 'node:test';
import assert from 'node:assert/strict';
import {atStation,fastest,baseline} from '../dist/boards.js';
import {service} from '../dist/jc-data.js';
import worker from '../worker.js';

const now=Date.parse('2026-12-25T07:40:00+09:00');
const row=(time,arrival,delay=0)=>({time,arrival,delay,at:now,until:now+120000});
const part=(...rows)=>({ts:now,rows});

test('最速着は先発の到着より早い接続も探索し、遅れと乗換分を反映する',()=>{
 const parts=[part(row(461,480),row(465,475)),part(row(478,490),row(483,505),row(484,500))];
 const result=fastest(parts,now,3);
 assert.deepEqual(result.map(r=>r.end),[500,490]);
 assert.deepEqual(result[1].path.map(t=>t.time),[465,478]);
 parts[0].rows[1].delay=1;
 assert.equal(fastest(parts,now,3)[1].end,500);
 assert.equal(baseline(parts,parts[0].rows[1],now,3)[1].time,478);
 assert.deepEqual(fastest([parts[0],null],now,3),[]);
});

test('駅指定は同一路線の重複を除いて両方向を表示し、終端の逆方向を出さない',()=>{
 const line={id:'JR-East.Hachiko',stops:['A','B','C'].map(n=>[n,n])};
 const graph={stations:new Map([['A',{members:[{line,i:0}]}],['B',{members:[{line,i:1},{line,i:1}]}]])};
 assert.deepEqual(atStation(graph,'A').map(b=>b.dir),[1]);
 assert.deepEqual(atStation(graph,'B').map(b=>b.dir),[1,-1]);
});

test('APIから得たJR路線を収録し、通過駅、番線、日付、未知の路線IDを検証する',async t=>{
 t.mock.method(Date,'now',()=>now);
 const id='JR-East.Hachiko', rail='odpt.Railway:'+id;
 const station=n=>'odpt.Station:'+id+'.'+n;
 const day=service(now);
 t.mock.method(globalThis,'fetch',async url=>{
  const type=String(url).split('?')[0].split(':').at(-1);
  if(type==='TrainInformation')return Response.json([
   {'odpt:trainInformationText':{ja:'全体'}},
   {'odpt:railway':'odpt.Railway:JR-East.Other','odpt:trainInformationText':{ja:'他線の運休'}},
   {'odpt:railway':[rail],'odpt:trainInformationText':{ja:'運転見合わせ'}}]);
  if(type==='Railway')return Response.json([{'owl:sameAs':rail,'odpt:ascendingRailDirection':'up',
    'odpt:stationOrder':['A','B','C'].map(n=>({'odpt:station':station(n),'odpt:stationTitle':{ja:n}}))}]);
  if(type==='TrainTimetable')return Response.json([{'odpt:railway':rail,'odpt:calendar':'odpt.Calendar:'+day.cal,
    'odpt:trainNumber':'101A','odpt:railDirection':'up','odpt:trainTimetableObject':[
     {'odpt:departureStation':station('A'),'odpt:departureTime':'07:48','odpt:platformNumber':3},
     {'odpt:arrivalStation':station('C'),'odpt:arrivalTime':'08:02'}]}]);
  return Response.json([]);
 });
 const get=path=>worker.fetch(new Request('https://test/api/'+path),{ODPT_CHALLENGE_KEY:'test'});
 assert.deepEqual((await (await get('lines')).json()).map(l=>l.id),[id]);
 const board=await (await get('station?line='+id+'&from=0&dir=1')).json();
 assert.equal(board.message,'運転見合わせ');
 assert.equal(board.rows[0].platform,'3');
 assert.equal(board.rows[0].end,'C');
 assert.equal(board.rows[0].delay,null);
 const url='train?line='+id+'&from=0&number=101A&time=468&date=';
 const {stops}=await (await get(url+day.ymd)).json();
 assert.deepEqual(stops,[{name:'A',dep:468,arr:-1,platform:'3'},{name:'C',dep:-1,arr:482}]);
 assert.equal((await get(url+'2026-12-24')).status,409);
 assert.equal((await get('station?line=JR-East.Unknown&from=0&dir=1')).status,400);
});
