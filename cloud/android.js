// Optional Android push. Scheduled boards and an active journey also work locally.
import {validMorning,watchCycle,decide} from './morning.js';
import {allowedLine,boardFor} from './rail.js';
import {b64uEncode} from './push.js';
import {selectWidget} from './widget.js';
import {holidayDates} from '../dist/jc-data.js';
const json=(data,status=200)=>Response.json(data,{status,headers:{'Cache-Control':'private, no-store'}});
const enc=new TextEncoder();
const clockDay=86400000,minute=60000,jst=9*3600000;
const client=(env,config=env.FCM_CLIENT)=>{
 if(!env.SUBS||!env.FCM_SERVICE_ACCOUNT||!config)return null;
 try{
  const {apiKey,appId,senderId,projectId,packageName}=JSON.parse(config);
  const account=JSON.parse(env.FCM_SERVICE_ACCOUNT);
  if(!apiKey||!appId||!senderId||!projectId||!account.client_email||!account.private_key||projectId!==account.project_id)return null;
  return {apiKey,appId,senderId,projectId,packageName,enabled:true,morning:1};
 }catch{return null}
};
export const androidReady=env=>!!client(env);
export function androidConfig(req,env){
 const app=new URL(req.url).searchParams.get('app');
 const primary=client(env);
 const cfg=primary&&[primary,client(env,env.FCM_CLIENT_GUIDE),client(env,env.FCM_CLIENT_GUIDE42),client(env,env.FCM_CLIENT_ROUTE42)]
  .find(c=>c&&c.packageName===app&&c.projectId===primary.projectId);
 if(cfg&&cfg.packageName===app&&cfg.projectId===primary.projectId)return json(cfg);
 return json({enabled:false},503);
}
const valid=(x,min,max)=>Number.isSafeInteger(x)&&x>=min&&x<=max;
function validPlan(p){
 return p&&valid(p.id,1,10000000)&&valid(p.version,1,Number.MAX_SAFE_INTEGER)&&
  typeof p.line==='string'&&allowedLine(p.line)&&valid(p.from,0,299)&&[1,-1].includes(p.dir)&&
  (p.to==null||valid(p.to,0,299)&&p.to!==p.from)&&valid(p.walk,0,60)&&typeof p.excludePaid==='boolean'&&
  Array.isArray(p.kinds)&&p.kinds.length<=60&&p.kinds.every(t=>typeof t==='string'&&t.length<=60)&&
  valid(p.limit,1,3)&&valid(p.start,-70,1439)&&valid(p.duration,1,p.watch?240:120)&&(!p.watch||validMorning(p))&&[1,3,5,10].includes(p.threshold)&&
  valid(p.pause,0,100000)&&typeof p.skip==='boolean'&&Array.isArray(p.days)&&p.days.length>0&&p.days.length<=7&&p.days.every(x=>valid(x,1,7));
}
export async function androidAlerts(req,env){
 if(!env.SUBS)return json({error:'inactive'},503);
 const body=await req.text();
 if(body.length>60000)return json({error:'size'},413);
 let r;try{r=JSON.parse(body)}catch{return json({error:'input'},400)}
 if(!/^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(r?.installation))return json({error:'id'},400);
 const key='android:'+r.installation;
 if(req.method==='DELETE'){await env.SUBS.delete(key);return json({ok:true})}
 if(!client(env))return json({error:'inactive'},503);
 if(typeof r.token!=='string'||!/^[a-zA-Z0-9_:\-.]{40,4096}$/.test(r.token)||
    !Array.isArray(r.plans)||r.plans.length>40||!r.plans.every(validPlan))return json({error:'input'},400);
 if(!r.plans.length){await env.SUBS.delete(key);return json({ok:true})}
 // Re-registration must not reset per-train delay history.
 await env.SUBS.put(key,JSON.stringify({token:r.token,plans:r.plans}),{expirationTtl:60*86400});
 return json({ok:true});
}
export function androidWindow(p,now){
 const today=Math.floor((now+jst)/clockDay);
 for(const day of [today+1,today,today-1]){
  const begin=day*clockDay-jst+p.start*minute;
  if(now<begin||now>=begin+p.duration*minute||day<=p.pause)continue;
  const date=new Date(day*clockDay);
  if(!p.days.includes(date.getUTCDay()||7))continue;
  if(p.skip&&holidayDates.has(date.toISOString().slice(0,10)))continue;
  return begin;
 }
 return null;
}
export function delayUpdate(prev,t,limit){
 if(!Number.isInteger(t.delay)||t.delay<0||t.delay===0&&t.seconds>0)return false;
 return t.delay>=limit&&(prev==null||prev<limit||t.delay<prev||t.delay>=prev+3)||
   prev>=limit&&t.delay<limit||prev>0&&t.delay===0;
}
let session;
async function access(env){
 const acct=JSON.parse(env.FCM_SERVICE_ACCOUNT);
 const now=Math.floor(Date.now()/1000);
 if(session?.email===acct.client_email&&session.until>now+60)return session.token;
 const url='https://oauth2.googleapis.com/token';
 const encode=x=>b64uEncode(enc.encode(JSON.stringify(x)));
 const unsigned=encode({alg:'RS256',typ:'JWT'})+'.'+encode({
  iss:acct.client_email,scope:'https://www.googleapis.com/auth/firebase.messaging',aud:url,iat:now,exp:now+3600
 });
 const bytes=Uint8Array.from(atob(acct.private_key.replace(/-----[^-]+-----|\s+/g,'')),c=>c.charCodeAt(0));
 const key=await crypto.subtle.importKey('pkcs8',bytes,{name:'RSASSA-PKCS1-v1_5',hash:'SHA-256'},false,['sign']);
 const signature=await crypto.subtle.sign('RSASSA-PKCS1-v1_5',key,enc.encode(unsigned));
 const assertion=unsigned+'.'+b64uEncode(signature);
 const res=await fetch(url,{method:'POST',body:new URLSearchParams({grant_type:'urn:ietf:params:oauth:grant-type:jwt-bearer',assertion}),redirect:'error'});
 if(!res.ok)throw Error('FCM authorization');
 const token=await res.json();
 if(!token.access_token)throw Error('FCM authorization');
 session={email:acct.client_email,token:token.access_token,until:now+token.expires_in};
 return token.access_token;
}
export function androidPayload(p,t,until){
 // "from" is reserved by FCM. Station IDs must survive RemoteMessage.getData().
 return {id:String(p.id),version:String(p.version),line:p.line,stationIndex:String(p.from),row:JSON.stringify(t),until:String(until)};
}
async function send(env,registration,p,t,now){
 const cfg=client(env);
 const until=Math.min(t.until,now+90000);
 if(until<=Date.now())return 'expired';
 const data=androidPayload(p,t,until);
 if(p.watch){
  delete data.row;
  data.morning=JSON.stringify(t);
  if(enc.encode(data.morning).length>3200)data.morning=JSON.stringify({...t,samples:undefined});
  if(enc.encode(data.morning).length>3200)return 'oversize';
 }
 const res=await fetch('https://fcm.googleapis.com/v1/projects/'+encodeURIComponent(cfg.projectId)+'/messages:send',{
  method:'POST',redirect:'error',headers:{Authorization:'Bearer '+await access(env),'Content-Type':'application/json'},
  body:JSON.stringify({message:{token:registration.token,data,
   android:{priority:'HIGH',ttl:'90s',collapse_key:'train-'+p.id,restricted_package_name:cfg.packageName}}})
 });
 if(res.ok)return 'ok';
 if(res.status===401)session=null;
 const error=await res.json().catch(()=>null);
 if(error?.error?.details?.some(e=>e.errorCode==='UNREGISTERED'))return 'remove';
 return 'retry';
}
async function checkOne(env,key,r,p,now,begin){
 const board=await boardFor(env,p.line,p.from,p.to??null,p.dir);
 if(board.unavailable||board.scheduled)return;
 const stateKey='android-state:'+key.slice(8)+':'+p.id+':'+p.version+':'+begin;
 const prior=JSON.parse(await env.SUBS.get(stateKey)||'{}');
 const rows=selectWidget(board,{...p,arrival:p.to!=null},now).rows;
 for(const t of rows){
  if(!t.at||!(t.until>now))continue;
  const k=JSON.stringify([t.number,t.time,t.end]);
  if(!delayUpdate(prior[k],t,p.threshold))continue;
  const outcome=await send(env,r,p,t,now);
  if(outcome==='remove'){await env.SUBS.delete(key);return false}
  if(outcome==='ok'){
   prior[k]=t.delay;
   await env.SUBS.put(stateKey,JSON.stringify(prior),{expirationTtl:14400});
  }
  break;
 }
 return true;
}
export async function checkMorning(env,key,r,p,now,begin,analyze,deliver=send){
 const stateKey='android-watch:'+key.slice(8)+':'+p.id+':'+p.version+':'+begin;
 const s=await analyze(p);
 if(!s)return;
 const last=JSON.parse(await env.SUBS.get(stateKey)||'{}');
 const event=decide(p,s,last);
 if(!event)return;
 if(event.notify){
  const until=Math.min(now+90000,begin+p.duration*minute);
  const outcome=await deliver(env,r,p,{...s,until,previous:last.d,kind:event.kind},now);
  if(outcome==='remove'){await env.SUBS.delete(key);return false}
  if(outcome!=='ok')return;
 }
 await env.SUBS.put(stateKey,JSON.stringify(event),{expirationTtl:18000});
}
export async function checkAndroid(env,now=Date.now()){
 if(!client(env))return;
 const analyze=watchCycle(env,now);
 let cursor;
 do{
  const list=await env.SUBS.list({prefix:'android:',cursor});
  for(const {name} of list.keys){
   try{
    const record=JSON.parse(await env.SUBS.get(name)||'null');
    if(!record)continue;
    for(const p of record.plans){
     const start=androidWindow(p,now);
     if(start==null)continue;
     try{
      const keep=p.watch?await checkMorning(env,name,record,p,now,start,analyze):await checkOne(env,name,record,p,now,start);
      if(keep===false)break;
     }catch{console.warn('Android plan deferred')}
    }
   }catch{console.warn('Android alert check deferred')}
  }
  cursor=list.list_complete?null:list.cursor;
 }while(cursor);
}
