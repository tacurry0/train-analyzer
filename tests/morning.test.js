import test from 'node:test';
import assert from 'node:assert/strict';
import {watchCycle,signals,observe,evaluate,decide,validMorning} from '../cloud/morning.js';
import {checkMorning} from '../cloud/android.js';
const now=Date.parse('2026-12-25T07:23:00+09:00');
const leg={line:'JR-East.ChuoRapid',from:2,to:0,dir:-1};
const watch={leave:460,deadline:520,transfer:3,step:3,count:5,sensitivity:1,
 recovery:true,urgent:true,normal:false,advance:true,onward:[leg],alt:[]};
const p={...leg,id:101,version:1,start:390,duration:80,walk:10,threshold:3,watch};
const train=(time,arrival,delay=0,at=now,loc='赤羽付近')=>({time,arrival,delay,loc,
 number:time+'A',end:'新宿',at,until:at+90000});
const b=(...rows)=>({rows,ts:now});
const signal={series:[1,2,3,6,7]};
const parts=[b(train(452,476),train(462,483),train(470,490,7)),b(train(486,516),train(493,519),train(500,527))];
test('出発前の監視時間・区間数・IDの検証',()=>{
 assert.ok(validMorning(p));
 for(const patch of [{count:0},{leave:480},{alt:[{...leg,line:'fake'}]},{onward:Array(8).fill(leg)}])
  assert.ok(!validMorning({...p,watch:{...watch,...patch}}));
});
test('徒歩に間に合う前の便と、乗り換えを含む到着時間を比較する',()=>{
 const result=evaluate(p,parts,[],signal,now);
 assert.equal(result.scheduled,519);
 assert.equal(result.arrival,527);
 assert.equal(result.option.leave,452);
 assert.equal(result.option.end,516);
 assert.equal(result.option.pins.length,2);
 const event=decide(p,result);
 assert.equal(event.kind,'deadline');
 assert.equal(decide(p,result,event),null);
 assert.equal(evaluate(p,parts,[b(train(471,510))],signal,now).option.early,false);
});
test('先行便の遅れを使うのは試算のみ。未観測の前の便に急がせない',()=>{
 const data=[b({...train(462,483),at:null,delay:null},{...train(470,490),at:null,delay:null}),parts[1]];
 const result=evaluate(p,data,[],{series:[5,6,7]},now);
 assert.ok(result.projected);
 assert.equal(result.lag,6);
 assert.equal(result.option,undefined);
 assert.equal(result.arrival,527);
 assert.ok(!evaluate(p,data,[],{series:[7,0,0]},now).projected);
});
test('停滞は連続した異なる観測からのみ判定し、古い位置は破棄',()=>{
 let h=[];
 for(const n of [0,2,4]){
  const at=now+n*60000;
  h=observe(h,b(train(470,490,n,at)),at);
  h=observe(h,b(train(470,490,n,at)),at);
 }
 assert.equal(h[0].trace.length,3);
 const s=signals(h,now+240000,470,5);
 assert.equal(s.stopped,true);
 assert.equal(s.spot,'赤羽付近');
 assert.deepEqual(signals(h,now+400000,470,5).series,[]);
 assert.deepEqual(observe(h,b(),now+65*60000),[]);
});
test('遅れ発生、拡大、回復を一度だけ通知し欠測時は回復しない',()=>{
 const state=decide(p,{series:[0,3,4]});
 assert.equal(state.kind,'delay');
 assert.equal(decide(p,{series:[4,5]},state),null);
 const worse=decide(p,{series:[4,7]},state);
 assert.equal(worse.d,7);
 assert.equal(decide(p,{series:[]},worse),null);
 assert.equal(decide(p,{series:[1,1]},worse).kind,'recovery');
 assert.equal(decide(p,{series:[0,0]}),null);
});
test('同じ方面を共有し、KVとプッシュの重複を防ぐ。送信失敗は再試行可能',async()=>{
 let calls=0,writes=0,posts=0;
 const cache=new Map();
 const env={SUBS:{get:async k=>cache.get(k),put:async(k,v,o)=>{
  if(k.startsWith('watch-line:')){writes++;assert.equal(o.expirationTtl,3600)}
  cache.set(k,v);
 }}};
 const analyze=watchCycle(env,now,async()=>{calls++;return b(train(455,490,3),train(461,500,5))});
 const rule={...p,to:null,watch:{...watch,onward:[],deadline:-1}};
 const run=()=>checkMorning(env,'android:test',{},rule,now,now-30000,analyze,async(e,r,q,s)=>{
  assert.equal(s.kind,'delay');posts++;return posts===1?'retry':'ok';
 });
 await run();await run();await run();await analyze({...rule,id:102});
 assert.equal(calls,1);assert.equal(writes,1);assert.equal(posts,2);
});
test('前の便が2分遅れて7:50発なら、通常の出発時刻でも乗車候補になる',()=>{
 const data=[b(train(468,485,2),train(470,490,7)),parts[1]];
 const s=evaluate(p,data,[],signal,now);
 assert.equal(s.catch,470);
 assert.equal(s.arrival,519);
 assert.equal(s.option,undefined);
});
test('到着へ影響がない場合の設定と回復通知オフ',()=>{
 const rule={...p,watch:{...watch,sensitivity:2}};
 assert.equal(decide(rule,{series:[3,4],lag:4}),null);
 const quiet=decide({...p,watch:{...watch,recovery:false}},{series:[1,0]},{kind:'delay',d:6});
 assert.equal(quiet.kind,'recovery');
 assert.equal(quiet.notify,false);
});
