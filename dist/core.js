export const routes = {
  east:{name:'馬喰横山', stops:['ss','t','s']},
  west:{name:'三鷹',stops:['st','sk','jc']}
};
export const lines={
  ss:['西武新宿線','小平','高田馬場','SS','Seibu.Shinjuku'],
  t:['東京メトロ東西線','高田馬場','九段下','T','TokyoMetro.Tozai'],
  s:['都営新宿線','九段下','馬喰横山','S','Toei.Shinjuku','Kudanshita','BakuroYokoyama'],
  st:['西武拝島線','小平','萩山','SS','Seibu.Haijima'],
  sk:['西武多摩湖線','萩山','国分寺','ST','Seibu.Tamako'],
  jc:['JR中央線快速','国分寺','三鷹','JC','JR-East.ChuoRapid','Kokubunji','Mitaka']
};
export const initial=()=>({route:'east',days:[1,2,3,4,5],start:'07:00',end:'09:00',limit:3, muted:[],s:'08:13',jc:'08:08',
  events:{start:true,more:true,less:false,clear:true,stop:true,resume:true}});
export const eventNames={start:'遅延発生',more:'遅延拡大',less:'遅延縮小',clear:'遅延解消',stop:'運転見合わせ',resume:'運転再開'};
export const states={ok:'平常運転',delay:'遅延',stop:'運転見合わせ',unknown:'情報なし',other:'運行変更',wait:'待機中',resumed:'運転再開'};
export const isTime=t=>typeof t==='string'&&/^([01][0-9]|2[0-3]):[0-5][0-9]$/.test(t);
export function valid(p){
 return !!(p && Object.hasOwn(routes,p.route) && [1,3,5,10].includes(p.limit) &&
  [p.start,p.end,p.s,p.jc].every(isTime)&&p.start<p.end&&Array.isArray(p.days)&&p.days.length>=1&&p.days.length<=7&&
  p.days.every(n=>Number.isInteger(n)&&n>=0&&n<=6)&&Array.isArray(p.muted)&&p.muted.length<=6&&
  p.muted.every(id=>Object.hasOwn(lines,id))&&routes[p.route].stops.some(x=>!p.muted.includes(x))&&
  p.events&&Object.keys(eventNames).every(k=>typeof p.events[k]==='boolean'));
}
export function jst(date=Date.now()){
 const d=new Date(+date+9*3600e3),s=d.toISOString();
 return {ymd:s.slice(0,10),day:d.getUTCDay(),hm:s.slice(11,16)};
}
export const within=(p,now)=>p.days.includes(now.day)&&now.hm>=p.start&&now.hm<p.end;
export const minutes=(t)=>Number(t.slice(0,2))*60+Number(t.slice(-2));
export function dayLabel(days){
 const str=[1,2,3,4,5,6,0].filter(i=>days.includes(i)).map(i=>'日月火水木金土'[i]).join('');
 return str==='月火水木金'?'月〜金':str.length===7?'毎日':str;
}
// Only compare like-for-like readings. A missing train does not imply recovery.
export function compare(old,obs,p){
 if(!obs||!['ok','delay','stop','resumed'].includes(obs.state))return {next:old};
 if(old?.key!==obs.key)old=undefined;
 if(old?.at && obs.at && old.at>=obs.at)return {next:old};
 const m=obs.min, numbered=Number.isInteger(m);
 if(numbered&&m<0)return {next:old};
 const next={key:obs.key,state:obs.state,at:obs.at,announced:old?.announced??false,anchor:old?.anchor??0};
 let kind;
 if(obs.state==='stop'){
   if(old?.state!=='stop')kind='stop';
   next.announced=false;next.anchor=0;
 }else if(old?.state==='stop'){
   kind='resume';next.announced=obs.state==='delay'&&(!numbered||m>=p.limit);next.anchor=m||0;
 }else if(obs.state==='resumed'){
   next.announced=false;next.anchor=0;
 }else if(obs.state==='ok'){
   if(old?.announced)kind='clear';
   next.announced=false;next.anchor=0;
 }else if(!next.announced){
   if(!numbered||m>=p.limit){kind='start';next.announced=true;next.anchor=m||0}
 }else if(numbered&&Math.abs(m-next.anchor)>=3){
   kind=m>next.anchor?'more':'less';next.anchor=m;
 }
 if(!kind||!p.events[kind])return {next};
 const [name,station]=lines[obs.id], target=numbered?station+' '+p[obs.id]+'発予定':'路線全体';
 let description=({start:'遅れを確認しました',more:'遅れが拡大しました',less:'遅れが縮小しました',clear:numbered?'定刻に戻りました':'平常運転に戻りました',stop:'運転を見合わせています',resume:'運転を再開しました'})[kind];
 const amount=numbered&&m>0?(kind==='more'||kind==='less'?'約'+old.anchor+'分 → ':'')+'約'+m+'分遅れ':'';
 if(kind==='resume'&&obs.state==='delay')description+='。遅れあり';
 const msg={kind,title:name+'｜'+eventNames[kind],body:[target,amount||description,obs.time+'時点'].join('　'),amount,description,time:obs.time,id:obs.id,target};
 return {next,msg};
}
