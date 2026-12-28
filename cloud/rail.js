import {morningCalls} from '../dist/morning-calls.js';
import {estimateCalls} from '../dist/station-estimates.js';
import {service,validPeriod} from '../dist/jc-data.js';
const railMemo=new Map(),tableMemo=new Map(),pending=new Map();
// A single worker often serves both directions of a station simultaneously.
// Share only parsed data, never a Response stream. Always allow retries.
async function once(key,job){
 if(pending.has(key))return pending.get(key);
 const work=job();
 pending.set(key,work);
 try{return await work}finally{pending.delete(key)}
}

// Bounded, best-effort public observations. Only unique scheduled calls can
// acquire a recorded delay. This is never a source of live train positions.
const recentCalls=new Map();
function recentCall(key,r,ts,loc,delay){
 const prior=recentCalls.get(key);
 if(prior&&ts-prior.historyAt>10800000)recentCalls.delete(key);
 if(r&&loc&&r.at<=ts&&r.at>(recentCalls.get(key)?.historyAt||0)){
  recentCalls.delete(key);
  recentCalls.set(key,{historyAt:r.at,historyLoc:loc,...(delay==null?{}:{pastDelay:delay})});
  if(recentCalls.size>8192)recentCalls.delete(recentCalls.keys().next().value);
 }
 return recentCalls.get(key);
}
const routeCodes={SaikyoKawagoe:'JA',JobanRapid:'JJ',Keiyo:'JE',Takasaki:'JU',Utsunomiya:'JU',SotetsuDirect:'JS'};
export const ops={'JR-East':'JR東日本',Keio:'京王',Keikyu:'京急',Tobu:'東武',Toei:'都営',TokyoMetro:'東京メトロ',Seibu:'西武'};
export const allowedLine=id=>/^(Keio|Keikyu|Tobu|TokyoMetro|Seibu)\.[A-Za-z0-9.]+$/.test(id)||/^Toei\.(Asakusa|Mita|Shinjuku|Oedo|Arakawa)$/.test(id)||typeof id==='string'&&/^JR-East\.[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]+)*$/.test(id)&&id.length<=90;
const short=x=>typeof x==='string'?x.split('.').at(-1):'';
const railJson=(value,status=200)=>Response.json(value,{status,headers:{'Cache-Control':'private, no-store','X-Content-Type-Options':'nosniff'}});
async function upstream(env,type,operator,params={},ttl=3600000){
 const basic=operator==='TokyoMetro'&&(env.ODPT_KEY||(validPeriod(Date.now())&&env.ODPT_CHALLENGE_KEY)); const jr=operator!=='Toei'&&!basic;
 if(jr&&(!env.ODPT_CHALLENGE_KEY||!validPeriod(Date.now())))throw Error('limited');
 const url=new URL('https://'+(basic?'api.odpt.org':jr?'api-challenge.odpt.org':'api-public.odpt.org')+'/api/v4/odpt:'+type);
 if(!params.railway)url.searchParams.set('odpt:operator','odpt.Operator:'+operator);
 for(const [k,v] of Object.entries(params))url.searchParams.set('odpt:'+k,v);
 const key=url.href;
 const cached=railMemo.get(key);
 if(cached?.until>Date.now())return cached.data;
 if(basic)url.searchParams.set('acl:consumerKey',basic); if(jr)url.searchParams.set('acl:consumerKey',env.ODPT_CHALLENGE_KEY);
 return once('fetch:'+key,async()=>{
 const res=await fetch(url,{redirect:'manual',signal:AbortSignal.timeout(type==='TrainInformation'?1600:6500)});
 if(!res.ok)throw Error('fetch');
 const records=await res.json();
 if(!Array.isArray(records))throw Error('format');
 if(ttl){if(railMemo.size>24)railMemo.delete(railMemo.keys().next().value);railMemo.set(key,{data:records,until:Date.now()+ttl})}
 return records;
 });
}
export async function getNetwork(env,op){
 const items=await upstream(env,'Railway',op);
 return items.filter(r=>r['owl:sameAs']?.startsWith('odpt.Railway:'+op+'.')&&allowedLine(r['owl:sameAs']?.split(':').pop())).map(r=>{
  const id=r['owl:sameAs'].split(':').pop();
  const title=r['odpt:railwayTitle']?.ja||r['dc:title']||short(id);
  return {id,asc:r['odpt:ascendingRailDirection'],desc:r['odpt:descendingRailDirection'],name:op==='JR-East'||title.startsWith(ops[op])?title:ops[op]+title,code:r['odpt:lineCode']||routeCodes[short(id)]||({Toei:'都',Seibu:'西',TokyoMetro:'M',Keio:'KO',Keikyu:'KK',Tobu:'東'}[op]||'JR'),color:r['odpt:color']||'#317859',
   stops:(r['odpt:stationOrder']||[]).map(s=>[short(s['odpt:station']),s['odpt:stationTitle']?.ja]).filter(a=>a[0]&&a[1])};
 }).filter(l=>l.stops.length>1);
}
export async function railCatalog(req,env){
 const lines=(await Promise.all(Object.keys(ops).map(op=>getNetwork(env,op).catch(()=>[])))).flat();
 return lines.length?railJson(lines):railJson({error:'路線情報の取得に失敗しました。'},502);
}
const connectingDestinations={KeiseiTakasago:'京成高砂',KeiseiSakura:'京成佐倉',KeiseiNarita:'京成成田',NaritaAirport:'成田空港',NaritaAirportTerminal1:'成田空港',HanedaAirportTerminal1and2:'羽田空港第1・第2ターミナル',HanedaAirportTerminal1And2:'羽田空港第1・第2ターミナル',KanagawaShimmachi:'神奈川新町',KanagawaShinmachi:'神奈川新町',KanazawaBunko:'金沢文庫',Misakiguchi:'三崎口',KeikyuKurihama:'京急久里浜',Aoto:'青砥',InbaNihonIdai:'印旛日本医大',ImbaNihonIdai:'印旛日本医大',InzaiMakinohara:'印西牧の原',Hiyoshi:'日吉',ShinYokohama:'新横浜',Ebina:'海老名',Hashimoto:'橋本',Sasazuka:'笹塚',Chofu:'調布',Motoyawata:'本八幡'};
const railKinds={HaijimaLiner:'拝島ライナー',KeioLiner:'京王ライナー',S_Train:'S-TRAIN',STrain:'S-TRAIN',THLiner:'THライナー',Rapid:'快速',ChuoSpecialRapid:'中央特快',SpecialRapid:'特別快速',OmeSpecialRapid:'青梅特快',CommuterSpecialRapid:'通勤特快',CommuterRapid:'通勤快速',Local:'各駅停車',Express:'急行',LimitedExpress:'特急',RapidExpress:'快速急行',AirportRapidLimitedExpress:'エアポート快特',RapidLimitedExpress:'快特',SectionExpress:'区間急行',AccessExpress:'アクセス特急',SemiExpress:'準急',RapidActy:'快速アクティ',Normal:'普通',LocalTrain:'普通',Ordinary:'普通',SpecialRapidService:'特別快速'};
const runNo=r=>String(r['odpt:trainNumber']||'').trim().toUpperCase();
function timeValue(s){
 if(typeof s!=='string'||!/^([01][0-9]|2[0-6]):[0-5][0-9]$/.test(s))return -1;
 const n=Number(s.slice(0,2))*60+Number(s.slice(3));return n<180?n+1440:n;
}
function platform(stop,arrival=false){
 const v=stop[arrival?'odpt:arrivalPlatformNumber':'odpt:departurePlatformNumber']??stop['odpt:platformNumber']??stop['odpt:platform'];
 return /^[0-9０-９]{1,2}[A-Za-z]?$/.test(String(v))?String(v):undefined;
}
export function reduceRuns(raw,id,day){
 const runs=[];
 for(const r of raw){
  if(r?.['odpt:railway']!=='odpt.Railway:'+id||r['odpt:calendar']!=='odpt.Calendar:'+day.cal)continue;
  const list=r['odpt:trainTimetableObject'];
  if(!Array.isArray(list)||!list.length)continue;
  const stops=list.map(s=>[short(s['odpt:departureStation']||s['odpt:arrivalStation']),timeValue(s['odpt:departureTime']),timeValue(s['odpt:arrivalTime']),platform(s),platform(s,true)]);
  const kind=short(r['odpt:trainType']);
  runs.push({number:runNo(r),stops,end:short(r['odpt:destinationStation']?.[0])||stops.at(-1)[0],kind:railKinds[kind]||'種別未確認',dir:r['odpt:railDirection']||''});
 }
 return runs;
}
async function getRuns(env,id,day){
 const key=id+day.ymd,stored=tableMemo.get(key);
 if(stored?.until>Date.now())return stored.runs;
 return once('timetable:'+key,async()=>{
 const rail='odpt.Railway:'+id,op=id.split('.')[0];
 const criteria={railway:rail,calendar:'odpt.Calendar:'+day.cal};
 let raw=await upstream(env,'TrainTimetable',op,criteria,0);
 if(raw.length>=1000){
  const dirs=[...new Set(raw.map(r=>r['odpt:railDirection']).filter(Boolean))];
  if(dirs.length===2){
   const split=await Promise.all(dirs.map(railDirection=>upstream(env,'TrainTimetable',op,{...criteria,railDirection},0)));
   if(split.every((part,i)=>part.length>0&&part.every(r=>r['odpt:railDirection']===dirs[i])))raw=split.flat();
  }
 }
 const runs=reduceRuns(raw,id,day);
 if(tableMemo.size>=6)tableMemo.delete(tableMemo.keys().next().value);
 if(runs.length)tableMemo.set(key,{runs,until:Date.now()+3600000});
 return runs;
 });
}
function positionsByNumber(raw,id,ts){
 const byNo=new Map();
 for(const r of raw){
  if(r?.['odpt:railway']!=='odpt.Railway:'+id)continue;
  const number=runNo(r),at=Date.parse(r['dc:date']),until=Math.min(at+300000,r['dct:valid']?Date.parse(r['dct:valid']):at+120000);
  if(!number||!(at<=ts+10000&&ts<until)||service(at).ymd!==service(ts).ymd)continue;
  const row={at,until,a:short(r['odpt:fromStation']),b:short(r['odpt:toStation']),dir:r['odpt:railDirection']||'',sec:r['odpt:delay']};
  byNo.set(number,byNo.has(number)?null:row);
 }
 return byNo;
}
export function railBoard(line,all,runs,raw,from,to,ts,direction=0,history=0){
 const day=service(ts),byNo=positionsByNumber(raw,line.id,ts),labels=new Map(all.flatMap(l=>l.stops));
 const a=line.stops[from][0],b=line.stops[to]?.[0],candidates=[],counts=new Map();
 const circular=line.id==='JR-East.Yamanote',oedo=line.id==='Toei.Oedo';
 for(const run of runs){
  const s=run.stops;
  const i=s.findIndex(x=>x[0]===a&&x[1]>=0);if(i<0)continue;
  // A direction-only board must include expresses that skip the adjacent stop.
  if(direction){
   const expected=direction>0?line.asc:line.desc;
   if(expected&&run.dir){
    if(expected!==run.dir)continue;
   }else{
    const next=s.slice(i+1).map(stop=>line.stops.findIndex(x=>x[0]===stop[0])).find(k=>k>=0&&k!==from);
    if(next===undefined)continue;
    const delta=next-from,sign=circular&&Math.abs(delta)>line.stops.length/2?-1:1;
    if(Math.sign(delta)*sign!==direction)continue;
   }
  }
  const j=to==null?i+1:s.findIndex((x,k)=>k>i&&x[0]===b&&(x[1]>=0||x[2]>=0));
  if(j<0||!s[j])continue;
  if(!direction&&circular&&j-i>line.stops.length/2)continue;
  if(oedo&&j-i>Math.abs(from-to)+1)continue;
  counts.set(run.number,(counts.get(run.number)||0)+1);
  candidates.push({run,i,j,time:s[i][1]});
 }
 const rows=[],inTransit=[],past=[];
 for(const {run,i,j,time} of candidates){
  const number=run.number;
  let r=number&&counts.get(number)===1?byNo.get(number):null;
  if(r&&r.dir&&run.dir&&r.dir!==run.dir)r=null;
  const [,outTime,inTime]=run.stops[j];
  const arrival=to==null?null:inTime>=time?inTime:outTime>=time?outTime:null;
  const destinationPlatform=run.stops[j].length>=5?run.stops[j][4]:run.stops[j][3];
  const scheduled={stopVerified:!run.approx,approx:run.approx,platform:run.stops[i][3],destinationPlatform,number,time,arrival,
   departureProxy:arrival!==null&&inTime<time,from,to,kind:run.kind,end:labels.get(run.end)||connectingDestinations[run.end]||''};
  // Keep past timetable calls separate from all live/alert consumers.
  const delay=Number.isSafeInteger(r?.sec)&&r.sec>=0?Math.floor(r.sec/60):null;
  const loc=labels.has(r?.a)?labels.get(r.a)+(labels.has(r.b)?' → '+labels.get(r.b):'付近'):'';
  const unique=number&&counts.get(number)===1;
  const key=[day.ymd,line.id,a,time,number,run.dir,run.end].join('/');
  const observed=unique&&history?recentCall(key,r,ts,loc,delay):null;
  const observedTime=time+(observed?.pastDelay||0);
  if(history&&time<day.minute&&observedTime>=day.minute-history){
   past.push(observed?{...scheduled,...observed}:scheduled);
  }
  let departed=false,remainingStops;
  if(r){
   const where=run.stops.findIndex(x=>x[0]===r.a);
   if(where>=j)continue;
   // Only count known calls of this particular train. Passing stations are not calls.
   if(to!=null&&!run.approx&&where>=i&&(!r.b||run.stops.slice(where+1,j+1).some(x=>x[0]===r.b))){
    remainingStops=run.stops.slice(where+1,j+1).filter(([,dep,arr])=>dep>=0||arr>=0).length;
   }
   departed=where>i||where===i&&!!r.b;
   if(!circular&&!oedo&&where<0){
    const k=line.stops.findIndex(x=>x[0]===r.a);
    if(to!=null&&k>=0&&(k-to)*(to-from)>=0)continue;
    if(k>=0&&(k-from)*(direction||to-from)>0)departed=true;
   }
  }
  if(time<day.minute&&(!r||!r.a))continue;
  (departed?inTransit:rows).push({...scheduled,remainingStops,loc:loc||'位置未確認',delay,seconds:r?.sec,at:r?.at,until:r?.until});
 }
 rows.sort((x,y)=>x.time-y.time);
 // Keep later connections even when a preceding journey takes more than two hours.
 return {rows,inTransit,...(history?{past:past.sort((a,b)=>a.time-b.time)}:{}),count:{table:runs.length,trips:candidates.length,active:byNo.size,matched:rows.filter(r=>r.at).length}};
}

function timetableRef(row){
 const ref=row['odpt:trainTimetable']||row['odpt:train'];
 return typeof ref==='string'?ref:'';
}
async function stationRuns(env,line,from,to,day,direction,estimates=[],history=0){
 const id=line.id,op=id.split('.')[0],a=line.stops[from][0],b=line.stops[to]?.[0];
 const dir=(direction||to-from)>0?line.asc:line.desc;
 const read=async code=>{
  const raw=await upstream(env,'StationTimetable',op,{station:'odpt.Station:'+id+'.'+code,calendar:'odpt.Calendar:'+day.cal});
  return raw.filter(r=>r['odpt:railway']==='odpt.Railway:'+id&&(!dir||r['odpt:railDirection']===dir)).flatMap(r=>(r['odpt:stationTimetableObject']||[]).map(x=>({
   dir:r['odpt:railDirection'],ref:timetableRef(x),number:runNo(x),time:timeValue(x['odpt:departureTime']),end:short(x['odpt:destinationStation']?.[0]),kind:short(x['odpt:trainType']),platform:platform(x)
  })));
 };
 const [src,dst]=await Promise.all([read(a),b?read(b).catch(()=>[]):[]]);
 const runs=[],unmatched=[],used=new Set();
 const entry=x=>({time:x.time,kind:railKinds[x.kind]||'種別不明',number:x.number,end:line.stops.find(s=>s[0]===x.end)?.[1]});
 for(const x of src){
  if(x.time<0)continue;
  const k=line.stops.findIndex(t=>t[0]===x.end);
  if(to==null){
   if(!dir&&(k<0||Math.sign(k-from)!==direction))continue;
   runs.push({...x,kind:railKinds[x.kind]||'種別不明',stops:[[a,x.time,-1,x.platform],[x.end,-1,-1]]});
   continue;
  }
  if(k>=0&&(k-to)*(to-from)<0)continue;
  // Direction and a terminus beyond b do not prove this train calls at b.
  const same=y=>x.dir&&x.dir===y.dir&&(x.ref&&y.ref?x.ref===y.ref:x.number&&x.number===y.number);
  const matches=dst.filter(y=>same(y)&&y.time>x.time&&(!x.end||!y.end||x.end===y.end));
  if(matches.length!==1||src.filter(same).length!==1||used.has(matches[0])){
   if(!x.number&&!x.ref&&dir)unmatched.push(entry(x));
   continue;
  }
  const match=matches[0];
  used.add(match);
  runs.push({...x,kind:railKinds[x.kind]||'種別不明',stops:[[a,x.time,-1,x.platform],[b,match.time,-1,match.platform]]});
 }
 if(to!=null&&unmatched.length&&line.id==='Seibu.Shinjuku'){
  const paired=morningCalls(line,from,to,day,src.map(entry));
  const available=dst.filter(t=>!used.has(t)).map(entry);
  const departures=unmatched.map(t=>{
   const pair=paired.find(c=>c.time===t.time&&c.kind===t.kind&&c.end===t.end);
   return pair&&available.some(d=>d.time===pair.arrival&&d.kind===t.kind&&d.end===t.end)?pair:t;
  });
  estimates.push(...estimateCalls(line,from,to,departures,available).filter(t=>t.time>=day.minute-history));
 }
 return runs;
}
function lineMessage(raw,id,requireLine=false){
 return [...new Set(raw.filter(r=>(!requireLine&&!r['odpt:railway'])||[r['odpt:railway']].flat().includes('odpt.Railway:'+id)).map(r=>r['odpt:trainInformationText']?.ja||r['odpt:trainInformationStatus']?.ja).filter(Boolean))].join(' ／ ');
}
export async function railDepartures(req,env){
 const q=new URL(req.url).searchParams,id=q.get('line');
 if(!allowedLine(id)||!['from','to'].every(k=>/^\d{1,3}$/.test(q.get(k))))return railJson({error:'区間の指定を確認してください。'},400);
 try{
  return railJson(await boardFor(env,id,+q.get('from'),+q.get('to'),0,q.get('history')==='180'?180:0));
 }catch(e){return railJson({error:e.status===400?'駅情報を再取得してください。':'路線情報に接続できません。'},e.status||502)}
}
export async function boardFor(env,id,from,to,direction=0,history=0,stationInfo=false){
 const op=id.split('.')[0];
  const network=await getNetwork(env,op),line=network.find(t=>t.id===id);
  if(!line?.stops[from]||(!(direction&&to==null)&&(!line.stops[to]||line.stops[from][0]===line.stops[to][0]))||
     (direction&&id!=='JR-East.Yamanote'&&(!line.stops[from+direction]||(to!=null&&Math.sign(to-from)!==direction))))throw Object.assign(Error('station'),{status:400});
  const day=service(Date.now());
  const stationEstimates=[];
  const scheduled=['TokyoMetro','Seibu'].includes(op),station=['Keikyu','Seibu'].includes(op);
  const [table,live,status]=await Promise.allSettled([
   station?stationRuns(env,line,from,to,day,direction,stationEstimates,history):getRuns(env,id,day),
   scheduled?[]:upstream(env,'Train',op,{railway:'odpt.Railway:'+id},30000),
   (scheduled||stationInfo)?upstream(env,'TrainInformation',op,{},30000):[]
  ]);
  // Not every catalog entry includes a train timetable. Try a station timetable separately.
  let runs=table.value||[],stationOnly=station;
  if(op==='JR-East'&&!runs.length){
   const alt=await stationRuns(env,line,from,to,day,direction).catch(()=>null);
   if(alt?.length){runs=alt;stationOnly=true}
  }
  const ts=Date.now(),board=railBoard(line,network,runs,live.value||[],from,to,ts,direction,history);
  const names=new Map(network.flatMap(l=>l.stops));
  const positions=scheduled?[]:[...positionsByNumber(live.value||[],id,ts)].filter(([,v])=>v&&names.has(v.a)).map(([no,v])=>({no,until:v.until,loc:names.get(v.a)+(names.has(v.b)?' → '+names.get(v.b):'付近'),delay:Number.isInteger(v.sec)&&v.sec>=0?Math.floor(v.sec/60):null}));
  return {...board,...(history?{historyMinutes:history}:{}),...(stationEstimates.length?{stationEstimates}:{}),unverified:stationOnly&&to!=null&&!runs.length,statusFailed:status.status==='rejected',ts,scheduled,station:stationOnly,positions,message:status.value?lineMessage(status.value,id,stationInfo):'',unavailable:!runs.length&&table.status!=='fulfilled'?'table':live.status!=='fulfilled'?'live':''};
}


// One direction includes all stopping services, even if they skip the next station.
export async function stationBoard(req,env){
 const q=new URL(req.url).searchParams,line=q.get('line'),from=Number(q.get('from')),dir=Number(q.get('dir'));
 if(!allowedLine(line)||!/^\d{1,3}$/.test(q.get('from'))||![1,-1].includes(dir))return railJson({error:'station'},400);
 try{
  const b=await boardFor(env,line,from,null,dir,q.get('history')==='180'?180:0,true);
  const {ts,scheduled,unavailable,rows,inTransit,past,count,message,station,statusFailed}=b;
  return railJson({ts,scheduled,unavailable,rows,inTransit,past,count,message,station,statusFailed});
 }catch(e){return railJson({error:'station'},e.status||502)}
}
export async function trainStops(req,env){
 const q=new URL(req.url).searchParams,id=q.get('line'),from=Number(q.get('from')),num=q.get('number'),time=Number(q.get('time'));
 if(!allowedLine(id)||!/^\d{1,3}$/.test(q.get('from'))||!num||num.length>80||!/^\d{1,4}$/.test(q.get('time')))return railJson({error:'train'},400);
 try{
  const all=await getNetwork(env,id.split('.')[0]),line=all.find(l=>l.id===id);
  const a=line?.stops[from]?.[0];
  if(!a)return railJson({error:'station'},400);
  const day=service(Date.now());
  if(q.get('date')!==day.ymd)return railJson({error:'date'},409);
  const runs=await getRuns(env,id,day);
  const hits=runs.filter(r=>r.number===num&&r.stops.some(s=>s[0]===a&&s[1]===time));
  if(hits.length!==1)return railJson({stops:[]});
  const names=new Map(all.flatMap(l=>l.stops)),run=hits[0];
  const boarding=run.stops.findIndex(s=>s[0]===a&&s[1]===time);
  const stops=run.stops.slice(q.get("full")==="1"?0:boarding)
   .filter(([,d,a])=>a>=0||d>=0).map(([code,dep,arr,platform])=>({name:names.get(code)||connectingDestinations[code]||code,dep,arr,platform}));
  return railJson({stops,boarding:q.get('full')==='1'?stops.findIndex(s=>s.name===names.get(a)&&s.dep===time):0});
 }catch{return railJson({error:'details'},502)}
}
