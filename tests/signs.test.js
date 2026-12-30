import {test} from 'node:test';
import assert from 'node:assert/strict';
import {connections,candidatePair,boardHeading} from '../dist/connection.js';
import {railColor,railText,departureSignal} from '../dist/boards.js';
import {androidConfig} from '../cloud/android.js';

const now=Date.parse('2026-12-28T07:40:00+09:00');
const train=(number,time,arrival,delay=0)=>({number,time,arrival,delay,at:now,until:now+60000});
const board=(...rows)=>({ts:now,rows});
function kodaira(delay){
 return [
  board(train('急行',463,486,delay),train('各停',467,501),train('後続',480,505)),
  board(...[489,493,497,501,505,509].map(t=>train('JY'+t,t,t+4)))
 ];
}
for(const [delay,arrival,dep,final] of [[0,486,493,497],[2,488,493,497],[5,491,497,501]]){
 test('高田馬場での接続、遅れ'+delay+'分',()=>{
  const pinned=connections(kodaira(0),[],now,4).stages[0].picked;
  const {stages:[a,b]}=connections(kodaira(delay),[pinned],now,4);
  assert.equal(a.picked.arrival,486);
  assert.equal(a.picked.arrive,arrival);
  assert.equal(b.after,arrival+4);
  assert.deepEqual(candidatePair(b).map(t=>t.depart),[dep,dep+4]);
  assert.equal(b.picked.arrive,final);
  assert.equal(b.picked.arrival,final);
 });
}
test('2本目を選んでも表示行を維持し、その先だけ再計算',()=>{
 const boards=kodaira(2);
 const [first]=connections(boards,[],now,4).stages;
 const [a,b]=connections(boards,[first.rows[1]],now,4).stages;
 assert.deepEqual(candidatePair(a,first.picked.id).map(t=>t.time),[463,467]);
 assert.deepEqual(candidatePair(b).map(t=>t.time),[505,509]);
 assert.equal(b.picked.arrive,509);
});
test('乗れなくなった固定便以降の選択はすべて再計算',()=>{
 const third=board(train('1',505,510),train('2',510,520));
 const before=connections([...kodaira(2),third],[],now,4).stages;
 const pins=before.map(x=>x.picked);
 pins[2]=before[2].rows[1];
 const {stages}=connections([...kodaira(5),third],pins,now,4);
 assert.deepEqual(stages.map(s=>s.picked.depart),[468,497,505]);
});
test('遅れの期限切れ・到着不明・接続なしを別々に扱う',()=>{
 const parts=kodaira(5);
 const [a,b]=connections(parts,[],now+60001,4).stages;
 assert.equal(a.picked.delay,null);
 assert.equal(b.picked.time,493);
 // Without a pin the 07:47 local overtakes the delayed 07:43 express.
 assert.equal(connections(parts,[],now,4).stages[0].picked.number,'各停');
 parts[0].rows[1].arrival=null;
 const missing=connections(parts,[],now,4).stages[1];
 assert.equal(missing.after,null);
 assert.deepEqual(candidatePair(missing),[]);
 parts[0].rows[1].arrival=501;
 const last=connections([parts[0],board(train('終了',490,496))],[],now,4).stages[1];
 assert.equal(last.after,505);
 assert.deepEqual(candidatePair(last),[]);
});
test('駅案内の方面表記を区間・環状線の進行方向から作る',()=>{
 const line=(name,id,names)=>({name,id,stops:names.map(s=>[s,s]),asc:'InnerLoop',desc:'OuterLoop'});
 assert.equal(boardHeading(line('西武新宿線','Seibu.Shinjuku',['西武新宿','高田馬場','小平']),2,1).direction,'高田馬場・西武新宿方面');
 const y=line('山手線','JR-East.Yamanote',['池袋','高田馬場','新大久保','新宿','渋谷','品川','池袋']);
 assert.equal(boardHeading(y,1,3).direction,'新宿・渋谷方面');
 assert.equal(boardHeading(y,1,3).title,'山手線（内回り）');
});
test('並行インストール版の通知設定は個別登録時だけ返す',async()=>{
 const cfg={projectId:'p',apiKey:'key',appId:'a',senderId:'id',packageName:'primary'};
 const env={SUBS:{},FCM_CLIENT:JSON.stringify(cfg),FCM_SERVICE_ACCOUNT:JSON.stringify({project_id:'p',client_email:'e',private_key:'test'})};
 const req=new Request('https://test/api/android/config?app=jp.tacurry.itsumono.guide42');
 assert.equal(androidConfig(req,env).status,503);
 env.FCM_CLIENT_GUIDE42=JSON.stringify({...cfg,packageName:'jp.tacurry.itsumono.guide42'});
 assert.equal((await androidConfig(req,env).json()).enabled,true);
});

test('発車標は路線記号の色を保ち、暗い路線色を文字に使うときは明るくする',()=>{
 assert.equal(railColor({color:'#00A8B5'}),'#00A8B5');
 for(const line of [undefined,{}, {color:'red'},{color:'#000; color:blue'}])
  assert.equal(railColor(line),'#99aabd');
 for(const color of ['#000000','#101570','#00A8B5','#eb5c01','#9FB01C','#ffffff']){
  const [r,g,b]=railText({color}).match(/\d+/g).map(Number);
  assert.ok(.2126*r+.7152*g+.0722*b>153);
  assert.ok(Math.max(r,g,b)<=255);
 }
});
test('発車時刻が同じでも定刻、未確認、1分未満の遅れは分ける',()=>{
 for(const delay of [undefined,null,-1])assert.equal(departureSignal({delay}),'unknown');
 assert.equal(departureSignal({delay:0}),'checked');
 assert.equal(departureSignal({delay:0,seconds:35}),'slight');
});
