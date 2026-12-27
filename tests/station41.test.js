import test from 'node:test';
import assert from 'node:assert/strict';
import {boardAlert,boardRows,closest} from '../dist/station-view.js';
import points from '../dist/station-points.js';
import {makeGraph} from '../dist/network.js';
import {position} from '../dist/position.js';

test('方面ごとに2本、接近案内・発車順は1本。選択した便が消えたら先頭へ',()=>{
 const rows=['A','B','C'].map(id=>({id}));
 assert.deepEqual(boardRows(rows,'B',false,false),rows.slice(1));
 assert.deepEqual(boardRows(rows,'B',true,false),[rows[1]]);
 assert.deepEqual(boardRows(rows,'B',false,true),[rows[0]]);
 assert.deepEqual(boardRows(rows,'old',false,false),rows.slice(0,2));
 assert.deepEqual(boardRows(rows,'C',false,false),[rows[2]]);
 assert.deepEqual(boardRows([],null,true,false),[]);
});

test('運休と運転見合わせを該当路線で警告。回復・古い情報は除外',()=>{
 const now=200000;
 const alert=(message,ts=now)=>boardAlert({ts,message},[],now);
 assert.equal(alert('運転を見合わせています').title,'運行情報');
 assert.equal(alert('一部運休').title,'運行情報');
 assert.equal(alert('運休はありません'),null);
 assert.equal(alert('運転見合わせ後、再開しました'),null);
 assert.equal(alert('運転見合わせ',now-120000),null);
 assert.equal(alert('回復傾向'),null);
});

test('大幅な遅れは観測の有効期間に限り表示',()=>{
 const now=200000,train={at:now-1000,until:now+5000,delay:10};
 const check=(changes,opts={})=>boardAlert({ts:now,...opts},[{...train,...changes}],now);
 assert.equal(check({}).text,'最大10分の遅れ');
 assert.equal(check({delay:9}),null);
 assert.equal(check({until:now}),null);
 assert.equal(check({},{stale:true}),null);
 assert.equal(check({at:now+120000}),null);
});

test('近くの駅は現在の路線情報に存在する駅だけを近い順にまとめる',()=>{
 const graph=makeGraph([{id:'JR-East.ChuoRapid',stops:[['a','新宿'],['b','中野'],['c','高尾']]}]);
 const hits=closest(graph,points,35.69,139.70);
 assert.deepEqual(hits.map(x=>x.key),['新宿','中野']);
 assert.ok(hits[0].metres<500);
 assert.deepEqual(closest(graph,points,NaN,139),[]);
 assert.deepEqual(closest(graph,[['Tobu','中野',35.69,139.70]],35.69,139.70),[]);
 assert.equal(closest(graph,[['JR-East','新宿',35.69,139.70],['JR-East','新宿',35.69,139.71]],35.69,139.70).length,1);
});

test('巣鴨から大塚へ走行中の図は巣鴨から始まり逆向きは描かない',()=>{
 const line={id:'JR-East.Yamanote',stops:['駒込','巣鴨','大塚','池袋','目白','駒込'].map(n=>[n,n])};
 assert.deepEqual(position(line,{from:3,to:4},'巣鴨 → 大塚'),{stops:['巣鴨','大塚','池袋'],near:false});
 assert.equal(position(line,{from:3,to:4},'大塚 → 巣鴨'),null);
});
