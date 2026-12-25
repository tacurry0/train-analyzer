import {test} from 'node:test';
import assert from 'node:assert/strict';
import {railBoard} from '../cloud/rail.js';
import {selectWidget,railWidget} from '../cloud/widget.js';
import {position} from '../dist/position.js';

const now=Date.parse('2026-12-25T07:40:00+09:00');
const row=(time,delay,arrival,kind='快速')=>({time,delay,arrival,kind,at:now,until:now+90000});
const board={ts:now,rows:[row(461,0,483),row(465,3,489),row(468,2,500),row(469,0,495),row(471,0,490,'中央特快')]};
test('徒歩10分・7:48+2分を含み7:49定刻を除外する',()=>{
 const r=selectWidget(board,{walk:10},now);
 assert.equal(r.threshold,470);
 assert.deepEqual(r.rows.map(t=>t.depart),[470,471]);
 assert.deepEqual(selectWidget(board,{ready:now+600000},now+60000).rows.map(t=>t.depart),[470,471]);
 assert.deepEqual(selectWidget(board,{walk:10,arrival:true},now).rows.map(t=>t.arrive),[490,502]);
 assert.deepEqual(selectWidget(board,{walk:10,kinds:['快速']},now).rows.map(t=>t.time),[468]);
});
test('遅れの期限切れ・追加料金・未確認の到着時刻',()=>{
 const b={ts:now,rows:[{...row(468,2,500),until:now-1},row(475,0,500,'拝島ライナー'),row(476,0,null)]};
 assert.equal(selectWidget(b,{walk:10,excludePaid:true,arrival:true},now).rows.length,0);
});
test('午前0時をまたぐ徒歩と同分発車',()=>{
 const ts=Date.parse('2026-12-25T23:55:00+09:00');
 const got=selectWidget({ts,rows:[{time:1444},{time:1445}]},{walk:10},ts);
 assert.deepEqual(got.rows.map(t=>t.depart),[1445]);
});
test('次駅通過の急行も含み、反対方向や比較駅通過を除く',()=>{
 const l={id:'Toei.Mita',asc:'up',desc:'down',stops:['A','B','C','D'].map(a=>[a,a])};
 const run=(end,dir)=>({kind:'急行',dir,end,stops:[['B',470,-1],[end,-1,480]]});
 const runs=[run('D','up'),run('A','down')];
 const get=to=>railBoard(l,[l],runs,[],1,to,now,1).rows;
 assert.deepEqual(get(null).map(r=>r.end),['D']);
 assert.equal(get(2).length,0);
 assert.equal(get(3)[0].arrival,480);
});
test('駅間と当駅を切り分け、逆向きや位置未確認なら推測しない',()=>{
 const l={id:'JR-East.Yamanote',stops:['高田馬場','目白','池袋','大塚','巣鴨'].map(n=>[n,n])};
 const loc=s=>position(l,{from:1,to:0},s);
 assert.deepEqual(loc('巣鴨 → 大塚').stops,['巣鴨','大塚','池袋','目白']);
 assert.equal(loc('大塚 → 巣鴨'),null);
 assert.equal(loc('目白付近').near,true);
 assert.equal(loc('位置未確認'),null);
});
test('不正な駅・時間・方向をAPI側でも拒否',async()=>{
 for(const q of ['from=1&dir=0','from=1&dir=1&walk=61','from=-1&dir=1']){
  assert.equal((await railWidget(new Request('https://local/api/widget?line=Toei.Mita&'+q),{})).status,400);
 }
});
test('Worker が路線・駅・方面で通過列車も含めて応答する',async t=>{
 const {default:worker}=await import('../worker.js');
 const {service}=await import('../dist/jc-data.js');
 const id='Toei.Mita',railway='odpt.Railway:'+id;
 const stop=n=>'odpt.Station:'+id+'.'+n;
 const day=service(Date.now());
 const later=day.minute+2;
 if(later>=1620)return t.skip('営業日切替直前');
 const time=String(Math.floor(later/60)).padStart(2,'0')+':'+String(later%60).padStart(2,'0');
 t.mock.method(globalThis,'fetch',async url=>{
  const type=String(url).split('?')[0].split(':').at(-1);
  const data=type==='Railway'?[{'owl:sameAs':railway,'odpt:ascendingRailDirection':'forward','odpt:stationOrder':['A','B','C'].map(n=>({'odpt:station':stop(n),'odpt:stationTitle':{ja:n}}))}]
   :type==='TrainTimetable'?[{'odpt:railway':railway,'odpt:railDirection':'forward','odpt:calendar':'odpt.Calendar:'+day.cal,'odpt:trainType':'odpt.TrainType:Toei.Express',
    'odpt:trainTimetableObject':[{'odpt:departureStation':stop('A'),'odpt:departureTime':time},{'odpt:arrivalStation':stop('C'),'odpt:arrivalTime':time}]}]:[];
  return Response.json(data);
 });
 const response=await worker.fetch(new Request('https://test/api/widget?line=Toei.Mita&from=0&dir=1'),{});
 assert.equal(response.status,200);
 const body=await response.json();
 assert.equal(body.rows[0].end,'C');
 assert.equal(body.rows[0].kind,'急行');
});
