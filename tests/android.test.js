import {test} from 'node:test';
import assert from 'node:assert/strict';
import {androidPayload,androidWindow,delayUpdate,checkAndroid} from '../cloud/android.js';
import worker from '../worker.js';

const now=Date.parse('2026-12-25T07:40:00+09:00');
const p={id:101,version:now,line:'JR-East.SaikyoKawagoe',from:2,dir:-1,walk:10,limit:2,kinds:[],
 excludePaid:false,start:460,duration:30,threshold:3,skip:true,pause:0,days:[1,2,3,4,5]};
const sample={installation:'12345678-1234-4111-a222-111111111111',token:'A'.repeat(100),plans:[p]};
const env=()=>{
 const db=new Map();
 return {db,SUBS:{put:async(k,v)=>db.set(k,v),get:async k=>db.get(k),delete:async k=>db.delete(k)},
  FCM_CLIENT:JSON.stringify({appId:'app',apiKey:'public',projectId:'sample',packageName:'jp.tacurry.itsumono.board',senderId:'1'}),
  FCM_SERVICE_ACCOUNT:JSON.stringify({project_id:'sample',private_key:'test-only',client_email:'example@example.org'})};
};
const enroll=(e,data,method='POST')=>worker.fetch(new Request('https://example.org/api/android/alerts',{method,body:JSON.stringify(data)}),e);
test('Android への公開設定はパッケージを照合し秘密情報を含まない',async()=>{
 const config=e=>worker.fetch(new Request('https://test/api/android/config?app=jp.tacurry.itsumono.board'),e);
 assert.equal((await config({})).status,503);
 const e=env(),reply=await config(e);
 assert.equal(reply.status,200);
 const data=await reply.json();
 assert.equal(data.enabled,true);
 assert.ok(!JSON.stringify(data).includes('test-only'));
 assert.equal((await worker.fetch(new Request('https://test/api/android/config?app=other'),e)).status,503);
 await checkAndroid({});
});
test('端末登録と削除は Web Push の購読に影響しない',async()=>{
 const e=env();
 e.db.set('sub:browser','web');
 assert.equal((await enroll(e,sample)).status,200);
 assert.ok(e.db.has('android:'+sample.installation));
 assert.equal((await enroll(e,{...sample,plans:[{...p,dir:0}]})).status,400);
 assert.equal((await enroll(e,{...sample,plans:[{...p,walk:65}]})).status,400);
 assert.equal((await enroll(e,{...sample,installation:'invalid'})).status,400);
 assert.equal((await enroll(e,{installation:sample.installation},'DELETE')).status,200);
 assert.deepEqual([...e.db.keys()],['sub:browser']);
});
test('日本時間の曜日・休止・年越し・日付をまたぐ出発を考慮',()=>{
 assert.equal(androidWindow(p,now),now);
 assert.equal(androidWindow(p,now-1),null);
 assert.equal(androidWindow(p,now+1800000),null);
 assert.equal(androidWindow({...p,pause:Math.ceil(now/86400000)},now),null);
 assert.equal(androidWindow(p,now+7*86400000),null);
 const overnight=Date.parse('2026-12-25T23:53:00+09:00');
 assert.equal(androidWindow({...p,start:-7,days:[6]},overnight+600000),overnight);
});
test('同じ遅れ・欠測・1分未満の遅れを解消扱いにしない',()=>{
 const show=(prev,delay,seconds)=>delayUpdate(prev,{delay,seconds},3);
 assert.equal(show(null,0),false);
 assert.equal(show(null,3),true);
 assert.equal(show(3,4),false);
 assert.equal(show(3,6),true);
 assert.equal(show(8,2),true);
 assert.equal(show(8,null),false);
 assert.equal(show(8,0,30),false);
 assert.equal(show(8,0,0),true);
});

test('FCM の予約キーを使わず乗車駅と対象便を照合できる',()=>{
 const row={number:'11A',time:467,end:'新宿',delay:6};
 const data=androidPayload(p,row,now+90000);
 assert.equal(data.stationIndex,String(p.from));
 assert.equal(Object.hasOwn(data,'from'),false);
 assert.ok(Object.values(data).every(value=>typeof value==='string'));
 assert.deepEqual(JSON.parse(data.row),row);
});

test('見守り登録と配信機能の判定、経路情報の検証',async()=>{
 const e=env();
 const cfg=await worker.fetch(new Request('https://test/api/android/config?app=jp.tacurry.itsumono.board'),e);
 assert.equal((await cfg.json()).morning,1);
 const watch={leave:460,deadline:520,transfer:3,step:3,count:5,sensitivity:1,recovery:true,urgent:true,
  normal:false,advance:true,onward:[{line:'JR-East.Yamanote',from:1,dir:1,to:4}],alt:[]};
 const base={...p,start:390,duration:80,to:1,watch};
 assert.equal((await enroll(e,{...sample,plans:[base]})).status,200);
 assert.equal((await enroll(e,{...sample,plans:[{...base,watch:{...watch,count:100}}]})).status,400);
 assert.equal((await enroll(e,{...sample,plans:[{...base,watch:{...watch,onward:[{line:'bad'}]}}]})).status,400);
});
