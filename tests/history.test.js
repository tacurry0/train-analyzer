import {test} from 'node:test';
import assert from 'node:assert/strict';
import {railBoard} from '../cloud/rail.js';
import {searchBoards,withPast} from '../dist/boards.js';
import {connections} from '../dist/connection.js';
const now=Date.parse('2026-12-26T11:02:00+09:00');
const t=(time,arrival)=>({time,arrival,number:'N'+time,end:'大崎'});
const parts=[{ts:now,rows:[t(665,671)],past:[{...t(642,649),pastDelay:1}]},
 {ts:now,rows:[t(664,670)],past:[t(652,658),t(655,661)]}];
function search(mode,time,data=parts){
 const boards=searchBoards(data,now,3,mode,time);
 return connections(boards,[boards[0]?.latest],now,3).stages.map(s=>s.picked?.depart);
}
test('11:02に10:43の遅延便から過去の接続を検索。通常検索には過去の便を出さない',()=>{
 assert.deepEqual(search('depart',643),[643,655]);
 assert.deepEqual(search('arrive',661),[643,655]);
 assert.deepEqual(search('now'),[665,undefined]);
 assert.deepEqual(search('depart',481),[undefined,undefined]);
});
test('期限切れの位置と遅延は現在の情報として扱わない',()=>{
 const r={ts:now,rows:[],past:[{...t(640,655),delay:8,at:now-300000,until:now-1,loc:'池袋付近',pastDelay:2}]};
 const x=connections([withPast(r,now,630)],[],now).stages[0].picked;
 assert.equal(x.depart,642);assert.equal(x.delay,null);assert.equal(x.loc,'位置未確認');
});
test('乗車中と時刻表の重複、営業日をまたいだ記録',()=>{
 const r={ts:now,rows:[],past:[t(658,670)],inTransit:[{...t(658,670),delay:2,at:now,until:now+30000}]};
 const rows=connections([withPast(r,now,630)],[],now).stages[0].rows;
 assert.equal(rows.length,1);assert.equal(rows[0].depart,660);
 assert.equal(connections([withPast({...r,ts:now-86400000},now,630)],[],now).stages[0].rows.length,0);
});
test('Worker returns a limited history without changing the live feed',()=>{
 const l={id:'JR-East.Test',stops:[['A','十条'],['B','池袋']]};
 const runs=[480,482,645,665].map(time=>({number:String(time),stops:[['A',time,-1],['B',-1,time+6]],kind:'普通',end:'B'}));
 const board=railBoard(l,[l],runs,[],0,1,now,0,180);
 assert.deepEqual(board.past.map(r=>r.time),[482,645]);
 assert.deepEqual(board.rows.map(r=>r.time),[665]);
 assert.equal(board.past[0].delay,undefined);
 assert.equal(railBoard(l,[l],runs,[],0,1,now).past,undefined);
});
test('3時間の境界は遅れを含め、最新の定刻が古い遅れに優先する',()=>{
 const data={ts:now,rows:[],past:[{...t(480,490),pastDelay:2},{...t(645,650),pastDelay:3,delay:0,at:now,until:now+30000}]};
 const rows=connections([withPast(data,now,482)],[],now).stages[0].rows;
 assert.deepEqual(rows.map(x=>x.depart),[482,645]);
});
test('指定した到着期限と終電の検索',()=>{
 const data=[{ts:now,rows:[t(685,690),t(690,700),t(700,710)]},{ts:now,rows:[t(695,705),t(703,713)]}];
 assert.deepEqual(search('arrive',705,data),[685,695]);
 assert.deepEqual(search('last',0,data),[690,703]);
});
