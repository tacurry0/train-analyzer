import test from 'node:test';
import assert from 'node:assert/strict';
import {searchBoards} from '../dist/boards.js';
import {connections} from '../dist/connection.js';
import {decide} from '../cloud/morning.js';
import {selectWidget} from '../cloud/widget.js';
import worker from '../worker.js';

const now=Date.parse('2026-12-25T07:40:00+09:00');
const row=(time,arrival,delay=0)=>({time,arrival,delay,number:String(time),at:now,until:now+60000});
const part=(...rows)=>({ts:now,rows});
const trip=[part(row(468,480,2),row(474,489),row(480,496)),part(row(484,508),row(485,515),row(493,520))];
test('出発指定は遅れを反映し、到着指定は乗換可能な最終候補を選ぶ',()=>{
 assert.equal(searchBoards(trip,now,3,'depart',470)[0].rows[0].time,468);
 const x=searchBoards(trip,now,3,'arrive',515);
 assert.equal(x[0].latest.depart,470);
 assert.equal(connections(x,[x[0].latest],now,3).stages.at(-1).picked.arrive,515);
 assert.equal(searchBoards(trip,now,3,'arrive',508)[0].rows.length,0);
 assert.equal(searchBoards(trip,now,3,'last')[0].latest.depart,474);
});
test('終電は運休を除外。日付をまたぐ最終接続',()=>{
 const x=[part(row(1420,1437),row(1435,1455)),part(row(1440,1455),{...row(1460,1470),cancelled:true})];
 assert.equal(searchBoards(x,now,3,'last')[0].latest.depart,1420);
});
test('運行情報の鮮度と一部取得を区別する',()=>{
 const x=part(row(470,490),{...row(475,495),until:now-1});
 assert.equal(selectWidget(x,{},now).status,'partial');
 assert.equal(selectWidget(x,{limit:1},now).status,'live');
 assert.equal(selectWidget(x,{},now+61000).status,'timetable');
 assert.equal(selectWidget({...x,unavailable:'live'},{},now).status,'error');
});
test('遅延発生と拡大の個別設定。非通知でも比較基準を記録',()=>{
 const p={threshold:3,watch:{step:3,initial:false,growth:true}};
 const state=decide(p,{lag:4,series:[4]});
 assert.equal(state.notify,false);
 assert.equal(decide(p,{lag:5,series:[5]},state),null);
 assert.equal(decide(p,{lag:7,series:[7]},state).notify,true);
 p.watch.growth=false;
 assert.equal(decide(p,{lag:7,series:[7]},state),null);
 assert.equal(decide(p,{lag:0,series:[],cancel:true},state).kind,'cancel');
});
test('API対応状況に秘密情報を含めない',async()=>{
 const r=await worker.fetch(new Request('https://local/api/capabilities'),{SUBS:{},FCM_CLIENT:'unconfigured'});
 assert.deepEqual(await r.json(),{version:4,release:'4.2.1',candidateRows:2,journey:1,commute:1,ride:1,history:180,nearby:true,widget:true,station:true,train:true,android:false});
});
