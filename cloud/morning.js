// Shared observations are indexed by service day, line, station and direction.
// Never store a device id, destination, access key or complete ODPT response in this cache.
import {boardFor,allowedLine} from './rail.js';
import {service} from '../dist/jc-data.js';
import {fastest} from '../dist/boards.js';
import {selectWidget} from './widget.js';

const minute=60000;
const int=(v,a,b)=>Number.isSafeInteger(v)&&v>=a&&v<=b;
const leg=x=>x&&typeof x.line==='string'&&x.line.length<=90&&allowedLine(x.line)&&
 int(x.from,0,299)&&[1,-1].includes(x.dir)&&(x.to==null||int(x.to,0,299)&&x.to!==x.from);
export function validMorning(p){
 const w=p.watch;
 const route=xs=>Array.isArray(xs)&&xs.length<=6&&xs.every(x=>leg(x)&&x.to!=null);
 return w&&int(w.leave,0,1439)&&int(w.deadline,-1,1439)&&[3,5,7].includes(w.count)&&
  [1,3,5,10].includes(w.step)&&int(w.transfer,0,30)&&int(w.sensitivity,0,2)&&
  ['recovery','advance','urgent','normal'].every(k=>typeof w[k]==='boolean')&&
  ['initial','growth'].every(k=>w[k]===undefined||typeof w[k]==='boolean')&&
  route(w.onward)&&w.onward.length<6&&route(w.alt)&&
  (p.to!=null||(!w.onward.length&&!w.alt.length&&w.deadline===-1))&&
  (w.leave-p.start+1440)%1440<p.duration;
}
const fresh=(t,now)=>t.at>0&&t.at<=now+10000&&t.until>now&&int(t.delay,0,300)&&!t.cancelled;
export function observe(history,board,now){
 const live=[...board.rows,...(board.inTransit||[])].filter(t=>t.number&&fresh(t,now));
 const lines=new Map();
 for(const row of history){
  if(row.at<now-60*minute)continue;
  lines.set(row.no,row);
 }
 for(const t of live){
  const no=t.number+'/'+t.time,prev=lines.get(no);
  if(prev&&prev.at>=t.at)continue;
  const trace=(prev?.trace||[]).filter(([at])=>at>=now-60*minute);
  const loc=t.loc&&t.loc!=='位置未確認'?t.loc:'';
  trace.push([t.at,t.delay,loc]);
  lines.set(no,{no,time:t.time,at:t.at,until:t.until,trace:trace.slice(-60)});
 }
 return [...lines.values()].sort((a,b)=>b.at-a.at).slice(0,160);
}
export function signals(history,now,cutoff,count){
 const rows=history.filter(x=>x.time<=cutoff&&x.time>=service(now).minute-45&&
    x.at>now-15*minute).sort((a,b)=>a.time-b.time).slice(-count);
 // At least one fresh upstream reading is needed; old samples cannot imply recovery.
 const live=rows.filter(x=>x.until>now);
 if(!live.length)return {series:[],spot:'',gap:false,stopped:false};
 const series=rows.map(r=>r.trace.at(-1)[1]);
 let spot='',gain=0,stopped=false,gap=false;
 for(const r of live){
  const trace=r.trace;
  const [at,d,loc]=trace.at(-1);
  const last=trace.slice(-2)[0];
  if(last&&at-last[0]<=5*minute&&d-last[1]>gain&&loc){
   gain=d-last[1];spot=loc;
  }
  const recent=trace.filter(x=>at-x[0]<=6*minute);
  if(loc&&recent.length>=3&&at-recent[0][0]>=3*minute&&
    recent.every(x=>x[2]===loc)&&d-recent[0][1]>=2){stopped=true;spot=loc}
 }
 for(let i=1;i<rows.length;i++){
  const delta=series[i]-series[i-1],interval=rows[i].time-rows[i-1].time;
  if(interval>0&&Math.abs(delta)>=Math.max(3,interval/2))gap=true;
 }
 return {series,spot,gap,stopped};
}
export function evaluate(p,parts,alternate,signal,now){
 const w=p.watch,m=service(now).minute;
 let leave=w.leave<180?w.leave+1440:w.leave;
 if(leave<m-720)leave+=1440;
 const cutoff=Math.max(m,leave)+p.walk,ready=m+p.walk;
 const target=w.deadline<0?null:w.deadline+(w.deadline<leave%1440?1440:0)+(leave>=1440?1440:0);
 const first=parts[0];
 const base={...signal,at:now,leave,deadline:target};
 if(!first?.rows?.length)return base;
 const timetable=parts.map(b=>b&&({...b,rows:b.rows.map(t=>({...t,at:null,until:0,delay:null}))}));
 const planned=timetable[0].rows.filter(t=>t.time>=cutoff).sort((a,b)=>a.time-b.time)[0];
 if(!planned)return base;
 const subject=first.rows.find(t=>t.number===planned.number&&t.time===planned.time);
 const known=fresh(subject,now),cancel=subject.cancelled&&subject.until>now;
 const values=signal.series;
 const trend=values.length>=3?values.slice(-3).sort((a,b)=>a-b)[1]:0;
 const projected=!known&&!cancel&&trend>=p.threshold&&values.at(-1)>=p.threshold;
 const lag=known?subject.delay:projected?trend:0;
 const report={...base,known,cancel,projected,lag,train:subject.time,
  loc:subject.until>now&&subject.loc!=='位置未確認'?subject.loc:''};
 if(p.to==null)return report;
 const normal=fastest(timetable,now,w.transfer).find(x=>x.t.time===planned.time&&x.t.number===planned.number);
 if(!normal)return report;
 // Scenario risk is applied to the ride only. Never assume extra walking time
 // from a delay projected onto a train with no position report.
 const scenario=parts.map((b,i)=>!i&&projected?{...b,rows:b.rows.map(t=>t===subject?
  {...t,arrival:t.arrival==null?null:t.arrival+lag}:t)}:b);
 const paths=fastest(scenario,now,w.transfer).filter(x=>x.t.depart>=ready);
 const usual=paths.find(x=>x.t.number===planned.number&&x.t.time===planned.time);
 const match=usual||paths.find(x=>x.t.depart>=cutoff);
 if(!match)return report;
 const current=paths.filter(x=>x.t.depart>=cutoff&&x.t.time<planned.time&&x.t.delay>0&&x.end<match.end)
  .sort((a,b)=>a.end-b.end)[0]||match;
 if(current!==match){report.catch=current.t.depart;report.projected=false}
 const result={...report,scheduled:normal.end,arrival:current.end,
  evidence:known||cancel||projected||current.path.some(t=>fresh(t,now)&&t.delay>0)};
 const limit=target??normal.end;
 const better=x=>x.end<current.end&&x.t.depart>=ready;
 const previous=paths.filter(x=>x.t.time<planned.time&&x.t.depart<cutoff&&better(x)&&
   (!projected||fresh(x.t,now))).sort((a,b)=>
    Number(b.end<=limit)-Number(a.end<=limit)||(a.end<=limit?b.t.depart-a.t.depart:a.end-b.end))[0];
 const other=alternate.length?fastest(alternate,now,w.transfer).filter(x=>better(x)&&x.t.depart>=cutoff).sort((a,b)=>a.end-b.end)[0]:null;
 const pick=other&&(!previous||other.end<=Math.max(limit,previous.end))?other:previous;
 if(pick&&result.evidence&&(current.end>limit||current.end-normal.end>=5)){
  result.option={early:pick!==other,depart:pick.t.depart,leave:pick.t.depart-p.walk,end:pick.end,
    pins:pick.path.map(t=>[t.time,t.number||'',t.end||'行先不明'].join('/'))};
 }
 return result;
}

export function watchCycle(env,now,load=boardFor){
 const boards=new Map(),traces=new Map();
 function board(l){
  const key=[l.line,l.from,l.to,l.dir].join('/');
  if(!boards.has(key))boards.set(key,load(env,l.line,l.from,l.to??null,l.dir).catch(()=>null));
  return boards.get(key);
 }
 async function history(p){
  const key=['watch-line',service(now).ymd,p.line,p.from,p.dir].join(':');
  if(!traces.has(key))traces.set(key,(async()=>{
   const b=await board({...p,to:null});
   if(!b||b.scheduled||b.unavailable)return [];
   const old=JSON.parse(await env.SUBS.get(key)||'[]');
   const rows=observe(old,b,now);
   if(rows.length&&rows[0].at!==old[0]?.at)
    await env.SUBS.put(key,JSON.stringify(rows),{expirationTtl:3600});
   return rows;
  })());
  return traces.get(key);
 }
 return async p=>{
  const w=p.watch;
  const records=await history(p);
  const m=service(now).minute,leave=w.leave<180?w.leave+1440:w.leave;
  const signal=signals(records,now,Math.max(leave,m)+p.walk,w.count);
  const first=await board(p);
  if(!first||first.unavailable==='table')return null;
  const kinds=selectWidget(first,{...p,walk:0,limit:Number.MAX_SAFE_INTEGER},now).rows;
  const parts=[{...first,rows:kinds},...await Promise.all(w.onward.map(board))];
  const alt=await Promise.all(w.alt.map(board));
  return evaluate(p,parts,alt,signal,now);
 };
}

// Event codes are also used by the phone for deduplication across FCM and local checks.
export function decide(p,s,last={}){
 const w=p.watch,series=s.series;
 const d=Math.max(s.lag||0,series.at(-1)||0);
 const widespread=series.slice(-3).filter(v=>v>=p.threshold).length>=2;
 const impact=s.evidence?s.arrival-s.scheduled:0;
 const risk=w.urgent&&s.evidence&&s.deadline!=null&&s.arrival>s.deadline;
 let kind=risk?'deadline':s.cancel?'cancel':s.option&&(w.advance||!s.option.early)?(s.option.early?'early':'route'):
  impact>=10?'impact':s.lag>=p.threshold||widespread||s.stopped||(s.gap&&w.sensitivity!==2)?'delay':'';
 if(w.sensitivity===2&&kind==='delay'&&p.to!=null)kind='';
 if(!kind){
  if(!series.length&&!s.known)return null;
  if(last.kind&&last.kind!=='normal'&&last.kind!=='recovery'&&series.length>=2&&
     series.slice(-2).every(v=>v<p.threshold)&&!s.cancel&&d<p.threshold&&impact<5&&
     (!last.affected||s.known&&!s.projected&&s.arrival!=null)){
    return {kind:'recovery',d,notify:w.recovery};
  }
  if(w.normal&&!last.kind&&series.length>=2&&d<p.threshold)return {kind:'normal',d,notify:true};
  return null;
 }
 const key=s.option?.early&&!w.advance?'':s.option?.pins?.[0]||'';
 if(last.kind===kind&&last.key===key&&Math.abs(d-last.d)<w.step&&
     (kind==="delay"||Math.abs((s.arrival||0)-(last.eta||0))<5))return null;
 const notify=kind!=='delay'||(last.kind==='delay'?w.growth!==false&&d>=last.d+w.step:w.initial!==false);
 if(kind==='delay'&&last.kind==='delay'&&d>last.d&&!notify)return null;
 return {kind,key,d,eta:s.arrival||0,affected:!!(risk||impact>=5),notify};
}
