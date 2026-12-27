// Pure commuter decisions, shared by the browser and Worker.
import {service} from './jc-data.js';
import {fastest} from './boards.js';

const minute=60000;
const int=(v,a,b)=>Number.isSafeInteger(v)&&v>=a&&v<=b;
export function leaveLabel(depart,now,walk,mode){
 const left=depart-service(now).minute-(mode==='home'?walk:0);
 if(mode==='home')return left<=1?'今出発':'出発まで'+left+'分';
 return left<=0?'まもなく':'あと'+left+'分';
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
  const loc=t.loc&&!['位置未確認','位置不明'].includes(t.loc)?t.loc:'';
  trace.push([t.at,t.delay,loc]);
  lines.set(no,{no,time:t.time,at:t.at,until:t.until,trace:trace.slice(-60)});
 }
 return [...lines.values()].sort((a,b)=>b.at-a.at).slice(0,160);
}
export function signals(history,now,cutoff,count){
 const rows=history.filter(x=>x.time<=cutoff&&x.time>=service(now).minute-45&&
    x.until>now&&x.at>now-15*minute).sort((a,b)=>a.time-b.time).slice(-count);
 if(!rows.length)return {series:[],spot:'',gap:false,stopped:false};
 const series=rows.map(r=>r.trace.at(-1)[1]);
 const samples=[];
 let spot='',gain=0,stopped=false,gap=false,bunched=false;
 for(const r of rows){
  const trace=r.trace;
  const [at,d,loc]=trace.at(-1);
  const last=trace.at(-2);
  samples.push({time:r.time,d,loc,at,gain:last&&at-last[0]<=5*minute?d-last[1]:0});
  if(last&&at-last[0]<=5*minute&&d-last[1]>gain&&loc){
   gain=d-last[1];spot=loc;
  }
  const recent=trace.filter(x=>at-x[0]<=6*minute);
  if(loc&&recent.length>=3&&at-recent[0][0]>=3*minute&&
    recent.every(x=>x[2]===loc)&&d-recent[0][1]>=2){stopped=true;spot=loc}
 }
 for(let i=1;i<rows.length;i++){
  const delta=series[i]-series[i-1],interval=rows[i].time-rows[i-1].time;
  if(interval>=4&&interval+delta>=0&&interval+delta<=2)bunched=true;
  if(interval>0&&Math.abs(delta)>=Math.max(3,interval/2))gap=true;
 }
 const rising=samples.some(x=>x.gain>0),falling=samples.some(x=>x.gain<0);
 return {series,spot,gap,stopped,bunched,samples,trend:Number(rising)-Number(falling)};
}
export function evaluate(p,parts,alternate,signal,now){
 const w=p.watch,m=service(now).minute;
 let leave=w.leave<180?w.leave+1440:w.leave;
 if(leave<m-720)leave+=1440;
 const cutoff=Math.max(m,leave)+p.walk,ready=m+p.walk;
 const target=w.deadline<0?null:leave+(w.deadline-w.leave+1440)%1440;
 const first=parts[0];
 const base={...signal,at:now,leave,deadline:target};
 if(!first?.rows?.length)return base;
 const timetable=parts.map(b=>b&&({...b,rows:b.rows.map(t=>({...t,at:null,until:0,delay:null}))}));
 const planned=timetable[0].rows.filter(t=>t.time>=cutoff).sort((a,b)=>a.time-b.time)[0]||
  first.rows.filter(t=>fresh(t,now)&&t.time+t.delay>=cutoff).sort((a,b)=>a.time+a.delay-b.time-b.delay)[0];
 if(!planned)return base;
 const subject=first.rows.find(t=>t.number===planned.number&&t.time===planned.time);
 const known=fresh(subject,now),cancel=subject.cancelled&&subject.until>now;
 const values=signal.series;
 const trend=values.length>=3?values.slice(-3).sort((a,b)=>a-b)[1]:0;
 const projected=!known&&!cancel&&trend>=p.threshold&&values.at(-1)>=p.threshold;
 const lag=known?subject.delay:projected?trend:0;
 const report={...base,known,cancel,projected,lag,train:subject.time,
  loc:subject.until>now&&subject.loc!=='位置未確認'?subject.loc:''};
 if(!cancel&&subject.time>=ready)report.leaveBy=subject.time-p.walk;
 if(subject.time<cutoff)report.catch=subject.time+subject.delay;
 if(p.to==null)return report;
 const normal=fastest(timetable,now,w.transfer).find(x=>x.t.time===planned.time&&x.t.number===planned.number);
 // Scenario risk is applied to the ride only. Never assume extra walking time
 // from a delay projected onto a train with no position report.
 const scenario=parts.map((b,i)=>!i&&projected?{...b,rows:b.rows.map(t=>t===subject?
  {...t,arrival:t.arrival==null?null:t.arrival+lag}:t)}:b);
 const paths=fastest(scenario,now,w.transfer).filter(x=>x.t.depart>=ready);
 const usual=paths.find(x=>x.t.number===planned.number&&x.t.time===planned.time);
 const match=usual||paths.find(x=>x.t.depart>=cutoff);
 const current=paths.filter(x=>x.t.depart>=cutoff&&x.t.time<planned.time&&x.t.delay>0&&x.end<(match?.end??Infinity))
  .sort((a,b)=>a.end-b.end)[0]||match;
 if(current&&current!==match){report.catch=current.t.depart;report.projected=false}
 const uncertain=projected||!!current?.path.some(t=>t.approx||t.departureProxy);
 const fragile=current?.path.slice(1).some((t,i)=>t.time-current.path[i].arrive<w.transfer||t.depart-current.path[i].arrive<w.transfer+2);
 const result={...report,uncertain,fragile,evidence:!uncertain&&!!(known||cancel||current?.path.some(t=>fresh(t,now)&&t.delay>0))};
 if(current)Object.assign(result,{scheduled:normal?.end??current.end,arrival:current.end,leaveBy:current.t.time-p.walk});
 if(result.leaveBy<m)delete result.leaveBy;
 const limit=target??normal?.end;
 if(!result.evidence||limit==null||(!current&&!cancel)||
   current&&current.end<=limit&&current.end-result.scheduled<5)return result;
 const other=alternate.length?fastest(alternate,now,w.transfer):[];
 const viable=[...paths,...other].filter(x=>x.t.time>=ready&&!x.path.some(t=>t.departureProxy||t.approx)&&x.end<(current?.end??Infinity)&&
    (x.t.time>=cutoff||w.advance&&(!projected||fresh(x.t,now))));
 const pick=viable.sort((a,b)=>Number(a.end>limit)-Number(b.end>limit)||
    (a.end>limit?a.end-b.end:0)||Math.max(0,cutoff-a.t.depart)-Math.max(0,cutoff-b.t.depart)||a.end-b.end)[0];
 if(pick){
  result.option={early:pick.t.time<cutoff,alternate:other.includes(pick),advanceBy:Math.max(0,cutoff-pick.t.time),
    depart:pick.t.depart,leave:pick.t.time-p.walk,end:pick.end,
    pins:pick.path.map(t=>[t.time,t.number||'',t.end||'行先不明'].join('/'))};
 }
 return result;
}

// Event codes are also used by the phone for deduplication across FCM and local checks.
export function decide(p,s,last={}){
 const w=p.watch,series=s.series;
 const d=Math.max(s.lag||0,series.at(-1)||0);
 const widespread=series.slice(-3).filter(v=>v>=p.threshold).length>=2;
 const impact=s.evidence?s.arrival-s.scheduled:0;
 const risk=w.urgent&&s.evidence&&s.deadline!=null&&s.arrival>s.deadline;
 let kind=risk?'deadline':s.cancel?'cancel':s.option&&(w.advance||!s.option.early)?(s.option.early?'early':'route'):
  impact>=10?'impact':s.lag>=p.threshold||widespread||s.stopped||s.bunched||(s.gap&&w.sensitivity!==2)?'delay':'';
 const advisory=s.uncertain&&!s.projected&&s.known&&s.lag>0&&s.arrival-s.scheduled>=5;
 if(advisory&&!kind)kind='delay';
 if(w.sensitivity===2&&kind==='delay'&&p.to!=null&&!advisory)kind='';
 if(!kind){
  if(!series.length&&!s.known)return null;
  if(!s.uncertain&&!s.fragile&&last.kind&&last.kind!=='normal'&&last.kind!=='recovery'&&series.length>=2&&
     series.slice(-2).every(v=>v<p.threshold)&&!s.cancel&&d<p.threshold&&impact<5&&
     (!last.affected||s.known&&!s.projected&&s.arrival!=null)){
    return {kind:'recovery',d,notify:w.recovery};
  }
  if(w.normal&&!last.kind&&series.length>=2&&d<p.threshold)return {kind:'normal',d,notify:true};
  return null;
 }
 const key=!s.option||s.option.early&&!w.advance?'':[!!s.option.alternate,s.option.pins[0],s.option.leave].join('/');
 if(['deadline','early','route','impact','cancel'].includes(last.kind)&&kind==='delay'&&d<last.d+w.step)return null;
 if(last.kind===kind&&last.key===key&&(kind!=="delay"||Math.abs(d-last.d)<w.step)&&
     (kind==="delay"||Math.abs((s.arrival||0)-(last.eta||0))<5))return null;
 const notify=kind!=='delay'||(last.kind==='delay'?w.growth!==false&&d>=last.d+w.step:w.initial!==false);
 if(kind==='delay'&&last.kind==='delay'&&d>last.d&&!notify)return null;
 // Keep a projected deadline risk pending until the train is observed.
 const pending=s.projected&&s.deadline!=null&&s.arrival>s.deadline;
 const affected=!!(risk||impact>=5||pending||kind==='delay'&&last.affected&&!s.known);
 return {kind,key,d,eta:s.arrival||0,affected,notify};
}
