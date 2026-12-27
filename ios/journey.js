// Compiled within the guide module. Trip state remains local to this iPhone.
let phoneJourney = read('ios-trip', null);
function saveJourney(next, undo = true) {
  if(next && undo) next.undo = [...(phoneJourney?.undo || []),
    phoneJourney ? {...phoneJourney,undo:[]} : null].slice(-12);
  phoneJourney = next;
  save('ios-trip', next);
  clearRevert();
  syncRide();
}
function currentJourney() {
  if(!phoneJourney || stationMode || !legs.length || !selected || phoneJourney.route !== sig(legs))return false;
  const day=service(Date.now());
  return phoneJourney.day===day.ymd && day.minute-phoneJourney.train.depart<=180 && legs[phoneJourney.index];
}
function boardPhone(index,t,aboard) {
  if(!t || !legs[index])return;
  const same=currentJourney();
  if(!same)phoneJourney=null;
  const next=same && phoneJourney.index===index && phoneJourney.train.id===t.id?phoneJourney.next:null;
  saveJourney({day:service(Date.now()).ymd,route:sig(legs),index,train:t,aboard,next});
}
function phoneUndo(){
  const stack=phoneJourney.undo.slice(),previous=stack.pop();
  saveJourney(previous?{...previous,undo:stack}:null,false);
}
function phonePanel(){
  const panel=$('ridePanel'),j=phoneJourney,now=Date.now(),minute=service(now).minute;
  const activeLeg=currentJourney();
  $('journeyTools').hidden=stationMode||!legs.length||!shown[0]||!!activeLeg;
  $('travel').textContent=shown[0]?.past?'この便に乗った':'案内開始';
  if(!activeLeg)return;
  const i=j.index,next=legs[i+1];
  const choices=k=>nearby(activeRows[k],now);
  function observed(old,items) {
    const x=items.find(t=>t.id===old.id);
    if(x && (Number.isInteger(x.delay) || !old.at || old.depart>minute))return x;
    return old;
  }
  const t=observed(j.train,choices(i));
  const after=t.arrive==null?minute:t.arrive+p.transfer;
  const onward=next?choices(i+1):[];
  let n=j.next?observed(j.next,onward):null;
  if(n && (n.depart<after||activeRows[i+1]?.rows?.some(x=>x.time===n.time && x.number===n.number && x.cancelled && x.until>now)))n=null;
  if(!n && next) n=onward.find(x=>x.depart>=Math.max(after,minute)&&!x.past) || null;
  if (activeRows[i]?.rows) {
    j.train=t;
    if(activeRows[i+1]?.rows)j.next=n;
    save('ios-trip',j);
  }
  panel.hidden=false;
  document.body.classList.add('tripFocus');
  const card=el('div','','rideBoard'),buttons=el('div','','rideActions'),tools=el('div','','rideTools');
  function time(title,scheduled,value,suffix){
    if(value==null)return;
    const row=el('div','','rideTime');
    const digits=timePair(scheduled,value);digits.append(el('small',' '+suffix));
    row.append(el('strong',title),digits);card.append(row);
  }
  function choose(k,chosen,threshold) {
    const rows=nearby(activeRows[k],Date.now(),chosen,threshold);
    sheet({title:name(legs[k].a)+'駅',subtitle:getLine(legs[k]).name,rows,clock:service(Date.now()).minute,
      choose:x=>{
        if(k===i+1&&!x.past)saveJourney({...j,next:x});
        else boardPhone(k,x,x.past);
      },refresh:()=>choose(k,chosen,threshold)});
  }
  const cap=el('div','','rideCap');
  cap.append(el('strong',j.aboard?(next?name(legs[i].b)+'で乗換':'乗車中'):name(legs[i].a)+'駅'),
    el('span',j.aboard&&next&&n?'乗換 '+(n.depart-t.arrive)+'分':getLine(activeLeg).name));
  card.append(cap);
  if(!j.aboard){
    time(t.end||t.kind,t.time,t.depart,'発');
    buttons.append(btn('前後の便',()=>choose(i,t)),btn('乗った',()=>boardPhone(i,t,true)));
  }else if(next){
    time(name(activeLeg.b),t.arrival,t.arrive,'着');
    card.append(el('p',getLine(next).name));
    if(n){
      if(n.depart<minute||n.past)card.append(el('p',hm(n.depart)+'発に乗りましたか？','rideRisk'));
      time(n.end||n.kind,n.time,n.depart,'発');
      if(n.loc&&n.until>now)card.append(el('p',n.loc));
    }else card.append(el('p','接続する便を確認できません'));
    buttons.append(btn('前後の便',()=>choose(i+1,n,after)));
    if(n)buttons.append(btn(n.depart<minute||n.past?'乗った':'乗り換えた',()=>boardPhone(i+1,n,true)));
  }
  if(!j.aboard||!next)time(name(activeLeg.b),t.arrival,t.arrive,'着');
  if(t.loc&&t.until>now)card.append(el('p',t.loc));
  if(j.aboard)tools.append(btn('乗った便を変更',()=>choose(i,t)));
  if(j.undo?.length)tools.append(btn('元に戻す',phoneUndo));
  tools.append(btn('案内終了',()=>saveJourney(null,false)));
  panel.replaceChildren(card,buttons,tools);
}
$('travel').onclick=()=>boardPhone(0,shown[0],!!shown[0]?.past);
$('routeAlert').onclick=()=>openNotifications();


// Keep observed calls when a server only returns upcoming and in-transit trains.
window.recordCalls=(url,data)=>{
  const now=Date.now(), day=service(now), q=url.searchParams;
  if(!Array.isArray(data.rows)||!data.ts||service(data.ts).ymd!==day.ymd)return data;
  const name='ios-history', key=[q.get('line'),q.get('from'),q.has('to')?q.get('to'):'dir'+q.get('dir')].join('/');
  const groups=read(name,[]).filter(g=>now-g.ts<10800000&&g.day===day.ymd);
  const map=new Map(), saved=groups.find(g=>g.key===key)?.rows||[];
  for(const t of [...saved,...(data.past||[]),...data.rows,...(data.inTransit||[])]){
    if(t.time>day.minute+45||t.time<day.minute-420)continue;
    const id=[t.time,t.number,t.end].join('/');
    const prev=map.get(id),live=t.at&&t.until>now;
    const row={...prev,...t};
    if(live&&t.loc&&t.loc!=='位置未確認'){
      row.historyAt=t.at;row.historyLoc=t.loc;
    }
    if(live&&Number.isInteger(t.delay))row.pastDelay=t.delay;
    if(live)row.wasCancelled=!!t.cancelled;
    if((data.inTransit||[]).includes(t))row.leftStation=true;
    for(const k of ['at','until','delay','seconds','loc','remainingStops'])delete row[k];
    if(t.time+(row.pastDelay||0)>=day.minute-180)map.set(id,row);
  }
  const rows=[...map.values()];
  try{localStorage.setItem('rail-v1-'+name,JSON.stringify([{key,ts:now,day:day.ymd,rows},...groups.filter(g=>g.key!==key).slice(0,19)]))}catch{}
  return {...data,past:rows.filter(t=>t.leftStation||t.time+(t.pastDelay||0)<day.minute)};
};
