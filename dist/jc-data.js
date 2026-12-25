import {jst,isTime,minutes} from './core.js';
export const names='東京 神田 御茶ノ水 四ツ谷 新宿 中野 高円寺 阿佐ケ谷 荻窪 西荻窪 吉祥寺 三鷹 武蔵境 東小金井 武蔵小金井 国分寺 西国分寺 国立 立川 日野 豊田 八王子 西八王子 高尾'.split(' ');
const codes='Tokyo Kanda Ochanomizu Yotsuya Shinjuku Nakano Koenji Asagaya Ogikubo NishiOgikubo Kichijoji Mitaka MusashiSakai HigashiKoganei MusashiKoganei Kokubunji NishiKokubunji Kunitachi Tachikawa Hino Toyoda Hachioji NishiHachioji Takao'.split(' ');
export const jc=i=>'JC'+String(i+1).padStart(2,'0');
export const railway='odpt.Railway:JR-East.ChuoRapid';
export const station=i=>'odpt.Station:JR-East.ChuoRapid.'+codes[i];
const normalized=v=>String(v||'').split('.').at(-1).toLowerCase().replaceAll('-','');
const ids=codes.map(normalized);
export function idx(v){
 if(!String(v).startsWith('odpt.Station:JR-East.'))return -1;
 return ids.indexOf(normalized(v));
}
export const hm=n=>[Math.floor(n/60)%24,n%60].map(x=>String(x).padStart(2,'0')).join(':');
export const holidayDates=new Set(['2026-07-20','2026-08-11','2026-09-21','2026-09-22','2026-09-23','2026-10-12','2026-11-03','2026-11-23','2027-01-01','2027-01-11','2027-02-11','2027-02-23','2027-03-21','2027-03-22','2027-04-29','2027-05-03','2027-05-04','2027-05-05','2027-07-19','2027-08-11','2027-09-20','2027-09-23','2027-10-11','2027-11-03','2027-11-23']);
export function service(now){
 const date=jst(now-3*3600000),clock=jst(now);
 const weekend=date.day===0||date.day===6||holidayDates.has(date.ymd)||(date.ymd>='2026-12-30'&&date.ymd<='2027-01-03');
 return {...date,hm:clock.hm,minute:minutes(clock.hm)+(clock.hm<'03:00'?1440:0),weekend,cal:weekend?'SaturdayHoliday':'Weekday'};
}
export function validPeriod(ts){
 return ts>=Date.parse('2026-07-01T00:00:00+09:00')&&ts<Date.parse('2027-03-13T00:00:00+09:00');
}
const typeNames={Rapid:'快速',ChuoSpecialRapid:'中央特快',SpecialRapid:'特快',OmeSpecialRapid:'青梅特快',CommuterSpecialRapid:'通勤特快',CommuterRapid:'通勤快速',Local:'各駅停車'};
const keyOf=r=>String(r['odpt:trainNumber']||'').trim().toUpperCase();
const matches=r=>r?.['odpt:railway']===railway&&(!r['odpt:operator']||r['odpt:operator']==='odpt.Operator:JR-East');
function departure(v){
 if(typeof v!=='string')return null;
 if(/^2[45]:[0-5][0-9]$/.test(v))return minutes(v);
 if(!isTime(v))return null;
 return minutes(v)+(v<'03:00'?1440:0);
}
export function services(raw,from,to,day){
 if(from===to||!names[from]||!names[to])return [];
 const journeys=[];
 for(const r of raw){
  if(!matches(r))continue;
  const cal=r['odpt:calendar']?.split(':').pop();
  if(cal!==day.cal&&cal!=='Everyday'&&!(day.weekend&&cal===(day.day===6?'Saturday':'Holiday')))continue;
  const stops=r['odpt:trainTimetableObject'];
  if(!Array.isArray(stops))continue;
  const pos=stops.findIndex(x=>idx(x?.['odpt:departureStation'])===from&&departure(x?.['odpt:departureTime'])!==null);
  if(pos<0||!stops.slice(pos+1).some(s=>idx(s?.['odpt:arrivalStation']||s?.['odpt:departureStation'])===to))continue;
  const time=departure(stops[pos]['odpt:departureTime']);
  const last=stops.at(-1),end=idx(r['odpt:destinationStation']?.[0]||last?.['odpt:arrivalStation']||last?.['odpt:departureStation']);
  const type=r['odpt:trainType']?.split('.').pop();
  if(/LimitedExpress|Liner/.test(type))continue;
  journeys.push({number:keyOf(r),time,end,kind:typeNames[type]||'種別不明',from,to});
 }
 return journeys.sort((a,b)=>a.time-b.time);
}
export function observe(raw,ts){
 const live=new Map();
 for(const r of raw){
  if(!matches(r))continue;
  const id=keyOf(r),at=Date.parse(r['dc:date']),valid=Date.parse(r['dct:valid']);
  const until=Math.min(at+300000,r['dct:valid']?valid:at+120000);
  if(!id||!(at<=ts+10000&&ts<until))continue;
  const item={at,until,a:idx(r['odpt:fromStation']),b:idx(r['odpt:toStation']),moving:!!r['odpt:toStation'],sec:r['odpt:delay'],direction:r['odpt:railDirection']?.split(':').pop()};
  if(live.has(id))live.set(id,null);else live.set(id,item);
 }
 return live;
}
export function board(trips,live,ts){
 const day=service(ts),seen=new Map();
 for(const t of trips)seen.set(t.number,(seen.get(t.number)||0)+1);
 const result=[];
 for(const t of trips){
  const dir=Math.sign(t.to-t.from);
  let r=seen.get(t.number)===1&&t.number?live.get(t.number):null;
  if(r&&(r.until<=ts||service(r.at).ymd!==day.ymd||(dir===1?['Inbound','Eastbound']:['Outbound','Westbound']).includes(r.direction)))r=null;
  if(r&&r.a>=0&&r.b>=0&&(r.b-r.a)*dir<0)r=null;
  if(r&&r.a>=0&&((r.a-t.from)*dir>0||r.a===t.from&&r.moving))continue;
  if(t.time<day.minute&&(!r||r.a<0))continue;
  const loc=r&&r.a>=0?names[r.a]+(r.b>=0?' → '+names[r.b]:'付近'):'位置不明';
  const delay=Number.isSafeInteger(r?.sec)&&r.sec>=0?Math.floor(r.sec/60):null;
  result.push({...t,loc,delay,at:r?.at,until:r?.until,seconds:r?.sec});
 }
 return result;
}
export function describe(t){return t.delay===null?'遅れ不明':t.delay?'約'+t.delay+'分遅れ':t.seconds?'1分未満':'定刻'}
export function changes(previous,rows,limit){
 const next=new Map(previous),events=[];
 for(const t of rows){
  if(!t.number||t.delay===null||!t.at)continue;
  const key=[service(t.at).ymd,t.from,t.to,t.number,t.time].join('/');
  const last=previous.get(key);
  if(last?.at>=t.at)continue;
  const m=t.delay,ref=last?.ref||0;
  let kind='';
  if(!ref&&m>=limit)kind='遅延発生';
  else if(ref&&t.seconds===0)kind='遅延解消';
  else if(ref&&m-ref>=3)kind='遅延拡大';
  else if(ref&&m>0&&ref-m>=3)kind='遅延縮小';
  if(kind)events.push({kind,t,old:ref});
  next.set(key,{ref:kind?m:ref,at:t.at});
 }
 return {next,events};
}
export function inWindow(t,p,day){
 const start=minutes(p.start),end=minutes(p.end);
 return p.days.includes(day.day)&&(!p.skip||!holidayDates.has(day.ymd))&&t.time>=start&&t.time<=end;
}
