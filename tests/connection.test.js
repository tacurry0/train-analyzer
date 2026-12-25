import test from 'node:test';
import assert from 'node:assert/strict';
import {railBoard,reduceRuns} from '../cloud/rail.js';
import {connections} from '../dist/connection.js';
import {service} from '../dist/jc-data.js';
const now=Date.parse('2026-12-25T08:00:00+09:00');
const trip=(time,arrival,delay=null)=>({time,arrival,number:String(time),delay,at:now,until:now+90000});
const part=(...rows)=>({ts:now,rows});
const first=part(trip(485,503,4),trip(490,512));
const second=part(trip(502,520,4),trip(503,521,4),trip(507,524),trip(511,530),trip(512,533));
test('遅れ込みの到着と同じ分に出る便を含み、それより前は除外',()=>{
 const [a,b]=connections([first,second],[],now).stages;
 assert.equal(a.picked.depart,489);
 assert.equal(a.picked.arrive,507);
 assert.deepEqual(b.rows.map(t=>t.depart),[507,507,511,512]);
 assert.equal(b.picked.arrive,525);
});
test('最初の便を変えると、2回目の乗換先まで順に絞る',()=>{
 const third=part(trip(525,539),trip(533,550));
 const parts=[first,second,third];
 const a=connections(parts,[],now).stages;
 const b=connections(parts,[a[0].rows[1].id],now).stages;
 assert.equal(a[2].picked.depart,525);
 assert.equal(b[1].picked.depart,512);
 assert.equal(b[2].picked.depart,533);
});
test('期限切れで時刻表に戻り、前の到着不明・終電後は次の候補なし',()=>{
 assert.equal(connections([first,second],[],now+100000).stages[1].after,503);
 for(const missing of [null,{error:true},part(),part(trip(490,null)),part(trip(500,535))]){
  assert.equal(connections([missing,second],[],now).stages[1].rows.length,0);
 }
});
test('日付をまたぐ乗継と2時間超の経路',()=>{
 const parts=[part(trip(1430,1445)),part(trip(1444,1460),trip(1445,1465))];
 assert.equal(connections(parts,[],now).stages[1].picked.depart,1445);
});
test('到着時刻優先、途中駅の発時刻しかなければ目安のフラグ',()=>{
 const line={id:'JR-East.ChuoRapid',stops:[['A','甲'],['B','乙']]};
 const raw=[true,false].map((arrival,i)=>({'odpt:railway':'odpt.Railway:'+line.id,'odpt:trainNumber':String(i),'odpt:calendar':'odpt.Calendar:Weekday','odpt:trainTimetableObject':[{'odpt:departureStation':'A','odpt:departureTime':'08:05'},{'odpt:departureStation':'B','odpt:departureTime':'08:20','odpt:arrivalTime':arrival?'08:18':undefined}]}));
 const runs=reduceRuns(raw,line.id,service(now));
 const {rows}=railBoard(line,[line],runs,[],0,1,now);
 assert.deepEqual(rows.map(t=>[t.arrival,t.departureProxy]),[[498,false],[500,true]]);
});

import {observations} from '../dist/connection.js';
import {railDepartures,railCatalog} from '../cloud/rail.js';
test('乗継前の遅れを別表示し、該当便の遅れとして扱わない',()=>{
 const line=part(trip(491,496,3),trip(498,510,4),trip(520,545));
 line.inTransit=[trip(474,487,8)];
 const {stages}=connections([first,line],[],now);
 assert.deepEqual(observations(line,now).map(t=>t.delay),[8,4,3]);
 assert.equal(stages[1].picked.delay,null);
 assert.equal(stages[1].picked.depart,520);
 assert.equal(stages[1].picked.arrive,545);
 assert.equal(observations(line,now+91000).length,0);
});
test('固定した1本目の発車後は走行中の同じ列車で接続を再計算、到着後は解除',()=>{
 const chosen=connections([first],[],now).stages[0].picked;
 const later=now+11*60000;
 const next=part(trip(495,521));
 next.inTransit=[{...trip(485,503,7),at:later,until:later+90000}];
 const track=connections([next,second],[chosen],later);
 assert.equal(track.stages[0].picked.aboard,true);
 assert.equal(track.stages[0].picked.arrive,510);
 assert.equal(track.stages[1].picked.time,511);
 assert.equal(connections([next],[],later).stages[0].picked.time,495);
 assert.equal(connections([next],[chosen],now+31*60000).stages[0].picked,null);
});
test('発車済みを参考表示に分離し、逆方向・到着済み・番号重複・期限切れを除く',()=>{
 const line={id:'JR-East.ChuoRapid',stops:[['A','甲'],['B','乙'],['C','丙'],['D','丁']]};
 const runs=Array.from({length:6},(_,i)=>({number:String(i),dir:'in',stops:[['A',475,-1],['B',480,-1],['C',490,-1],['D',495,-1]]}));
 const raw=runs.map(t=>({'odpt:railway':'odpt.Railway:'+line.id,'odpt:railDirection':'in','odpt:trainNumber':t.number,'odpt:fromStation':'B','dc:date':new Date(now).toISOString(),'odpt:delay':120}));
 raw[1]['odpt:railDirection']='out';raw[2]['odpt:fromStation']='C';raw[3]['dc:date']=new Date(now-400000).toISOString();raw.push(raw[4]);raw[5]['odpt:delay']=null;
 const result=railBoard(line,[line],runs,raw,0,2,now);
 assert.equal(result.rows.length,0);
 assert.deepEqual(observations({...result,ts:now},now).map(t=>t.number),['0']);
});
test('JRと都営の駅を統合し範囲外を拒否',async t=>{
 t.mock.timers.enable({apis:['Date'],now});
 const urls=[];
 t.mock.method(globalThis,'fetch',async url=>{
  urls.push(url.hostname);
  return Response.json(['JR-East.ChuoRapid','Toei.Shinjuku'].map(id=>({'owl:sameAs':'odpt.Railway:'+id,'odpt:stationOrder':['A','B'].map(ja=>({'odpt:station':ja,'odpt:stationTitle':{ja}}))})));
 });
 const res=await railCatalog(null,{ODPT_CHALLENGE_KEY:'placeholder'});
 assert.deepEqual((await res.json()).map(x=>x.id),['JR-East.ChuoRapid','Toei.Shinjuku']);
 assert.equal((await railDepartures(new Request('https://test.example/api/departures?line=Toei.Shinjuku&from=0&to=2'),{})).status,400);
 assert.ok(urls.includes('api-public.odpt.org'));
});

test('乗り換え最低分数より短い接続は候補から外す',()=>{
 const {stages}=connections([first,second],[],now,3);
 assert.equal(stages[1].arrive,507);
 assert.equal(stages[1].after,510);
 assert.ok(stages[1].rows.every(t=>t.depart>=510));
 assert.equal(stages[1].picked.depart,511);
});

import {makeGraph,mergeLegs} from '../dist/network.js';
test('同一路線の経由駅は乗り換えに数えず区間を割らない',()=>{
 const merged=mergeLegs([
  {line:'TokyoMetro.Tozai',from:0,to:2,a:'a',b:'c',cost:20},
  {line:'TokyoMetro.Tozai',from:2,to:4,a:'c',b:'e',cost:20},
  {line:'Toei.Shinjuku',from:0,to:1,a:'e',b:'f',cost:15}
 ]);
 assert.equal(merged.length,2);
 assert.deepEqual([merged[0].from,merged[0].to,merged[0].b],[0,4,'e']);
 const lines=[
  {id:'TokyoMetro.Tozai',name:'東西線',code:'T',color:'#009bbf',stops:[['A','甲'],['B','乙'],['C','丙'],['D','丁']]},
  {id:'Toei.Shinjuku',name:'新宿線',code:'S',color:'#6cbb5a',stops:[['D','丁'],['E','戊']]}
 ];
 const graph=makeGraph(lines);
 const paths=graph.search('甲','戊','乙');
 assert.ok(paths.length);
 for(const path of paths)for(let i=1;i<path.length;i++)assert.notEqual(path[i].line,path[i-1].line);
 assert.equal(paths[0].length,2);
});

import {encryptPayload,b64uEncode,b64uDecode,dueNow,legSummary,shouldNotify} from '../cloud/push.js';
test('Web Pushペイロードを購読者鍵で復号できる',async()=>{
 const ua=await crypto.subtle.generateKey({name:'ECDH',namedCurve:'P-256'},true,['deriveBits']);
 const uaPublic=new Uint8Array(await crypto.subtle.exportKey('raw',ua.publicKey));
 const auth=crypto.getRandomValues(new Uint8Array(16));
 const sub={keys:{p256dh:b64uEncode(uaPublic),auth:b64uEncode(auth)}};
 const body=await encryptPayload(sub,'{"title":"テスト"}');
 const salt=body.slice(0,16),serverPublic=body.slice(21,86),cipher=body.slice(86);
 const serverKey=await crypto.subtle.importKey('raw',serverPublic,{name:'ECDH',namedCurve:'P-256'},false,[]);
 const secret=new Uint8Array(await crypto.subtle.deriveBits({name:'ECDH',public:serverKey},ua.privateKey,256));
 const hmac=async(key,data)=>{
  const k=await crypto.subtle.importKey('raw',key,{name:'HMAC',hash:'SHA-256'},false,['sign']);
  return new Uint8Array(await crypto.subtle.sign('HMAC',k,data));
 };
 const cat=(...ps)=>{const o=new Uint8Array(ps.reduce((n,p)=>n+p.length,0));let a=0;for(const p of ps){o.set(p,a);a+=p.length}return o};
 const enc=s=>new TextEncoder().encode(s);
 const ikm=await hmac(await hmac(auth,secret),cat(enc('WebPush: info\0'),uaPublic,serverPublic,Uint8Array.of(1)));
 const prk=await hmac(salt,ikm);
 const cek=(await hmac(prk,cat(enc('Content-Encoding: aes128gcm\0'),Uint8Array.of(1)))).slice(0,16);
 const nonce=(await hmac(prk,cat(enc('Content-Encoding: nonce\0'),Uint8Array.of(1)))).slice(0,12);
 const key=await crypto.subtle.importKey('raw',cek,{name:'AES-GCM'},false,['decrypt']);
 const plain=new Uint8Array(await crypto.subtle.decrypt({name:'AES-GCM',iv:nonce},key,cipher));
 assert.equal(new TextDecoder().decode(plain.slice(0,-1)),'{"title":"テスト"}');
 assert.equal(plain.at(-1),2);
 assert.deepEqual([...b64uDecode(b64uEncode(uaPublic))],[...uaPublic]);
});
test('通知の対象時間帯と再通知の判定',()=>{
 const options={days:[5],skip:true,start:'08:15',end:'08:45',limit:3,transfer:3};
 // 2026-12-25 is a Friday.
 assert.equal(dueNow(options,Date.parse('2026-12-25T07:44:00+09:00')),false);
 assert.equal(dueNow(options,Date.parse('2026-12-25T07:45:00+09:00')),true);
 assert.equal(dueNow(options,Date.parse('2026-12-25T08:45:00+09:00')),true);
 assert.equal(dueNow(options,Date.parse('2026-12-25T08:46:00+09:00')),false);
 assert.equal(dueNow(options,Date.parse('2026-12-26T08:00:00+09:00')),false);
 const rows=[{time:500,delay:2},{time:510,delay:5},{time:520,delay:null},{time:600,delay:9}];
 assert.deepEqual(legSummary(rows,options),{known:2,count:1,max:5});
 assert.equal(shouldNotify(null,{known:2,count:1,max:5},3),true);
 assert.equal(shouldNotify({max:5},{known:2,count:1,max:6},3),false);
 assert.equal(shouldNotify({max:5},{known:2,count:1,max:8},3),true);
 assert.equal(shouldNotify({max:5},{known:2,count:0,max:0},3),true);
 assert.equal(shouldNotify({max:5},{known:0,count:0,max:0},3),false);
});

test('列車位置の取得だけでは定刻にならず、期限切れのチェックも残さない',()=>{
 const observed={...trip(502,520,0),seconds:0};
 const posOnly={...trip(503,521,null),loc:'巣鴨 → 大塚'};
 const stale={...trip(504,522,0),until:now};
 const part={ts:now,rows:[observed,posOnly,stale]};
 const rows=connections([part],[],now).stages[0].rows;
 assert.deepEqual(rows.map(t=>t.delay),[0,null,null]);
 assert.equal(rows[1].loc,'巣鴨 → 大塚');
 assert.equal(rows[2].loc,'位置未確認');
 assert.equal(connections([part],[],now+90001).stages[0].picked.delay,null);
});
test('明示された運休便を選択済みでも乗り継ぎの基準から外す',()=>{
 const a={...trip(500,520,0),cancelled:true};
 const b=trip(505,525,0);
 const part={ts:now,rows:[a,b]};
 const pinned=connections([{...part,rows:[{...a,cancelled:false}]}],[],now).stages[0].picked;
 assert.equal(connections([part],[pinned],now).stages[0].picked.time,505);
});
