import {connections} from '../dist/connection.js';
import {jst,minutes,isTime} from '../dist/core.js';
import {holidayDates,hm} from '../dist/jc-data.js';
import {boardFor,allowedLine} from './rail.js';

// Web Push (RFC 8030 / 8291 / 8292) with plain WebCrypto, no dependencies.
export const b64uEncode=buf=>{
 const bytes=buf instanceof Uint8Array?buf:new Uint8Array(buf);
 let s='';for(const b of bytes)s+=String.fromCharCode(b);
 return btoa(s).replace(/\+/g,'-').replace(/\//g,'_').replace(/=+$/,'');
};
export const b64uDecode=str=>{
 const s=String(str).replace(/-/g,'+').replace(/_/g,'/');
 return Uint8Array.from(atob(s+'='.repeat((4-s.length%4)%4)),c=>c.charCodeAt(0));
};
const concat=(...parts)=>{
 const out=new Uint8Array(parts.reduce((n,p)=>n+p.length,0));
 let at=0;for(const p of parts){out.set(p,at);at+=p.length}
 return out;
};
const text=s=>new TextEncoder().encode(s);
async function hmac(key,data){
 const k=await crypto.subtle.importKey('raw',key,{name:'HMAC',hash:'SHA-256'},false,['sign']);
 return new Uint8Array(await crypto.subtle.sign('HMAC',k,data));
}

export async function encryptPayload(subscription,plaintext){
 const uaPublic=b64uDecode(subscription.keys.p256dh);
 const auth=b64uDecode(subscription.keys.auth);
 const server=await crypto.subtle.generateKey({name:'ECDH',namedCurve:'P-256'},true,['deriveBits']);
 const serverPublic=new Uint8Array(await crypto.subtle.exportKey('raw',server.publicKey));
 const uaKey=await crypto.subtle.importKey('raw',uaPublic,{name:'ECDH',namedCurve:'P-256'},false,[]);
 const secret=new Uint8Array(await crypto.subtle.deriveBits({name:'ECDH',public:uaKey},server.privateKey,256));
 const prkKey=await hmac(auth,secret);
 const ikm=await hmac(prkKey,concat(text('WebPush: info\0'),uaPublic,serverPublic,Uint8Array.of(1)));
 const salt=crypto.getRandomValues(new Uint8Array(16));
 const prk=await hmac(salt,ikm);
 const cek=(await hmac(prk,concat(text('Content-Encoding: aes128gcm\0'),Uint8Array.of(1)))).slice(0,16);
 const nonce=(await hmac(prk,concat(text('Content-Encoding: nonce\0'),Uint8Array.of(1)))).slice(0,12);
 const key=await crypto.subtle.importKey('raw',cek,{name:'AES-GCM'},false,['encrypt']);
 const cipher=new Uint8Array(await crypto.subtle.encrypt({name:'AES-GCM',iv:nonce},key,concat(text(plaintext),Uint8Array.of(2))));
 const header=new Uint8Array(21);
 header.set(salt,0);
 new DataView(header.buffer).setUint32(16,4096);
 header[20]=serverPublic.length;
 return concat(header,serverPublic,cipher);
}

async function vapidHeaders(env,endpoint){
 const jwk=JSON.parse(env.VAPID_PRIVATE_KEY);
 const publicKey=b64uEncode(concat(Uint8Array.of(4),b64uDecode(jwk.x),b64uDecode(jwk.y)));
 const header=b64uEncode(text(JSON.stringify({typ:'JWT',alg:'ES256'})));
 const claims=b64uEncode(text(JSON.stringify({
  aud:new URL(endpoint).origin,
  exp:Math.floor(Date.now()/1000)+12*3600,
  sub:'mailto:takarei@muse.ai'
 })));
 const signingInput=header+'.'+claims;
 const key=await crypto.subtle.importKey('jwk',jwk,{name:'ECDSA',namedCurve:'P-256'},false,['sign']);
 const signature=await crypto.subtle.sign({name:'ECDSA',hash:'SHA-256'},key,text(signingInput));
 return {Authorization:'vapid t='+signingInput+'.'+b64uEncode(signature)+', k='+publicKey};
}

export async function sendPush(env,subscription,payload){
 const body=await encryptPayload(subscription,JSON.stringify(payload));
 const res=await fetch(subscription.endpoint,{
  method:'POST',
  headers:{
   ...await vapidHeaders(env,subscription.endpoint),
   'Content-Encoding':'aes128gcm',
   'Content-Type':'application/octet-stream',
   TTL:'3600',
   Urgency:'high'
  },
  body
 });
 return res.status;
}

// ---- subscriptions ----
const json=(value,status=200)=>Response.json(value,{status,headers:{'Cache-Control':'private, no-store','X-Content-Type-Options':'nosniff'}});
async function subKey(endpoint){
 const digest=await crypto.subtle.digest('SHA-256',text(endpoint));
 return 'sub:'+b64uEncode(digest);
}
function validSubscription(s){
 try{
  const url=new URL(s?.endpoint);
  return url.protocol==='https:'&&s.keys&&b64uDecode(s.keys.p256dh).length===65&&b64uDecode(s.keys.auth).length>=16;
 }catch{return false}
}
function validRecord(r){
 return validSubscription(r?.subscription)&&
  Array.isArray(r.legs)&&r.legs.length>=1&&r.legs.length<=4&&
  r.legs.every(l=>allowedLine(l.line)&&Number.isInteger(l.from)&&Number.isInteger(l.to)&&l.from>=0&&l.to>=0&&l.from<200&&l.to<200&&l.from!==l.to&&typeof l.aName==='string'&&l.aName.length<=30)&&
  typeof r.label==='string'&&r.label.length<=60&&
  r.options&&[1,3,5,10].includes(r.options.limit)&&[0,3,5,10].includes(r.options.transfer)&&
  isTime(r.options.start)&&isTime(r.options.end)&&r.options.start<r.options.end&&
  Array.isArray(r.options.days)&&r.options.days.length>=1&&r.options.days.every(d=>Number.isInteger(d)&&d>=0&&d<7)&&
  typeof r.options.skip==='boolean';
}
export async function subscribe(req,env){
 if(!env.SUBS)return json({error:'通知の保存先が未設定です。'},503);
 let record;
 try{record=await req.json()}catch{return json({error:'形式を確認してください。'},400)}
 if(!validRecord(record))return json({error:'通知設定を確認してください。'},400);
 const stored={subscription:record.subscription,legs:record.legs,label:record.label,options:record.options,state:null,updatedAt:Date.now()};
 await env.SUBS.put(await subKey(record.subscription.endpoint),JSON.stringify(stored));
 return json({ok:true});
}
export async function unsubscribe(req,env){
 if(!env.SUBS)return json({error:'通知の保存先が未設定です。'},503);
 let body;
 try{body=await req.json()}catch{return json({error:'形式を確認してください。'},400)}
 if(typeof body?.endpoint!=='string')return json({error:'形式を確認してください。'},400);
 await env.SUBS.delete(await subKey(body.endpoint));
 return json({ok:true});
}
export async function testPush(req,env,ctx){
 if(!env.SUBS||!env.VAPID_PRIVATE_KEY)return json({error:'通知が未設定です。'},503);
 let body;
 try{body=await req.json()}catch{return json({error:'形式を確認してください。'},400)}
 if(typeof body?.endpoint!=='string')return json({error:'形式を確認してください。'},400);
 const raw=await env.SUBS.get(await subKey(body.endpoint));
 if(!raw)return json({error:'先に通知を有効化してください。'},404);
 const record=JSON.parse(raw);
 const send=()=>sendPush(env,record.subscription,{
  title:'Train Analyzer｜テスト通知',
  body:record.label+' の遅延通知が有効です。画面を閉じていても届いています。',
  id:'test',until:Date.now()+3600000,severity:'ok',url:'./route.html'
 });
 // Delayed so the user can close the page first and prove closed-screen delivery.
 const delay=Math.min(120,Math.max(0,Number(body.delaySeconds)||0));
 if(delay&&ctx){
  ctx.waitUntil(new Promise(resolve=>setTimeout(resolve,delay*1000)).then(send).catch(()=>{}));
  return json({ok:true,scheduled:delay});
 }
 const status=await send();
 return json({ok:status>=200&&status<300,status});
}

// ---- periodic delay check (cron, every minute) ----
// Check from 30 minutes before the window so the first notice can arrive
// before leaving home; only trains departing inside the window count.
export function dueNow(options,now=Date.now()){
 const day=jst(now),minute=minutes(day.hm);
 if(!options.days.includes(day.day))return false;
 if(options.skip&&holidayDates.has(day.ymd))return false;
 return minute>=minutes(options.start)-30&&minute<=minutes(options.end);
}
export function legSummary(rows,options){
 const inWindow=rows.filter(t=>t.time>=minutes(options.start)&&t.time<=minutes(options.end)&&t.delay!==null);
 const late=inWindow.filter(t=>t.delay>=options.limit);
 return {known:inWindow.length,count:late.length,max:late.length?Math.max(...late.map(t=>t.delay)):0};
}
export function shouldNotify(prev,next,limit){
 if(!next.known)return false;
 if(next.max>=limit)return !prev||prev.max<limit||Math.abs(next.max-prev.max)>=3;
 return !!prev&&prev.max>=limit;
}
async function checkRecord(env,key,record,now){
 if(!dueNow(record.options,now))return;
 const parts=await Promise.all(record.legs.map(leg=>boardFor(env,leg.line,leg.from,leg.to).catch(()=>null)));
 if(parts.some(p=>!p))return;
 const {stages}=connections(parts,[],now,record.options.transfer);
 const summaries=stages.map(stage=>legSummary(stage.rows,record.options));
 const today=jst(now).ymd;
 const prev=record.state?.date===today?record.state.legs:null;
 const lines=[];
 summaries.forEach((s,i)=>{
  if(!shouldNotify(prev?.[i],s,record.options.limit))return;
  lines.push(s.max>=record.options.limit
   ?record.legs[i].aName+'発 '+s.count+'本が'+record.options.limit+'分以上の遅れ（最大約'+s.max+'分）'
   :record.legs[i].aName+'発の遅れは'+record.options.limit+'分未満に戻りました');
 });
 record.state={date:today,legs:summaries};
 await env.SUBS.put(key,JSON.stringify(record));
 if(!lines.length)return;
 const late=summaries.some(x=>x.max>=record.options.limit);
 const first=stages[0]?.picked,last=stages.at(-1)?.picked;
 if(first&&last&&last.arrive!==null)
  lines.push('次発 '+hm(first.depart)+' '+record.legs[0].aName+'発 → '+hm(last.arrive)+'着（目安・所要'+(last.arrive-first.depart)+'分）');
 const status=await sendPush(env,record.subscription,{
  title:(late?'⚠️ 遅れています｜':'✅ 遅れが解消｜')+record.label,
  body:lines.join('\n')+'\n'+hm(minutes(jst(now).hm))+'確認',
  id:'delay',until:now+3600000,severity:late?'late':'ok',url:'./route.html'
 });
 if(status===404||status===410)await env.SUBS.delete(key);
}
export async function checkSubscriptions(env,now=Date.now()){
 if(!env.SUBS||!env.VAPID_PRIVATE_KEY)return;
 const list=await env.SUBS.list({prefix:'sub:'});
 for(const entry of list.keys){
  const raw=await env.SUBS.get(entry.name);
  if(!raw)continue;
  try{await checkRecord(env,entry.name,JSON.parse(raw),now)}catch{/* retry next minute */}
 }
}
