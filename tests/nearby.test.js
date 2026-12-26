import {test} from 'node:test';
import assert from 'node:assert/strict';
import {nearby,locationLabel} from '../dist/nearby.js';
import {railBoard,getNetwork} from '../cloud/rail.js';

const now=Date.parse('2026-12-26T18:03:00+09:00');
test('one list spans 3 hours, deduplicates calls and respects actual connection time',()=>{
 const call={time:1080,number:'A',end:'池袋',arrival:1090};
 const live={...call,at:now,until:now+60000,delay:1,loc:'十条 → 板橋'};
 const feed={ts:now,past:[{time:902},{time:903},call],inTransit:[live],
  rows:[call,{...live,number:'B',time:1082,delay:5},{time:1083},{time:1086}]};
 const rows=nearby(feed,now,null,1086);
 assert.deepEqual(rows.map(t=>t.depart),[903,1081,1083,1086,1087]);
 assert.deepEqual(rows.map(t=>!!t.past),[true,true,false,false,false]);
 assert.deepEqual(rows.map(t=>t.blocked),[false,false,true,false,false]);
 assert.equal(locationLabel(rows[1],now),live.loc);
 assert.equal(locationLabel(rows[1],now+60000),'');
 assert.equal(nearby(feed,now,rows[1])[1].selected,true);
 assert.deepEqual(nearby(null,now),[]);
});
test('recorded position is timestamped, never live or carried to another day or duplicate',()=>{
 const l={id:'JR-East.Test',stops:[['A','十条'],['B','板橋'],['C','池袋']]};
 const run={number:'T',stops:[['A',1080,-1],['B',1085,1084],['C',-1,1088]],kind:'普通',end:'C'};
 const raw={'odpt:railway':'odpt.Railway:JR-East.Test','odpt:trainNumber':'T','odpt:fromStation':'Test.A','odpt:toStation':'Test.B','odpt:delay':60,'dc:date':new Date(now).toISOString()};
 const board=(ts,live=[],runs=[run],history=180)=>railBoard(l,[l],runs,live,0,2,ts,0,history);
 assert.equal(board(now,[raw]).inTransit[0].delay,1);
 const b=board(now+240000);
 assert.equal(b.past[0].pastDelay,1);
 assert.equal(b.past[0].historyLoc,'十条 → 板橋');
 assert.equal(b.past[0].loc,undefined);
 assert.equal(locationLabel(b.past[0],now+240000),'18:03頃 十条 → 板橋');
 assert.equal(locationLabel(b.past[0],now+10800001),'');
 assert.equal(board(now,[],[run,run]).past[0].historyLoc,undefined);
 assert.equal(board(now,[],[run],0).past,undefined);
 assert.equal(board(now+86400000).past[0].historyLoc,undefined);
});
test('concurrent requests share one read and can retry after an upstream outage',async t=>{
 const original=globalThis.fetch;
 t.after(()=>{globalThis.fetch=original});
 let count=0;
 globalThis.fetch=async()=>++count===1?new Response(null,{status:503}):Response.json([]);
 const read=()=>getNetwork({},'Toei');
 const result=await Promise.allSettled([read(),read()]);
 assert.ok(result.every(s=>s.status==='rejected'));
 assert.equal(count,1);
 assert.deepEqual(await Promise.all([read(),read()]),[[],[]]);
 assert.equal(count,2);
});
