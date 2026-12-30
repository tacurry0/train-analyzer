import {withHistory} from './recent.js';
import {routeBoard,standaloneStage} from './station-estimates.js';
import {closest,boardRows,boardAlert} from './station-view.js';
import {checkedBoard,compare,missed,transferOffer} from './decision.js';
import {leaveLabel,observe,signals} from './commute.js';
import {minutes} from './core.js';
import {nearby,sheet} from './nearby.js';
import {atStation,loadBoard,fastest,searchBoards,railColor,railText,departureSignal} from './boards.js';
import {savedChoices,legacyStation} from './startup.js';
import {position} from './position.js';
import {connections,observations,candidatePair,boardHeading} from './connection.js';
import {canon,makeGraph} from './network.js';
import {jst,dayLabel,isTime} from './core.js';
import {hm,service,changes,describe,inWindow} from './jc-data.js';
let liveRide=null,rideStamp="",shown=[];
const $=id=>document.getElementById(id);
function el(tag,txt='',cls=''){
 const node=document.createElement(tag);node.className=cls;node.textContent=txt;return node;
}
function btn(text,cb,cls=''){
 const b=el('button',text,cls);b.type='button';b.onclick=cb;return b;
}
function read(k,defaultValue){try{return JSON.parse(localStorage.getItem('rail-v1-'+k))??defaultValue}catch{return defaultValue}}
function save(k,x){try{localStorage.setItem('rail-v1-'+k,JSON.stringify(x))}catch{$('feedback').textContent='このブラウザでは設定を保存できません。'}}
const transferMinutes=[0,1,2,3,4,5,6,7,8,10,15];
$('transferTime').replaceChildren(...transferMinutes.map(n=>new Option(n+'分',String(n))));
function validate(s){return s&&[1,3,5,10].includes(s.limit)&&(s.transfer===undefined||transferMinutes.includes(s.transfer))&&isTime(s.start)&&isTime(s.end)&&s.start<s.end&&Array.isArray(s.days)&&s.days.length&&s.days.every(d=>Number.isInteger(d)&&d>=0&&d<7)}
let p=read('options',null);
if(!validate(p))p={days:[1,2,3,4,5],skip:true,limit:3,start:'08:15',end:'08:45',transfer:4};
p.transfer??=4;
let graph,variants=[],legs=[],selected,bookmarks=read('favorites',[]);
if(!Array.isArray(bookmarks))bookmarks=[];
let trainChoices=[],observeOpen=[],autoTimer,summaryEl;
const variantCache=new Map();
function jrRoute(q){
 return q&&graph.stations.has(q.a)&&graph.stations.has(q.b)&&(!q.via||graph.stations.has(q.via))&&
  (!q.id||q.id.split('|').every(k=>graph.byId.has(k.split('/')[0])));
}
let epoch=0,cancelRefresh,busy=false,active=false,immediate=false,deadline=0,reg,noticeTimer,expiryTimer,activeRows=[],historyByLeg=[];
const name=k=>graph.stations.get(k)?.name||k;
const getLine=leg=>graph.byId.get(leg.line);
const sig=a=>a.map(l=>[l.line,l.a,l.b].join('/')).join('|');
const label=path=>name(path.a)+' → '+name(path.b);
const planText=ls=>ls.map(l=>getLine(l).name).join(' · ');
function chip(line){
 const c=el('span','','chip'),logo=el('b',line.code,'emblem');
 c.append(logo,document.createTextNode(line.name));return c;
}
function inputBox(id,title){
 const host=$(id),input=el('input'),list=el('div','','suggestions'),label=el('label',title);
 input.id=id+'Text';label.htmlFor=input.id;input.placeholder='駅名を入力';input.autocomplete='off';input.spellcheck=false;input.maxLength=45;
 list.id=id+'Menu';list.hidden=true;list.setAttribute('role','listbox');
 input.setAttribute('role','combobox');input.setAttribute('aria-autocomplete','list');input.setAttribute('aria-controls',list.id);input.setAttribute('aria-expanded','false');
 input.enterKeyHint='search';
 const clear=btn('×',()=>{input.value='';input.focus();show()},'clear');clear.setAttribute('aria-label',title+'をクリア');
 host.className='place';host.append(label,input,clear,list);
 let options=[],cursor=-1;
 function close(){list.hidden=true;input.setAttribute('aria-expanded','false');input.removeAttribute('aria-activedescendant');cursor=-1}
 function choose(i){
  if(!options[i])return;
  input.value=options[i].name;close();$('alert').textContent='';input.blur();
  if(id==='stationInput')return enterStation(options[i].key);
  if(id==='origin'){syncWalk();return bBox.input.focus()}
  if(!aBox.resolve())return aBox.input.focus();
  if(!$('mid').hidden&&!viaBox.resolve())return viaBox.input.focus();
  if(!bBox.resolve())return bBox.input.focus();
  $('go').focus();
 }
 function show(){
  if(!graph)return;
  cursor=-1;
  if(input.value.trim())options=graph.suggest(input.value);
  else{
   const recent=savedSearches().recent;
   const keys=[...stationFav,...bookmarks.flatMap(q=>[q.a,q.b]),...recent.flatMap(q=>q.station?[q.station]:[q.a,q.b])];
   options=[...new Set(keys)].map(key=>graph.stations.get(key)).filter(Boolean).slice(0,8);
   if(!options.length){list.replaceChildren();close();return}
  }
  list.replaceChildren();
  options.forEach((s,i)=>{
   const b=btn(s.name,()=>choose(i));b.tabIndex=-1;b.id=id+'-option-'+i;b.setAttribute('role','option');
   const names=[...new Set(s.members.map(x=>x.line.name))];
   b.append(el('small',names.slice(0,3).join('・')+(names.length>3?' ほか':'')));
   b.onmousedown=e=>e.preventDefault();list.append(b);
  });
  if(!options.length)list.append(el('small','候補がありません。駅名を確認してください。'));
  list.hidden=false;input.setAttribute('aria-expanded','true');
 }
 input.onfocus=()=>{input.select();show()};input.oninput=show;input.onblur=()=>setTimeout(close,160);
 input.onkeydown=e=>{
  if(e.isComposing||e.keyCode===229)return;
  if(e.key==='Escape'){close();return}
  if(e.key==='Enter'&&!list.hidden&&options.length){e.preventDefault();choose(cursor<0?0:cursor);return}
  if(!['ArrowUp','ArrowDown'].includes(e.key))return;
  e.preventDefault();if(list.hidden)show();if(!options.length)return;
  cursor=(cursor<0?(e.key==='ArrowDown'?0:options.length-1):cursor+(e.key==='ArrowDown'?1:-1)+options.length)%options.length;
  [...list.children].forEach((b,i)=>b.setAttribute('aria-selected',i===cursor));const opt=list.children[cursor];opt.scrollIntoView({block:'nearest'});input.setAttribute('aria-activedescendant',opt.id);
 };
 return {input,close,resolve(){
  const k=canon(input.value);if(!k)return '';
  if(graph.stations.has(k))return k;
  const choices=graph.suggest(input.value);
  return choices.length===1||choices[0]?.rank===0?choices[0]?.key:'';
 }};
}
let stationMode=false,stationKey='',boards=[],prefs={},stationFav=read('stations',[]),chron=false;
let stationSeq=0,stationAbort,stationTick,stationExpiry;
function savedSearches(){
 return savedChoices({station:read('station',''),stationPicked:read('stationPicked',false),last:read('last',null),
  recent:read('recent',[]),stations:stationFav,favorites:bookmarks,routine:read('routine',{}),stationPrefs:read('prefs-'+legacyStation,{})});
}
const stationBox=inputBox('stationInput','駅の発車標');
const aBox=inputBox('origin','乗車駅'),bBox=inputBox('destination','降車駅'),viaBox=inputBox('mid','乗換駅');
function viaMode(on){$('mid').hidden=$('del').hidden=!on;$('add').hidden=on;if(!on)viaBox.input.value=''}
$('add').onclick=()=>{viaMode(true);viaBox.input.focus()};
$('del').onclick=()=>viaMode(false);
$('swap').onclick=()=>{[aBox.input.value,bBox.input.value]=[bBox.input.value,aBox.input.value];syncWalk()};
function fail(text){$('alert').textContent=text}
function fill(q){setWhen(q);aBox.input.value=name(q.a);bBox.input.value=name(q.b);viaMode(!!q.via);if(q.via)viaBox.input.value=name(q.via)}
const native=new URLSearchParams(location.search).get('android')==='1' && navigator.userAgent.includes('TrainAnalyzer/');
function syncWalk(){
 const key=aBox.resolve();
 $('accessTime').value=walkAt(key);
 $('accessTime').dataset.key=key;
}
$('routeEdit').onclick=()=>editRoute($('editor').hidden);
$('newQuery').onclick=()=>openSearch(true);
$('fromBoard').onclick=()=>$('addDest').click();
aBox.input.addEventListener('change',syncWalk);
function editRoute(open){
 if(open){$('transferTime').value=p.transfer;syncWalk();$('routeOptions').open=!!selected}
 $('routeEdit').setAttribute('aria-expanded',String(open));
 $('routeEdit').lastChild.textContent=open?'経路に戻る':'検索条件';
 document.body.classList.toggle('editingRoute',open);
 $('editor').hidden=!open;
 $('trip').setAttribute('aria-expanded',String(open));
 if(open&&selected)window.scrollTo(0,0);
}
$('trip').onclick=()=>{
 if(!selected)return;
 editRoute($('editor').hidden);
 if(!$('editor').hidden)bBox.input.focus();
};
let twoRides=read('twoRides',true)===true;
const origin=()=>stationMode?stationKey:selected?.a;
const walkAt=key=>Math.min(60,Math.max(0,parseInt(read('walk-'+key,0),10)||0));
let clockMode=read('clockMode','clock'),atStationUntil=0,atStationKey='';
const atPlatform=()=>atStationKey===origin()&&Date.now()<atStationUntil;
const walking=()=>!origin()||atPlatform()||(!stationMode&&(selected?.when||liveRide?.aboard))?0:moving()?Math.max(0,Math.floor(walkingTrip.ready/60000)-Math.floor(Date.now()/60000)):walkAt(origin());
let walkingTrip=read('onFoot',null);
function moving(){
 return walkingTrip?.key===origin()&&walkingTrip.started<=Date.now()&&Date.now()<walkingTrip.ready+3600000;
}
function setWalk(action){
 const now=Date.now();
 walkingTrip=action==='reset'?null:{started:now,key:origin(),ready:now+(action==='station'?0:walkAt(origin()))*60000};
 save('onFoot',walkingTrip);
 atStationUntil=0;
 trainChoices=[];
 $('comparison').close();applyDeparture();
}
function desired(){
 if(!selected)return null;
 const watch=p.morning;
 const time=read('due-'+sig(legs),watch?.route===sig(legs)&&watch.enabled?watch.deadline:'');
 if(!time||!isTime(time))return null;
 const m=minutes(time)+(time<'03:00'?1440:0);
 return m>=service(Date.now()).minute?m:null;
}
function calculate(now=Date.now()){
 return compare(activeRows,now,{walk:walking(),deadline:desired(),transfer:p.transfer});
}
const etaLabel=x=>hm(x.end)+(x.proxy||x.schedule?'頃':'着見込み');
function acceptPlan(x){
 const now=Date.now(),fresh=calculate(now);
 const same=fresh.options.some(o=>o.chosen&&o.chosen.end===x.end&&o.chosen.path.every((t,i)=>t.id===x.path[i]?.id&&t.depart===x.path[i].depart));
 if(!same||x.expires<=now||x.t.depart<service(now).minute+walking()){
  $('comparison').close();draw();$('feedback').textContent='時刻が変わりました。もう一度確認してください。';refresh();return;
 }
 const old=trainChoices;
 trainChoices=x.path.slice();$('comparison').close();draw();
 undoChoice(()=>{trainChoices=old;draw()});
}
function comparison(initial=0){
 if(!selected||stationMode||selected.when)return;
 const now=Date.now(),c=calculate(now),host=$('compareBody');
 const dialog=$('comparison');
 if(!dialog.open)dialog.showModal();
 host.replaceChildren();
 $('comparisonTitle').textContent=label(selected);
 const list=el('div','','pickList'),head=el('div','','pickRow caption');
 head.append(el('span',walking()?'家を出る':'乗車可能'),el('span',name(selected.a)+' 発'),el('span',name(selected.b)+' 着'));
 list.append(head);
 const title=el('h3',c.leaveBy!=null&&!moving()&&walking()?
   hm(c.leaveBy)+'までの出発が目安':c.chosen?'出発を比べる':'到着時刻は未確認');
 const detail=el('div','','decisionDetail');detail.setAttribute('aria-live','polite');
 const buttons=[];
 function select(i){
  const {chosen:x,start}=c.options[i];
  buttons.forEach((b,k)=>b.setAttribute('aria-pressed',i===k));
  detail.replaceChildren();
  if(!x){detail.append(el('p','この時刻以降の接続を確認できません。'));return}
  const compareTo=c.chosen?x.end-c.chosen.end:0;
  const tag=c.deadline!=null&&x.end>c.deadline?'希望より'+(x.end-c.deadline)+'分遅い見込み':
   i&&c.chosen?(compareTo===0?'今と同じ到着見込み':Math.abs(compareTo)+'分'+(compareTo>0?'遅く':'早く')+'着く見込み'):
   (x.t.kind||'')+'　'+(x.t.end||'行先未確認')+(x.t.end?'行':'');
  detail.append(el('strong',tag));
  x.path.slice(1).forEach((t,k)=>{
   const prev=x.path[k],r=el('div');
   r.append(el('span',name(legs[k].b)+'で乗換'),el('span',hm(prev.arrive)+(prev.departureProxy?'頃':'着')+' → '+hm(t.depart)+'発'));
   detail.append(r);
   const later=missed(activeRows,x.path,k+1,now,p.transfer);
   const delta=later?.end-x.end;
   const effect=later?delta===0?'次でも同じ着':('次なら '+etaLabel(later)):'後続は未確認';
   detail.append(el('p',(t.depart-prev.arrive)+'分で乗換　'+effect));
  });
  if(x.fragile||x.t.depart===start+walking())detail.append(el('p',x.fragile?'乗換の余裕わずか':'発車までの余裕なし'));
  if(x.proxy||x.schedule)detail.append(el('p',x.proxy?'到着は駅の発時刻を使った目安':'時刻表を含む見込み'));
  detail.append(btn(hm(x.t.depart)+'発で行く',()=>acceptPlan(x),'primary'));
 }
 c.options.forEach(({start,chosen:x},i)=>{
  const b=btn('',()=>select(i),'pickRow'),a=el('span',hm(start)),mid=el('span'),end=el('span');
  a.append(el('small',i?i*5+'分後':'今'));
  if(x){
   if(x.t.time!==x.t.depart){mid.append(el('small',hm(x.t.time)+' →'));mid.className='newTime'}
   mid.append(hm(x.t.depart));end.append(el('b',hm(x.end)));
   if(x.proxy||x.schedule)end.append(el('small','頃'));
  }else{mid.textContent='—';end.textContent='未確認'}
  b.append(a,mid,end);list.append(b);buttons.push(b);
 });
 const more=el('div','','moreTime'),due=el('label','到着希望　'),field=el('input');
 field.type='time';field.value=c.deadline==null?'':hm(c.deadline);field.onchange=()=>{
  save('due-'+sig(legs),field.value);comparison(initial);draw();
 };
 due.append(field);more.append(due,btn('徒歩を設定',()=>{dialog.close();editDeparture()}));
 if(moving())more.append(btn('出発前に戻す',()=>setWalk('reset')));
 if(walking()&&!moving())more.append(btn('出発した',()=>setWalk('go')));
 if(walking())more.append(btn('駅にいる',()=>setWalk('station')));
 host.append(title,list,detail,more);
 select(initial);
}
$('tryLater').onclick=()=>comparison(1);
$('addDest').onclick=()=>{const key=stationKey;openSearch(false,key);bBox.input.focus()};
function renderDecision(stages,now){
 const host=$('decision');host.replaceChildren();host.hidden=true;
 if(!selected||stationMode||selected.when||liveRide?.aboard)return;
 if(shown[0]&&!shown[0].past){
  const c=calculate(now),x=c.chosen,first=c.first;
  if(x&&first&&shown[0].id===first.t.id&&!trainChoices.some(Boolean)){
   const delta=first.end-x.end;
   const msg=delta>=3?'後発の'+(x.t.kind||hm(x.t.depart)+'発')+'が'+(first.proxy||x.proxy?'約':'')+delta+'分早い':
    c.next?.end===first.end?'次の便でも同じ到着見込み':x.fragile?'乗換の余裕わずか':null;
   if(msg)host.append(btn(msg,()=>comparison()));
  }
  if(moving()&&walking())host.append(btn('駅に着いた',()=>setWalk('station')));
 }
 host.hidden=!host.children.length;
}
// The new endpoint is optional. The same pure ranking runs on older Workers.
let evaluationUntil=0,requestedPlan=null;
async function compareRoutes(token){
 if(variants.length<2||selected?.when||trainChoices.some(Boolean)||liveRide||stationMode)return;
 const paths=[legs,...variants.filter(v=>v!==legs&&v.length<=4)].slice(0,4);
 if(legs.length>4)return;
 const host=$('decision'),now=Date.now(),walk=walking(),deadline=desired();
 const current=calculate(now).chosen;
 if(!current)return;
 let options;
 if(now>=evaluationUntil)try{
  const r=await fetch('./api/v1/journey/evaluate',{method:'POST',headers:{'Content-Type':'application/json'},
   body:JSON.stringify({routes:paths.map(path=>path.map(pushLeg)),transfer:p.transfer,walk,deadline,day:service(now).ymd}),signal:AbortSignal.timeout(7500)});
  if(r.status===404||r.status===405)evaluationUntil=now+300000;
  if(r.ok){
   const payload=await r.json();
   if(payload.expiresAt>Date.now())options=payload.results.map(r=>r.options?.[0]?.chosen);
  }
 }catch{}
 if(epoch!==token)return;
 if(!options){
  const pool=new Map();
  options=await Promise.all(paths.map(async (path,i)=>{
   if(!i)return {...current,arrival:current.end};
   const parts=await Promise.all(path.map(l=>{
    const key=sig([l]);
    if(!pool.has(key))pool.set(key,fetch('./api/departures?'+new URLSearchParams({line:l.line,from:l.from,to:l.to}),
      {signal:AbortSignal.timeout(6000)}).then(r=>r.ok?r.json():null).catch(()=>null));
    return pool.get(key);
   }));
   const x=compare(parts,Date.now(),{walk,deadline,transfer:p.transfer}).chosen;
   return x?{...x,arrival:x.end}:null;
  }));
 }
 if(token!==epoch||stationMode||!selected||liveRide||trainChoices.some(Boolean)||current.expires<=Date.now()||!options[0])return;
 const best=options.map((o,i)=>({o,i})).filter(({o,i})=>i&&o&&!o.fragile&&o.arrival!=null)
  .sort((a,b)=>a.o.arrival-b.o.arrival)[0];
 if(!best||host.childElementCount||Math.min(current.end,options[0].arrival)-best.o.arrival<5)return;
 const path=paths[best.i];
 host.hidden=false;
 host.append(btn((path.length>1?name(path[0].b)+'経由':getLine(path[0]).name)+'なら '+hm(best.o.arrival)+(best.o.schedule||best.o.proxy?'頃':'着見込み'),()=>{
  if(Date.now()>=current.expires||token!==epoch)return refresh();
  pick(variants.indexOf(path),best.o);
 }));
}

function editDeparture(){
 const key=origin(),input=$('walkMin');
 $('walkField').hidden=input.disabled=!key;
 $('walkField').querySelector('span').textContent=key?name(key)+'駅まで':'';
 input.value=walkAt(key);
 $('leaveForm').elements.clockMode.value=clockMode;
 $('departPage').showModal();
}
$('commutePrefs').onclick=editDeparture;
function applyDeparture(){
 variantCache.clear();
 if(stationMode&&stationKey)drawStation();
 else if(legs.length){draw();syncPush()}
 preferenceLabels();
}
$('leaveForm').onsubmit=e=>{
 e.preventDefault();
 if(origin()){
  save('walk-'+origin(),Number($('walkMin').value));
  if(!$('editor').hidden&&aBox.resolve()===origin())syncWalk();
 }
 clockMode=$('leaveForm').elements.clockMode.value;save('clockMode',clockMode);
 atStationUntil=0;walkingTrip=null;save('onFoot',null);
 $('departPage').close();$('preferencesPanel').close();$('analysis').close();applyDeparture();
};
function preferenceLabels(){
 $('commutePrefs').querySelector('span').textContent=({clock:'発車時刻',train:'発車まで',home:'家を出るまで'})[clockMode];
 $('prefs').querySelector('span').textContent=p.transfer+'分';
 $('displayPrefs').querySelector('span').textContent=twoRides?'次の便も表示':'乗る便のみ';
 $('oneRide').setAttribute('aria-pressed',!twoRides);
 $('twoRides').setAttribute('aria-pressed',twoRides);
}
$('preferences').onclick=()=>{preferenceLabels();$('preferencesPanel').showModal()};
for(const [trigger,panel] of [['displayPrefs','displayPage'],['legendPrefs','legendPage'],['linePrefs','linePage'],['creditPrefs','aboutPage']]){
 $(trigger).onclick=()=>$(panel).showModal();
}
for(const key of ['oneRide','twoRides'])$(key).onclick=()=>{
 twoRides=key==='twoRides';save('twoRides',twoRides);preferenceLabels();
 $('displayPage').close();if(!stationMode&&legs.length)draw();
};
$('alarmPrefs').onclick=()=>openNotifications();
$('widgetPrefs').onclick=()=>$('widgets').click();
$('soundPrefs').hidden=!native;
$('soundPrefs').onclick=()=>location.href='/android-notification-settings';
$('webOnly').hidden=native;
if(!native){
 $('alarmPrefs').firstChild.nextSibling.textContent='遅延のお知らせ';
 $('prefs').firstChild.nextSibling.textContent='乗り換え・朝の見守り';
}
function openNotifications(){
 if(native)location.href='/android-notifications';
 else if(!selected||stationMode||!legs.length){
  const body=menu('通知');
  body.append(el('h3','朝の見守り'),el('p','いつもより早く家を出る必要があるときにお知らせします。'),
   btn('通知する経路を選ぶ',()=>{$('stationMenu').close();openSearch(false,stationKey);(aBox.resolve()?bBox:aBox).input.focus()},'primary'),
   btn('通知設定を開く',()=>{$('stationMenu').close();$('notifications').showModal()},'outline'));
 }else $('notifications').showModal();
}
$('bell').onclick=openNotifications;
if(native){
 $('bell').setAttribute('aria-label','通知センター');

 // Construct a small route snapshot only for the locally bundled Android screen.
 window.trainNotificationRoutes=()=>{
  const routes=[],lines={};
  const add=(title,path,fixed=[])=>{
   if(!path?.length||path.length>6)return;
   const entries=path.map((l,i)=>{
    const line=getLine(l), t=fixed[i];
    lines[l.line]={id:line.id,name:line.name,code:line.code,color:line.color,stops:line.stops};
    return {line:l.line,from:l.from,to:l.to,pin:t?[t.time,t.number||'',t.end||'行先不明'].join('/'):''};
   });
   const options=graph.search(path[0].a,path.at(-1).b,'').filter(x=>x.length<=6&&sig(x)!==sig(path));
   const other=path.length===1&&options.find(x=>x.length===2&&x[0].line===path[0].line)||options[0];
   const alternate=(other||[]).map(l=>{
    const line=getLine(l);
    lines[l.line]={id:line.id,name:line.name,code:line.code,color:line.color,stops:line.stops};
    return {line:l.line,from:l.from,to:l.to};
   });
   routes.push({title,legs:entries,alternate,walk:walkAt(path[0].a)});
  };
  if(graph&&selected&&!stationMode){add(label(selected),legs,selected.when?shown:trainChoices);if(routes.length){routes[0].walk=walking();routes[0].deadline=(desired()??-1)%1440}}
  const stations=stationFav.filter(x=>graph.stations.has(x)).map(name);
  const hasCurrent=routes.length>0;
  if(graph)for(const q of bookmarks.filter(jrRoute).slice(0,39)){
   const paths=graph.search(q.a,q.b,q.via);
   const path=paths.find(a=>sig(a)===q.id)||paths[0];
   if(path)add(label(q),path);
  }
  return {routes,lines,stations,hasCurrent,transfer:p.transfer};
 };
}
$('widgets').onclick=()=>{
 if(native)location.href='/android-widgets';
 else $('widgetHelp').showModal();
};
document.querySelector('.logo').onclick=e=>{e.preventDefault();$('home').click()};
$('home').onclick=()=>{if(stationMode&&stationKey)$('stationForm').hidden=true;else if(selected&&!stationMode)editRoute(false);window.scrollTo(0,0)};
async function fullscreen(on){
 document.body.classList.toggle('wide',on);
 $('wide').setAttribute('aria-pressed',String(on));
 if(native)location.href=on?'/android-board-on':'/android-board-off';
 else try{
  if(on)await document.documentElement.requestFullscreen?.();
  else if(document.fullscreenElement)await document.exitFullscreen();
 }catch{/* The in-page layout works even if the host blocks full screen. */}
}
$('wide').onclick=()=>fullscreen(true);
$('shrink').onclick=()=>fullscreen(false);
document.addEventListener('fullscreenchange',()=>{if(!document.fullscreenElement)fullscreen(false)});
window.trainBack=()=>{
 const d=document.querySelector('dialog[open]:focus-within')||Array.from(document.querySelectorAll('dialog[open]')).at(-1);
 if(d)d.close();
 else if(document.body.classList.contains('wide'))fullscreen(false);
 else if(stationMode&&stationKey&&!$('stationForm').hidden)stationSearch(false);
 else if(!$('choices').hidden)$('choices').hidden=true;
 else if(selected&&!$('editor').hidden)editRoute(false);
 else return false;
 return true;
};
document.addEventListener('keydown',e=>{
 if(e.key==='Escape'&&!document.querySelector('dialog[open]')&&document.body.classList.contains('wide'))fullscreen(false);
});
function lookup(q){
 if(!graph)return;
 [aBox,bBox,viaBox].forEach(b=>b.close());
 const query=q?{...q}:{a:aBox.resolve(),b:bBox.resolve(),via:$('mid').hidden?'':viaBox.resolve()};
 if(!query.a||!query.b||(!q&&!$('mid').hidden&&!query.via))return fail('候補から駅を選択してください。');
 if(query.a===query.b||[query.a,query.b].includes(query.via))return fail('乗車駅・降車駅・乗換駅に異なる駅を指定してください。');
 const paths=graph.search(query.a,query.b,query.via);
 if(!paths.length)return fail('対応路線でつながる経路が見つかりません。駅名と乗換駅を確認してください。');
 if(!q){
  p.transfer=Number($('transferTime').value);
  save('options',p);
  if($('accessTime').dataset.key===query.a)save('walk-'+query.a,Number($('accessTime').value));
  preferenceLabels();settingsLabel();
 }
 leaveStation();
 editRoute(false);
 if(!q&&$('when').value!=='now'){
  query.when=$('when').value;query.at=$('atTime').value;
 }else if(q&&!q.keepTime){deleteTime(query)}
 variants=paths;selected={...query};fill(selected);fail('');
 window.scrollTo(0,0);
 pick(Math.max(0,paths.findIndex(v=>sig(v)===query.id)));
}
$('search').onsubmit=e=>{e.preventDefault();lookup()};
function chain(ls){
 const group=el('div','','chain');
 ls.forEach((leg,i)=>{
  if(i)group.append(el('span',name(ls[i-1].b)+(leg.a!==ls[i-1].b?'・徒歩で'+name(leg.a):'')+'乗換'));
  group.append(chip(getLine(leg)));
 });return group;
}
// Older deployments expose station departures under /departures only.
// Read the second station once per direction per refresh and never block
// confirmed boards indefinitely if that optional lookup is unavailable.
async function readRouteBoard(body,leg,signal){
 const line=getLine(leg);
 let other;
 if(line.id==='Seibu.Shinjuku'&&body.station&&body.scheduled&&[...body.rows,...(body.past||[])].some(t=>t.approx)){
  const to=leg.to+Math.sign(leg.to-leg.from);
  if(line.stops[to]){
   try{
    const limit=AbortSignal.timeout(3000);
    const r=await fetch('./api/departures?'+new URLSearchParams({line:leg.line,from:leg.to,to,history:180}),
     {cache:'no-store',signal:signal&&AbortSignal.any?AbortSignal.any([signal,limit]):limit});
    if(r.ok)other=await r.json();
   }catch{}
  }
 }
 return routeBoard(body,line,leg.from,leg.to,other);
}
async function variantSummary(path){
 const key=sig(path)+'/'+p.transfer+'/'+selected.when+'/'+selected.at,cached=variantCache.get(key);
 if(cached&&Date.now()-cached.ts<60000)return cached.text;
 const parts=await Promise.all(path.map(async leg=>{
  try{
   const r=await fetch('./api/departures?'+new URLSearchParams({line:leg.line,from:leg.from,to:leg.to,history:180}),{cache:'no-store',signal:AbortSignal.timeout(26000)});
   const body=await r.json();
   return r.ok&&Array.isArray(body.rows)?await readRouteBoard(body,leg):null;
  }catch{return null}
 }));
 const filtered=timed(parts,Date.now());
 const {stages}=connections(filtered,[filtered[0]?.latest],Date.now(),p.transfer);
 const first=stages[0]?.picked,last=stages.at(-1)?.picked;
 const text=first&&last&&last.arrive!==null?hm(first.depart)+'発 → '+hm(last.arrive)+(stages.some(x=>x.picked?.departureProxy)?'頃':'着')+'・所要'+(last.arrive-first.depart)+'分':'到着時刻を確認できません';
 variantCache.set(key,{ts:Date.now(),text});
 return text;
}
function fillChoiceSummaries(){
 variants.forEach((path,i)=>{
  const slot=$('choices').children[i]?.querySelector('.choiceSummary');
  if(slot)variantSummary(path).then(text=>{slot.textContent=text});
 });
}
function pick(index,request=null){
 requestedPlan=request;
 clearRevert();
 stop();rowAnchors.length=0;trainChoices=[];observeOpen=[];legs=variants[index];selected.id=sig(legs);save('last',{...cleanQuery(selected),picked:true});remember({ ...selected,description:planText(legs)});
 openInfo.clear();
 $('trip').replaceChildren(document.createTextNode(name(selected.a)),el('span','→'),document.createTextNode(name(selected.b)));$('pin').hidden=false;pinLabel();
 $('choices').hidden=true;
 const row=el('div','','chooser');summaryEl=el('span','','tripSummary');row.append(summaryEl);
 if(variants.length>1){
  const b=btn('別の経路 ›',()=>{$('choices').hidden=!$('choices').hidden;b.setAttribute('aria-expanded',!$('choices').hidden);if(!$('choices').hidden)fillChoiceSummaries()});
  b.setAttribute('aria-expanded','false');row.append(b);
 }
 $('chooser').replaceChildren(row);$('choices').replaceChildren();
 variants.forEach((path,i)=>{
  const b=btn('',()=>pick(i));b.append(chain(path),el('small','到着時刻を確認中…','choiceSummary'),el('small',path.length===1?'乗り換えなし':'乗り換え '+(path.length-1)+'回'));b.setAttribute('aria-pressed',i===index);$('choices').append(b);
 });
 $('routeinfo').textContent='';
 $('feedback').textContent='';$('notice').textContent='列車を確認しています。';
 activeRows=legs.map(()=>null);
 draw();refresh();syncPush();
}
function pinLabel(){
 const exists=bookmarks.some(b=>b.id===selected.id);
 $('pin').setAttribute('aria-pressed',String(exists));
 $('pin').setAttribute('aria-label',exists?'保存済みの経路を表示':'経路を保存');
 $('pin').lastElementChild.textContent=exists?'お気に入り済み':'お気に入りに追加';
}
$('pin').onclick=()=>{
 if(bookmarks.some(b=>b.id===selected.id))return $('saved').click();
 bookmarks.unshift({...cleanQuery(selected),description:planText(legs)});save('favorites',bookmarks);pinLabel();
};
function listSaved(){
 const box=$('bookmarks');box.replaceChildren();
 function add(q,group=null){
  const station=q.station;
  if(station?!graph.stations.has(station):!jrRoute(q))return;
  const row=el('div','','savedrow');
  const jump=btn(station?name(station)+'駅':label(q),()=>{$('favorites').close();station?enterStation(station):lookup(cleanQuery(q))});
  if(q.description)jump.append(el('small',q.description));
  row.append(jump);
  if(group){
   const menuBtn=btn('•••',()=>{
    const panel=menu(jump.firstChild.textContent);
    if(!station)panel.append(btn('この経路の通知',()=>{
     $('stationMenu').close();$('favorites').close();lookup(cleanQuery(q));$('routeAlert').click();
    },'outline'));
    if(station)panel.append(btn('ウィジェット管理',()=>$('widgets').click(),'outline'));
    if(native)panel.append(btn('ホーム画面に追加',()=>{
     window.trainShortcut=()=>({station:station||q.a,dest:q.b||'',via:q.via||'',path:q.id||'',title:jump.firstChild.textContent});
     $('stationMenu').close();location.href='/android-shortcut';
    },'outline'));
    panel.append(btn('お気に入りから削除',()=>{
     if(station)toggleFav(station);else{bookmarks.splice(bookmarks.indexOf(q),1);save('favorites',bookmarks);if(selected)pinLabel()}
     $('stationMenu').close();listSaved();
    },'outline'));
   },'dots');
   menuBtn.setAttribute('aria-label','メニュー');row.append(menuBtn);
   reorder(row,group,station||q,()=>save(station?'stations':'favorites',group));
  }
  box.append(row);
 }
 if(stationFav.length)box.append(el('h3','駅'));
 for(const station of stationFav)add({station},stationFav);
 if(bookmarks.length)box.append(el('h3','経路'));
 for(const q of bookmarks)add(q,bookmarks);
 if(native)box.append(btn('移動履歴　›',()=>location.href='/android-journeys','outline'));
 if(!box.children.length)box.append(el('p','駅の ☆ や経路の保存マークで追加できます。'));
 const history=savedSearches().recent;
 if(history.length){
  const cap=el('h3','最近見た駅・経路');
  cap.append(btn('履歴を消す',()=>{save('recent',[]);listSaved()}));box.append(cap);
  for(const q of history)add(q);
 }
}
$('saved').onclick=()=>{if(!graph)return;listSaved();$('favorites').showModal()};
$('favorites').addEventListener('close',()=>{
 if(stationMode ? !stationKey : !selected)quickSearch();
});
function updateClock(){
 const stamps=activeRows.map(d=>d?.ts).filter(Number.isFinite);
 $('clock').textContent=stamps.length?jst(Math.min(...stamps)).hm+' 更新':'';
 $('refresh').classList.toggle('warning',activeRows.some(d=>d?.error||d?.unavailable));
}
let mode=read('mode','times');
if(!['times','approach'].includes(mode))mode='times';
function syncMode(){
 for(const key of ['times','approach'])$(key).setAttribute('aria-pressed',String(mode===key));
}
for(const key of ['times','approach'])$(key).onclick=()=>{
 mode=key;save('mode',mode);syncMode();if(stationMode)drawStation();else draw();
};
syncMode();
const rowAnchors=[];
const shortClock=m=>hm(m).replace(/^0/,'');
function arrivalClock(t){
 const changed=t.arrival!=null&&t.arrival!==t.arrive;
 const clock=el('span','','hubclock'+(changed?' revised':''));
 if(t.departureProxy||t.approx)clock.append(el('span','≈','was'));
 if(changed)clock.append(el('span',shortClock(t.arrival),'was'),el('span','→','flow'));
 clock.append(el('time',shortClock(t.arrive),'eta'),el('span','着','unit'));
 return clock;
}
function departureSign(node,line){
 node.classList.add('departureSign');
 node.style.setProperty('--rail',railColor(line));
 node.style.setProperty('--rail-text',railText(line));
 return node;
}
function departureTime(t,station=false){
 const late=t.depart!==t.time,format=station?hm:shortClock;
 const cell=el('span','',station?'timing':'travelclock leaving');
 if(late){
  cell.classList.add('delayed');
  cell.append(el('span',format(t.time)+' →','timediff'));
 }
 const digits=late?el('span','','revisedDeparture'):cell;
 digits.append(el(station?'time':'b',format(t.depart)));
 if(!station)digits.append(el('small','発'));
 if(late)cell.append(digits);
 if(!late){
  const state=departureSignal(t);
  const signal=el('i','','signal '+state);
  signal.setAttribute('aria-hidden','true');
  signal.title={unknown:'遅れ未確認',slight:'1分未満の遅れ',checked:'定刻'}[state];
  cell.append(signal);
 }
 return cell;
}
function interchange(i){
 const previous=legs[i-1],leg=legs[i],train=shown[i-1];
 const link=el('div','','connector'),joint=el('span','','joint');
 joint.style.setProperty('--before-line',railColor(getLine(previous)));
 joint.style.setProperty('--after-line',railColor(getLine(leg)));
 joint.append(el('span'));
 link.append(joint,el('strong',name(previous.b),'hub'));
 if(train?.arrive!=null)link.append(arrivalClock(train));
 if(previous.b!==leg.a)link.append(el('span','徒歩 → '+name(leg.a),'walkLink'));
 return link;
}
function chooseRow(index,train){
 const previous=trainChoices.slice(),route=legs;
 trainChoices=train?[...shown.slice(0,index),train]:shown.slice(0,index);
 rowAnchors.length=index+1;
 draw();notify(false);
 undoChoice(()=>{if(route===legs){trainChoices=previous;draw();notify(false)}});
}
function routeSign(index,stage,info,map){
 const leg=legs[index],line=getLine(leg),{picked}=stage;
 const {title,direction,loop}=boardHeading(line,leg.from,leg.to);
 const frame=departureSign(el('section','','lcdboard dual'),line),glass=el('div','','lcdglass');
 frame.append(glass);
 const fixed=!!picked&&trainChoices[index]?.id===picked.id;
 const detail=()=>picked?detailsFor({...leg,line},picked,{info,index,fixed,choose:()=>chooseRow(index,fixed?null:picked)}):openNearby(index);
 const head=btn('',()=>openNearby(index),'sighead');
 if(line.code)head.append(el('span',line.code,'linecode'));
 head.append(el('span',title,'linetitle'),el('span',direction,'desc'));
 glass.append(head);
 if(!picked||stage.independent){
  head.onclick=()=>enterStation(leg.a);
  head.setAttribute('aria-label',name(leg.a)+'駅の発車標を開く');
  if(!picked)return frame;
  glass.append(el('div',name(leg.a)+'発の時刻表　接続未確認','looseLabel'));
 }else{
  head.setAttribute('aria-haspopup','dialog');
  head.setAttribute('aria-label',name(leg.a)+'駅 '+title+' '+direction+'・前後の便');
  head.append(el('span','','scheduleArrow'));
 }
 const pair=candidatePair(stage,rowAnchors[index]);
 rowAnchors[index]=pair[0].id;
 const rows=twoRides&&!map?pair:[picked];
 for(const t of rows){
  const active=!stage.independent&&t===picked,late=t.depart!==t.time;
  const row=btn('',stage.independent?()=>detailsFor({...leg,line},t):active?detail:()=>chooseRow(index,t),'lcdrun'+(late?' retimed':''));
  row.setAttribute('aria-pressed',String(active));
  const kind=loop?'山手線':t.kind||'種別不明';
  const spec=el('span','','spec');
  spec.append(el('strong',kind,'lcdkind'+(kind.length===2?' short':kind.length>4?' long extended':kind.length===4?' long':'')));
  if(t.past)spec.append(el('small',Number.isInteger(t.pastDelay)?'記録':'時刻表'));
  if(!index&&!t.past&&!selected.when&&clockMode!=='clock'&&!liveRide?.aboard&&!map){
   spec.append(el('small',leaveLabel(t.depart,Date.now(),walking(),clockMode==='home'&&!atPlatform()?'home':'train')));
  }
  const dep=departureTime(t);
  const right=el('span','','rightpair');
  const bound=loop&&(!t.end||/回り|山手線|方面/.test(t.end))?direction:t.end||name(leg.b)+'方面';
  const end=el('strong',bound,'terminal'+(loop?' loop':'')+(bound.length>7?' long':''));
  if(!/(行|行き|方面|回り|行先不明)$/.test(bound))end.append(el('small','行'));
  right.append(end);
  if(t.arrive!=null){
   const sub=el('span','','alight');
   const eta=el('span','','travelclock arriving'+(t.arrive!==t.arrival?' adjusted':''));
   eta.append(el('b',(t.departureProxy?'≈':'')+shortClock(t.arrive)),el('small','着'));
   sub.append(el('span',name(leg.b),'letplace'),eta);
   right.append(sub);
  }
  row.append(spec,dep,right);
  row.setAttribute('aria-label',[kind,dep.textContent,end.textContent,right.children[1]?.textContent||'',
   Number.isInteger(t.delay)?describe(t):'遅れ未確認',stage.independent?'接続未確認・詳細を見る':active?'選択中・詳細を見る':'この便を選択'].join(' '));
  glass.append(row);
 }
 if(map)glass.append(showPosition(picked,index));
 if(stage.independent){
  glass.append(btn(name(leg.a)+'駅から検索',()=>lookup({a:leg.a,b:selected.b,via:'',id:sig(legs.slice(index)),when:selected.when,at:selected.at,keepTime:true}),'reveal'));
  return frame;
 }
 if(legs.length>=3&&!map&&twoRides)frame.classList.add('compact');
 if(native&&picked.past&&!picked.stationEstimate)glass.append(btn('この電車に乗った',()=>pickRide(index,picked),'pastSelect'));
 return frame;
}
function showPosition(t,index,b){
 const leg=b||legs[index],track=position(b?.line||getLine(leg),leg,t.loc);
 if(!track)return el('div',t.loc||'位置未確認','noTrack');
 const host=el('div','','railMap');
 host.setAttribute('aria-label','現在地 '+t.loc);
 track.stops.forEach((stop,k)=>{
  const node=el('span',stop,'stopName');
  if(k)node.append(el('i','','incoming'));
  if(k===track.stops.length-1)node.classList.add('originStop');
  if(stop==='…')node.classList.add('skipped');
  if(k===0&&track.near)node.append(el('i','','vehicle'));
  host.append(node);
  if(k===track.stops.length-1)return;
  const link=el('span','','railLink');
  if(k===0&&!track.near)link.append(el('i','','vehicle'));
  host.append(link);
 });
 for(const v of host.querySelectorAll('.vehicle'))v.append($('byStation').querySelector('svg').cloneNode(true));
 return host;
}
function stationRow(t,b){
 const row=btn('',()=>detailsFor(b,t),'ride');
 if(t.past)row.classList.add('previousTrain');
 const timing=departureTime(t,true),kind=el('strong',t.kind||'種別不明','trainKind');
 const live=Number.isInteger(t.delay)&&t.delay>=0;
 if(t.depart!==t.time)row.classList.add('retimed');
 const dest=el('strong',t.end||'行先不明','endName');
 if(t.end&&!/(行|行き|回り|方面|行先不明)$/.test(t.end))dest.append(el('small','行'));
 const flags=el('span','','flags');
 if(t.past)flags.append(el('span',live||Number.isInteger(t.pastDelay)?'記録':'時刻表','pastTag'));
 if(!t.past&&clockMode!=='clock'&&!liveRide?.aboard){
  const why=clockMode==='home'&&!atPlatform()?'home':'train';
  if(t.depart>=service(Date.now()).minute+(why==='home'?walking():0))
   flags.append(el('span',leaveLabel(t.depart,Date.now(),walking(),why),'remaining'));
 }

 row.setAttribute('aria-label',[kind.textContent,hm(t.depart)+'発',dest.textContent,live?describe(t):'遅れ未確認','列車詳細'].join(' '));
 row.append(kind,timing,dest,flags);
 return row;
}
function situation(data,idx,now){
 const samples=observations(data,now);
 if(!samples.length){
  const note=data.unavailable==='live'?'列車位置の取得に失敗しました。':!data.count.active?'現在、列車位置の配信を確認できません。':'この区間で遅れを確認できる列車はまだありません。';
  return el('div',note,'unknownHint');
 }
 const details=el('details','','situation');
 details.open=!!observeOpen[idx];
 details.ontoggle=()=>{if(details.isConnected)observeOpen[idx]=details.open};
 const late=samples.filter(s=>s.delay>=1),max=late[0]?.delay||0;
 const summary=el('summary'),status=max?late.length+'本に遅れ・最大'+max+'分':'1分以上の遅れなし';
 summary.append(el('span','同じ区間の運行状況','scopeLabel'),el('strong',status,max>=5?'late':max?'behind':'ontime'));
 const rows=el('div','','observed');
 rows.append(el('p',name(legs[idx].a)+' → '+name(legs[idx].b)+' を通る'+samples.length+'本の観測値です。乗車候補より前の便を含みます。'));
 samples.forEach(t=>{
  const r=el('div','','observedRow');
  r.append(el('span',hm(t.time)+'発予定'),el('span',t.loc),el('strong',describe(t),t.delay>=5?'late':t.delay?'behind':'ontime'),el('small',jst(t.at).hm+' 時点'));
  rows.append(r);
 });
 details.append(summary,rows);
 return details;
}
// A different train with a bigger delay does not establish a trend.
function showInsight(items,now,detail=false){
 const bar=$('insight'),day=service(now);
 bar.hidden=true;
 if(!stationMode&&(selected?.when||liveRide?.aboard))return;
 const stats=[];
 for(const x of items){
  if(!x.data?.rows||service(x.data.ts).ymd!==day.ymd)continue;
  const key=['trace',day.ymd,x.line.id,x.from,x.dir].join('/');
  let history=[];
  try{history=JSON.parse(sessionStorage.getItem(key))||[]}catch{}
  const rows=observe(history,x.data,now);
  try{sessionStorage.setItem(key,JSON.stringify(rows.slice(0,36).map(r=>({...r,trace:r.trace.slice(-8)}))))}catch{}
  const s=signals(rows,now,x.train?.time??day.minute+walking(),5);
  const peak=Math.max(0,...s.series,x.train?.delay||0);
  const tag=s.stopped?'同じ区間で遅れ増加':s.trend>0?'遅れ拡大中':s.trend<0?'回復傾向':
   s.bunched?'列車間隔が短縮':s.gap?'運転間隔に乱れ':peak>=p.limit?'最大'+peak+'分遅れ':'';
  stats.push({...x,...s,tag,peak});
 }
 const main=stats.filter(x=>x.tag).sort((a,b)=>Number(b.stopped)-Number(a.stopped)||b.peak-a.peak)[0];
 const first=items[0]?.train,home=!stationMode&&shown.at(-1)&&first&&walking()&&first.depart>=day.minute+walking();
 const plan=home&&!trainChoices.some(Boolean)&&!selected?.when?calculate(now):null;
 const target=plan?.leaveBy;
 const hint=home&&!moving()&&clockMode!=='home'&&target>day.minute?hm(target)+'までの出発が目安':
  home&&!moving()&&clockMode!=='home'?(first.time-day.minute-walking()<=0?'発車まで余裕なし':hm(first.time-walking())+'までに出発'):'';
 const action=hint||(!stationMode&&!shown.at(-1)?'':atPlatform()?'駅にいる':walking()&&(!main||clockMode!=='home')?'今から乗れる便':'');
 if(!main&&!action&&!detail)return;
 bar.hidden=detail;bar.classList.toggle('advisory',!!main);
 bar.replaceChildren(el('b',main?main.line.code+'　'+main.tag:action),el('span',(main?action:'詳細')+'  〉'));
 const open=()=>{
  const box=$('evidence');
  box.replaceChildren();
  if(home)box.append(el('h3',hint||hm(Math.max(day.minute,first.time-walking()))+'までに出発'),el('p',hm(first.depart)+'発　'+first.kind+'　'+first.end+'行'));
  if(walkAt(origin()))box.append(btn(atPlatform()?'駅までの時間を戻す':'駅にいる',()=>{
   atStationUntil=atPlatform()?0:Date.now()+60*60000;atStationKey=origin();$('analysis').close();applyDeparture();
  },'outline'));
  if(detail&&!stats.length)box.append(el('p','遅れ未確認'));
  const list=stationMode&&main?[main,...stats.filter(x=>x!==main&&x.tag)]:stats;
  for(const s of list){
   const head=el('h3');head.append(chip(s.line),el('span',s.label));
   box.append(head);
   if(!s.series.length){box.append(el('p','遅れ未確認'));continue}
   if(s.tag)box.append(el('b',s.tag+(s.spot?'　'+s.spot:'')));
   for(const t of s.samples.slice().reverse()){
    const row=el('div','','sampleLine');
    row.append(el('strong',hm(t.time)+'予定'),el('span',t.loc||'位置未確認'),
      el('b',t.d?t.d+'分遅れ':'定刻',t.d?'behind':''));
    if(t.gain)row.append(el('small','前回比 '+(t.gain>0?'+':'')+t.gain+'分'));
    box.append(row);
   }
   const v=s.series.slice(-3).sort((a,b)=>a-b);
   if(s.train&&s.train.delay==null&&v.length===3&&v[1]>=p.limit&&s.series.at(-1)>=p.limit)
    box.append(el('p','先行3本からの試算　同程度の遅れなら '+hm(s.train.time+v[1])+'発'));
  }
  box.append(el('p',jst(now).hm+' 時点'),btn('出発の目安を設定',editDeparture,'outline'));
  $('analysis').showModal();
 };
 if(detail)open();else bar.onclick=open;
}
const openInfo=new Set();
function draw(automatic=false){
 clearTimeout(expiryTimer);
 if(automatic&&shown.some(Boolean)&&postpone())return;
 if(stationMode)return;
 const hero=$('arrivalHero');hero.hidden=true;hero.replaceChildren();
 const list=$('legs');list.replaceChildren();list.classList.toggle('many',legs.length>1);
 const now=Date.now();
 updateClock();
 const filtered=timed(activeRows,now);
 const choices=trainChoices.slice();
 if(!choices[0]&&filtered[0]?.latest)choices[0]=filtered[0].latest;
 const {stages,nextExpiry}=connections(filtered,choices,now,p.transfer);
 shown=stages.map(s=>s.picked);
 const past=shown[0]?.past||shown[0]?.depart<service(now).minute;
 const historical=selected?.when==='depart'&&queryMinute()<service(now).minute;
 const gap=historical?stages.findIndex((stage,i)=>stage.after!=null&&stage.after<service(now).minute&&
  stage.after<activeRows[i]?.historyStart&&stage.picked&&stage.picked.depart>=activeRows[i].historyStart):-1;
 const partial=gap>=0;
 const inferred=shown.some(t=>t?.stationEstimate);
 $('journeyTools').hidden=partial||inferred||!shown[0]||!!past||!shown.at(-1);
 $('tryLater').hidden=!!selected?.when;
 $('travel').textContent=native?'案内開始':shown[0]?.depart<=service(now).minute+1?'乗った':'この便で行く';
 $('timeHint').hidden=!selected?.when;
 $('reviewRide').hidden=!historical||!!filtered[0]?.outOfRange||!activeRows[0]?.past?.some(t=>!t.wasCancelled);
 $('timeHint').textContent=selected?.when==='last'?'本日の終電　×':(selected?.at||'')+(selected?.when==='arrive'?' 着まで':' 発以降')+'　×';
 quality(activeRows,stages.flatMap((s,i)=>twoRides&&mode!=='approach'?candidatePair(s,rowAnchors[i]):s.picked?[s.picked]:[]));

 const first=stages[0]?.picked,last=stages.at(-1)?.picked;
 renderDecision(stages,now);
 if(summaryEl){
  summaryEl.replaceChildren();
  if(partial)summaryEl.textContent=name(legs[gap].a)+'は'+shortClock(activeRows[gap].historyStart)+'以降のみ取得';
  else if(inferred)summaryEl.textContent='≈ 到着は時刻表から推定';
  else if(historical&&past)summaryEl.textContent='過去の便';
  else if(!trainChoices.length&&twoRides&&mode!=='approach'&&stages.slice(0,-1).some(s=>s.picked&&s.rows.length>1))
   summaryEl.textContent='便を選ぶと乗り継ぎを更新';
  summaryEl.classList.toggle('historyGap',partial);
 }

 if(first&&last&&last.arrive!=null){
  hero.append(arrivalClock(inferred?{...last,departureProxy:true}:last));hero.hidden=false;
  hero.setAttribute('aria-label',name(selected.b)+' '+hm(last.arrive)+'着');
 }
 let next=Math.min(60000-now%60000,nextExpiry-now);
 legs.forEach((leg,i)=>{
  const data=activeRows[i],line=getLine(leg),{rows,picked,after}=stages[i];
  const lost=data?.rows&&after!==null&&trainChoices[i]&&picked?.id!==trainChoices[i].id;
  if(lost){
   trainChoices.length=i;
   $('feedback').textContent='選んだ便が候補から外れたため、乗り継ぎを更新しました。';
  }
  if(picked&&trainChoices[i]?.id===picked.id&&picked.at)trainChoices[i]=picked;
  if(i)list.append(interchange(i));
  const info=el('details','','extraInfo');
  info.append(el('summary','運行状況'));
  info.open=openInfo.has('board'+i);
  info.ontoggle=()=>{if(info.isConnected)info.open?openInfo.add('board'+i):openInfo.delete('board'+i)};
  if(data?.message){
   const id=[leg.line,leg.a,leg.b,i].join('/');
   const detail=el('details','','routeAlert');
   detail.open=openInfo.has(id);
   detail.append(el('summary','路線情報'),el('p',data.message));
   detail.addEventListener('toggle',()=>{if(detail.isConnected)detail.open?openInfo.add(id):openInfo.delete(id)});
   info.append(detail);
  }
  if(data?.statusFailed)info.append(el('div','運行情報を取得できません','pending'));
  const pos=data?.positions?.filter(p=>p.until>now)||[];
  if(pos.length){
   const d=el('details','','unknownHint');d.append(el('summary','路線全体の走行位置　'+pos.length+'本'));
   for(const p of pos)d.append(el('p',p.no+'　'+p.loc+'　'+(p.delay===null?'遅れ不明':p.delay?p.delay+'分遅れ':'定刻')));
   info.append(d);
  }
  if(!data?.scheduled&&data?.count&&data.count.trips&&service(data.ts).ymd===service(now).ymd)info.append(situation(data,i,now));
  const detached=after===null&&!busy&&!['arrive','last'].includes(selected?.when)
   ?standaloneStage(data,now,Math.max(service(now).minute,selected?.when==='depart'?queryMinute():0)):null;
  const panel=routeSign(i,detached||stages[i],info,mode==='approach');
  const cancelled=(data?.rows||[]).filter(t=>t.cancelled===true&&t.at&&t.until>now&&t.time>=after);
  if(cancelled.length)panel.append(el('div','運休　'+cancelled.map(t=>hm(t.time)+' '+(t.kind||'')+' '+(t.end||'')).join(' ／ '),'cancelled'));
  if(detached){
   const expiry=detached.rows.map(t=>t.until).filter(v=>v>now);
   if(expiry.length)next=Math.min(next,Math.min(...expiry)-now);
  }else if(!data||data.error||!rows.length){
   const back=selected.when&&selected.when!=='last'&&queryMinute()<service(now).minute;
   const msg=data?.unverified&&!data.rows?.length?name(leg.b)+'への停車未確認':filtered[i]?.outOfRange?'過去の検索は同じ営業日の3時間前までです。':back&&!rows.length&&data?.rows?'この時間の記録はありません。'+(native?'乗った便の時刻を手入力できます。':''):i===0&&selected.when&&data?.rows?.length&&!rows.length&&activeRows.every(d=>d?.rows)?'指定条件で乗り継げる便がありません。':!data?'列車を確認しています…':after===null?'接続未確認':data.error||(data.unavailable==='table'?'時刻表を取得できません。':!data.count.table?'この路線の列車時刻表は本日取得できません。':!data.count.trips?'直通の停車列車を確認できません。乗換駅を指定して再検索してください。':i?hm(after)+' 以降に乗り継げる本日の便はありません。':'本日の乗車候補はありません。');
   panel.append(el('div',msg,'empty'));
   if(data&&!busy)panel.append(btn(name(leg.a)+'駅の発車標を見る　›',()=>enterStation(leg.a),'stationEscape'));
  }else{
   if(data.unavailable==='live'&&info.childElementCount===1)info.append(el('p','現在、列車位置を取得できません。'));
   if(data.scheduled)info.append(el('p','現在は時刻表を表示しています。'));
   if(data.message&&!/^(?:西武鉄道各線は|現在、)?平常(?:通り|どおり)(?:運行しております|運転しています)。?$/.test(data.message.trim()))panel.append(btn('運行情報あり　›',()=>detailsFor({...leg,line},picked,{info}),'serviceNote'));
  }
  list.append(panel);
 });
 showInsight(legs.map((l,i)=>({line:getLine(l),from:l.from,dir:pushLeg(l).dir,label:name(l.a)+' → '+name(l.b),data:activeRows[i],train:stages[i].picked})),now);
 syncRide();
 fitBoard();
 expiryTimer=setTimeout(()=>{draw(true);if(!busy)notify(false)},Math.max(100,next+50));
}
// Shrink only the labels that exceed their own cell. Preserve glyph proportions.
function fitBoard(){
 const cells=document.querySelectorAll('.trainKind,.endName,.timing,#trip,.terminal,.lcdkind,.alight,.leaving');
 for(const node of cells){
  node.style.removeProperty('font-size');
  node.classList.remove('wrapLabel');
 }
 for(const node of cells){
  const size=parseFloat(getComputedStyle(node).fontSize);
  if(node.scrollWidth>node.clientWidth+1&&node.clientWidth){
   const scale=node.clientWidth/node.scrollWidth;
   const label=node.matches('.terminal,.trainKind,.endName,.lcdkind,.alight');
   node.style.fontSize=Math.max(label?12:10,Math.floor(size*scale*9.8)/10)+'px';
   if(label&&node.scrollWidth>node.clientWidth+1)node.classList.add('wrapLabel');
  }
 }
}
window.addEventListener('resize',fitBoard);
if(window.ResizeObserver){
 let width=0;
 new ResizeObserver(([entry])=>{
  if(width!==entry.contentRect.width){width=entry.contentRect.width;fitBoard()}
 }).observe($('legs'));
}
function settingsLabel(){
 if(p.morning?.enabled&&!native){
  $('summary').textContent='朝の見守り　'+dayLabel(p.days)+'　'+p.morning.wake+'〜　'+p.morning.leave+'出発';
  return;
 }
 $('summary').replaceChildren(document.createTextNode(dayLabel(p.days)+(p.skip?'（祝日を除く）':'')),el('br'),document.createTextNode(p.start+' 〜 '+p.end+' 発　'+p.limit+'分以上　乗り換え最低'+p.transfer+'分'));
}
function controls(){
 if(stationMode)return;
 $('refresh').disabled=busy||!legs.length;
 $('refresh').setAttribute('aria-busy',String(busy));
 $('refresh').setAttribute('aria-label',busy?'更新中':'更新');
 $('bell').classList.toggle('active',active);
 $('track').disabled=!legs.length||(busy&&!active);$('now').disabled=busy||!legs.length;
 $('track').textContent=active?'追跡を停止':'この時間帯を追跡';$('now').hidden=active;$('notify').hidden=!active||!!reg;
 $('explain').textContent=(active?(immediate?'曜日設定に関係なく、今から30分間追跡します。':'指定の発車時間帯を最長2時間追跡します。'):'画面の表示中に追跡できます。')+'約1分ごとに全区間を確認し、画面を離れると終了します。'+(reg?'変化を端末にも通知します。':'');
}
function notify(process){
 const now=Date.now(),day=service(now),details=[],changesList=[];
 const {stages}=connections(timed(activeRows,now).map(checkedBoard),trainChoices.map(t=>t?.stationEstimate?null:t),now,p.transfer);
 for(let i=0;i<legs.length;i++){
  const leg=legs[i],rows=stages[i].rows.filter(r=>immediate?r.depart<=day.minute+30:inWindow(r,p,day));
  const count=rows.filter(t=>t.delay>=p.limit).length,missing=rows.filter(t=>t.delay===null).length;
  const pre=name(leg.a)+'発';
  details.push(pre+'　'+(stages[i].after===null?'接続未確認':!activeRows[i]?.count?.table?'情報なし':!rows.length?'対象なし':missing===rows.length?'遅れ不明（'+missing+'本）':count+'本が'+p.limit+'分以上の遅れ'+(missing?'（不明 '+missing+'本）':'')));
  if(!active||!process)continue;
  const {next,events}=changes(historyByLeg[i]||new Map(),rows,p.limit);
  historyByLeg[i]=next;
  for(const {kind,t,old} of events)changesList.push(name(leg.a)+' '+hm(t.time)+'発　'+kind+'　'+(old&&t.delay?old+'分 → ':'')+describe(t));
 }
 const title=active?(changesList.length?'遅延情報の更新':'追跡中'):'指定時間帯の状況';
 const body=(changesList.length?changesList:details).join('\n');
 $('notice').replaceChildren(el('strong',title),document.createTextNode(body));
 if(changesList.length&&active&&reg&&!document.hidden)reg.showNotification('Train Analyzer｜'+label(selected),{body:changesList.slice(0,5).join('\n')+'\n'+day.hm+'確認',icon:'./train192.png',tag:'route-notice'}).catch(()=>{$('feedback').textContent='端末に通知できません。画面でご確認ください。';reg=null;controls()});
}
function scheduleVisible(){
 clearTimeout(autoTimer);
 if(!stationMode&&!busy&&!active&&!document.hidden&&legs.length)autoTimer=setTimeout(refresh,60000);
}
async function refresh(){
 if(stationMode)return refreshStation();
 clearTimeout(autoTimer);
 clearTimeout(noticeTimer);cancelRefresh?.abort();const v=++epoch;
 const abort=cancelRefresh=new AbortController(),timeout=setTimeout(()=>abort.abort(),26000);
 busy=true;controls();$('updates').textContent='各区間の列車を確認しています…';
 const results=await Promise.all(legs.map(async leg=>{
  try{
   const params=new URLSearchParams({line:leg.line,from:leg.from,to:leg.to,history:180});
   const r=await fetch('./api/departures?'+params,{cache:'no-store',signal:abort.signal});
   const body=await r.json();
   if(!r.ok||!Array.isArray(body.rows)||!body.count)throw Error();
   if(body.unavailable==='table')throw Error();
   return rememberBoard(sig([leg]),await readRouteBoard(body,leg,abort.signal));
  }catch{return previousBoard(sig([leg]))||{error:'時刻表を取得できません。'}}
 }));
 clearTimeout(timeout);if(v!==epoch)return;
 busy=false;activeRows=results;
 if(requestedPlan){
  const x=calculate().chosen;
  if(x&&x.end===requestedPlan.arrival&&x.path.every((t,i)=>{
   const wanted=requestedPlan.path[i];
   return wanted&&t.number===wanted.number&&t.time===wanted.time&&t.depart===wanted.depart&&t.end===wanted.end;
  }))trainChoices=x.path.slice();
  else $('feedback').textContent='運行情報が変わりました。最新の候補を表示しています。';
  requestedPlan=null;
 }
 $('updates').textContent='';
 if(active&&Date.now()>=deadline)stop('追跡時間が終了しました。');
 controls();draw(true);notify(true);scheduleVisible();compareRoutes(v).catch(()=>{});
 if(active)noticeTimer=setTimeout(()=>{if(Date.now()>=deadline)stop('追跡時間が終了しました。');else refresh()},Math.min(60000,deadline-Date.now()));
}
function stop(s=''){
 clearTimeout(noticeTimer);active=false;immediate=false;reg=null;historyByLeg=[];controls();scheduleVisible();
 if(s){$('feedback').textContent=s;if(legs.length)notify(false)}
}
function start(quick){
 if(active)return stop('追跡を停止しました。');
 clearTimeout(autoTimer);active=true;immediate=quick;deadline=Date.now()+(quick?1800000:7200000);
 $('feedback').textContent='';historyByLeg=[];controls();
 const age=Math.max(...activeRows.map(d=>Date.now()-(d?.ts||0)));
 if(age>=60000)return refresh();
 notify(true);noticeTimer=setTimeout(refresh,Math.max(500,60000-age));
}
$('refresh').onclick=refresh;$('track').onclick=()=>start(false);$('now').onclick=()=>start(true);
$('notify').onclick=async()=>{
 try{
  if(!('Notification'in window&&'serviceWorker'in navigator)||await Notification.requestPermission()!=='granted')throw Error();
  await navigator.serviceWorker.register('./sw.js');const sw=await navigator.serviceWorker.ready;
  if(active){reg=sw;$('feedback').textContent='次回の変化から端末にも通知します。';controls()}
 }catch{$('feedback').textContent='端末の通知許可と対応ブラウザをご確認ください。'}
};
document.addEventListener('visibilitychange',()=>{
 if(document.hidden&&active)stop('画面が非表示になったため追跡を終了しました。');
 if(document.hidden)clearTimeout(autoTimer);
 if(stationMode){if(document.hidden)clearTimeout(stationTick);else refreshStation();return}
 if(!document.hidden&&legs.length){
  draw(true);notify(false);
  if(!busy&&activeRows.some(d=>!d?.ts||Date.now()-d.ts>=60000))refresh();
  else scheduleVisible();
 }
});
function option(n,l,name,checked,type){
 const label=document.createElement('label'),input=document.createElement('input'),span=document.createElement('span');
 input.type=type;input.value=n;input.name=name;input.checked=checked;span.textContent=l;label.append(input,span);return label;
}
$('edit').onclick=$('prefs').onclick=()=>{
 $('settings').querySelector('h2').textContent=native?'乗り換え時間':'乗り換え・通知設定';
 $('days').replaceChildren(...[1,2,3,4,5,6,0].map(i=>option(i,'日月火水木金土'[i],'day',p.days.includes(i),'checkbox')));
 $('limits').replaceChildren(...[1,3,5,10].map(i=>option(i,i+'分','limit',p.limit===i,'radio')));
 $('transfers').replaceChildren(...transferMinutes.map(i=>option(i,i+'分','transfer',p.transfer===i,'radio')));
 $('morningOn').checked=!!p.morning?.enabled;
 $('wake').value=p.morning?.wake||'06:30';$('usualLeave').value=p.morning?.leave||'07:40';
 $('arriveBy').value=p.morning?.deadline||'';
 $('earlyWarn').checked=p.morning?.earlyWarning??!!p.morning?.enabled;
 $('morningOn').onchange=()=>{
  $('morningFields').hidden=!$('morningOn').checked;
  $('start').closest('fieldset').hidden=$('morningOn').checked;
 };
 $('morningOn').onchange();
 $('start').value=p.start;$('end').value=p.end;$('skip').checked=p.skip;
 $('error').textContent='';$('settings').showModal();
};
$('options').onsubmit=e=>{
 e.preventDefault();const f=new FormData(e.target),next={...p,days:f.getAll('day').map(Number),limit:+f.get('limit'),transfer:+f.get('transfer'),start:$('start').value,end:$('end').value,skip:$('skip').checked};
 if(!validate(next)){$('error').textContent='曜日を選び、開始より後の終了時刻を指定してください。';return}
 if(!native){
  const w=next.morning={enabled:$('morningOn').checked,earlyWarning:$('earlyWarn').checked,wake:$('wake').value,leave:$('usualLeave').value,deadline:$('arriveBy').value};
  if(w.enabled&&(!selected||!legs.length||stationMode||legs.length>4)){
   $('error').textContent='先に経路案内で、乗換3回までの経路を選んでください。';return;
  }
  if(w.enabled){w.route=sig(legs);w.label=label(selected)}
  if(w.enabled&&(!isTime(w.wake)||!isTime(w.leave)||w.wake<'03:00'||w.leave<w.wake||
    minutes(w.leave)-minutes(w.wake)>230||w.deadline&&w.deadline<=w.leave)){
   $('error').textContent='見守り開始は3時以降で出発の230分前まで、到着は出発後に指定してください。';return;
  }
 }
 p=next;$('transferTime').value=p.transfer;save("options",p);settingsLabel();$("settings").close();$("preferencesPanel").close();variantCache.clear();if(!stationMode&&legs.length){draw();notify(false)}stop("設定を保存しました。");syncPush();
};
document.querySelectorAll('.close').forEach(b=>b.onclick=()=>b.closest('dialog').close());
async function init(){
 settingsLabel();
 try{
  let lines;
  try{
   const res=await fetch('./api/lines',{cache:'no-store',signal:AbortSignal.timeout(23000)});
   lines=await res.json();if(!Array.isArray(lines)||!lines.length)throw Error();
   save('catalog',lines);
  }catch{lines=read('catalog',[]);if(!lines.length)throw Error()}
  graph=makeGraph(lines);
  const jr=lines.filter(l=>l.id.startsWith('JR-East.')).length;
  $('linePrefs').querySelector('span').textContent=lines.length+'系統';
  $('coverage').textContent=lines.length+'系統（JR東日本 '+jr+'）・'+graph.stations.size+'駅';
  $('lineInfo').textContent='取得済みの事業者　'+[...new Set(lines.map(l=>({'JR-East':'JR東日本',Toei:'東京都交通局',Seibu:'西武',TokyoMetro:'東京メトロ',Tobu:'東武',Keikyu:'京急',Keio:'京王'})[l.id.split('.')[0]]))].join('・')+'。路線・区間により時刻表や遅れが提供されない場合があります。';
  if(!lines.some(l=>l.id.startsWith('TokyoMetro.'))) $('lineInfo').textContent+=' 東京メトロは現在未接続です。';
  lines.sort((a,b)=>a.name.localeCompare(b.name,'ja')).forEach(l=>{
   const d=el('details'),sum=el('summary');sum.append(chip(l));d.append(sum,el('p',l.stops.map(s=>s[1]).join('・')));$('lineList').append(d);
  });
  const query=new URLSearchParams(location.search),entry=canon(query.get('station')),dest=canon(query.get('dest'));
  const {station,last:q}=savedSearches();
  $('go').disabled=false;
  if(!entry&&webTrip&&jrRoute(webTrip.q)){lookup(webTrip.q);if(legs.length)return}
  if(!entry&&applyRoutine())return;
  if(graph.stations.has(entry)){
   if(graph.stations.has(dest))lookup({a:entry,b:dest,via:canon(query.get('via')),id:query.get('path')||''});
   if(!legs.length)enterStation(entry);
   return;
  }
  if(read('view',q?'route':'station')==='station'){
   if(graph.stations.has(station))enterStation(station);
   else openSearch(true);
   return;
  }
  if(jrRoute(q))lookup(q);
  if(!legs.length)openSearch(false);
  if(!jr)$('lineInfo').textContent+=' JRの路線情報は未取得です。';
 }catch{
  $('editor').hidden=false;
  fail('路線を取得できません。再読み込みしてください。');$('trip').textContent='路線情報なし';$('lineInfo').textContent='未取得';
  $('chooser').replaceChildren(btn('再読み込み',()=>location.reload()));
 }
}

// ---- Web Push: delay notices even with the page closed ----
const VAPID_PUBLIC_KEY='BNFRF2hrWG1x8qbj7XTieBJI2Cl4KQ9kSWJoUMZvHxV8ZR1kUxNIPLBKVC_vU-69eOsMYrGH54lFfYxzk7miH2k';
const b64uToBytes=str=>{
 const pad='='.repeat((4-str.length%4)%4);
 return Uint8Array.from(atob((str+pad).replace(/-/g,'+').replace(/_/g,'/')),c=>c.charCodeAt(0));
};
const pushSupported=()=>'serviceWorker'in navigator&&'PushManager'in window&&'Notification'in window;
async function currentSubscription(){
 if(!pushSupported())return null;
 const reg=await navigator.serviceWorker.getRegistration('./');
 return reg?reg.pushManager.getSubscription():null;
}
function pushLeg(l){
 const stops=getLine(l).stops;
 let dir=Math.sign(l.to-l.from);
 if(l.line==='JR-East.Yamanote'&&Math.abs(l.to-l.from)>(stops.length-1)/2)dir*=-1;
 return {line:l.line,from:l.from,to:l.to,dir,aName:name(l.a)};
}
async function postSubscription(sub){
 if(p.morning?.enabled&&sig(legs)!==p.morning.route)
  throw Error('見守る経路を開くか、通知条件を保存し直してください。');
 const res=await fetch('./api/subscribe',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({
  subscription:sub.toJSON(),
  legs:legs.map(pushLeg),
  label:label(selected),
  options:{...p,walk:walkAt(selected.a)},
  alternate:p.morning?.enabled?(graph.search(selected.a,selected.b,'').find(x=>x.length<=4&&sig(x)!==sig(legs))||[])
    .map(pushLeg):[]
 })});
 if(!res.ok)throw Error((await res.json().catch(()=>({}))).error||'登録に失敗しました。');
}
async function syncPush(){
 if(native)return;
 try{
  const sub=await currentSubscription();
  if(sub&&legs.length&&selected&&(!p.morning?.enabled||p.morning.route===sig(legs)))await postSubscription(sub);
  refreshPushUI(sub);
 }catch{$('pushState').textContent='通知の設定を同期できませんでした。'}
}
async function refreshPushUI(sub){
 if(!pushSupported()){
  $('push').disabled=true;
  $('pushState').textContent='このブラウザはプッシュ通知に対応していません。ホーム画面に追加してから開くと使える場合があります。';
  return;
 }
 sub=sub===undefined?await currentSubscription().catch(()=>null):sub;
 $('push').textContent=sub?'遅延通知を停止する':'画面を閉じても遅延通知を受け取る';
 $('pushTest').hidden=!sub;
 if(p.morning?.enabled){
  $('push').textContent=sub?'朝の見守りを停止':'朝の見守りを開始';
  $('pushState').textContent=[p.morning.label,dayLabel(p.days),p.morning.wake+'から',p.morning.leave+'出発',p.morning.deadline?p.morning.deadline+'着希望':''].filter(Boolean).join('　');
  return;
 }
 $('pushState').textContent=sub
  ?(selected?label(selected):'保存した経路')+' の遅延通知が有効です。'+dayLabel(p.days)+' '+p.start+'〜'+p.end+' 発の便を、30分前から確認します。'
  :'有効化すると、画面を閉じていても指定時間帯の遅れを通知します。';
}
$('push').onclick=async()=>{
 try{
  const existing=await currentSubscription();
  if(existing){
   await fetch('./api/subscribe',{method:'DELETE',headers:{'Content-Type':'application/json'},body:JSON.stringify({endpoint:existing.endpoint})});
   await existing.unsubscribe();
   $('feedback').textContent='遅延通知を停止しました。';
  }else{
   if(!legs.length)throw Error('先に経路を検索してください。');
   if(await Notification.requestPermission()!=='granted')throw Error('通知が許可されませんでした。ブラウザのサイト設定で通知を許可してください。');
   const reg=await navigator.serviceWorker.register('./sw.js');
   await navigator.serviceWorker.ready;
   const sub=await reg.pushManager.subscribe({userVisibleOnly:true,applicationServerKey:b64uToBytes(VAPID_PUBLIC_KEY)});
   try{await postSubscription(sub)}catch(e){await sub.unsubscribe().catch(()=>{});throw e}
   $('feedback').textContent='遅延通知を有効化しました。テスト通知で確認できます。';
  }
 }catch(e){
  $('feedback').textContent=e.message||'通知を有効化できませんでした。';
 }
 refreshPushUI();
};
$('pushTest').onclick=async()=>{
 try{
  const sub=await currentSubscription();
  if(!sub)throw Error('先に通知を有効化してください。');
  const res=await fetch('./api/test-push',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({endpoint:sub.endpoint,delaySeconds:30})});
  const body=await res.json().catch(()=>({}));
  $('feedback').textContent=res.ok&&body.ok?'30秒後にテスト通知を送ります。画面を閉じて待ってください。':'テスト通知を送れませんでした（'+(body.error||body.status||res.status)+'）。';
 }catch(e){
  $('feedback').textContent=e.message||'テスト通知を送れませんでした。';
 }
};
if(!native)refreshPushUI();

// ---- PWA install prompt ----
let installPrompt=null;
window.addEventListener('beforeinstallprompt',e=>{
 e.preventDefault();
 installPrompt=e;
 $('install').hidden=false;
});
$('install').onclick=async()=>{
 if(!installPrompt)return;
 installPrompt.prompt();
 await installPrompt.userChoice.catch(()=>{});
 installPrompt=null;
 $('install').hidden=true;
};
window.addEventListener('appinstalled',()=>{$('install').hidden=true});

function timePair(old,next,approx=false){
 const node=el('span','','pairDigits');
 if(approx)node.append(el('small','≈ '));
 if(old!=null&&old!==next){
  node.append(el('small',hm(old)+' → '));node.classList.add('changed');
 }
 node.append(el('time',hm(next)));return node;
}
function markTab(station){
 for(const id of ['byStation','byRoute']){
  const active=(id==='byStation')===station;
  if(active)$(id).setAttribute('aria-current','page');
  else $(id).removeAttribute('aria-current');
  $(id).setAttribute('aria-pressed',String(active));
 }
}
// Both forms share the first page. Moving between them should never reset an input.
for(const id of ['stationForm','search']){
 $(id).addEventListener('focusin',()=>{
  if(document.body.classList.contains('searching'))markTab(id==='stationForm');
 });
}
function tabs(ready=true){
 document.body.classList.toggle('searching',!ready);
 document.body.classList.toggle('itinerary',ready&&!stationMode);
 $('newQuery').hidden=!ready;
 $('journeyTools').after($('newQuery'));
 $('fromBoard').hidden=!ready||!stationMode;
 $('routeEdit').hidden=stationMode||!ready;
 if(!stationMode&&ready){
  document.querySelector('header .tools').before($('pin'));
  $('trip').after($('arrivalHero'));
  $('journeyTools').after($('decision'),$('insight'));
 }
 $('decision').hidden=true;
 markTab(stationMode);
 $('stationHead').hidden=$('chronological').hidden=!stationMode;
 if(stationMode||!ready)$('pin').hidden=true;
 const viewing=stationMode&&ready;
 document.body.classList.toggle('atBoard',viewing);
 $('stationHeading').hidden=$('stationMore').hidden=!viewing;
 if(viewing){document.querySelector('header .tools').before($('stationHeading'));$('legs').before($('insight'))}
 else $('stationHead').prepend($('stationHeading'));
 $('folded').hidden=true;
 $('locate').hidden=!stationMode||ready;
 $('stationTitle').setAttribute('aria-expanded','false');
 $('localList').replaceChildren();locationToken++;
 $('locateNow').disabled=false;
 document.querySelector('.summary').hidden=stationMode||!ready;
 document.querySelector('.display').hidden=$('wide').hidden=!ready;
 $('quickSearch').hidden=true;
 if(!ready&&document.body.classList.contains('wide'))fullscreen(false);
 $('legs').classList.toggle('stationList',stationMode);
 $('insight').hidden=true;$('arrivalHero').hidden=true;$('journeyTools').hidden=$('timeHint').hidden=$('reviewRide').hidden=$('quality').hidden=true;
 $('stationForm').hidden=true;
 $('ridePanel').hidden=true;document.body.classList.remove('tripFocus');rideStamp='';
 save('view',stationMode?'station':'route');
}
function leaveStation(ready=true){
 clearRevert();
 stationMode=false;stationSeq++;stationAbort?.abort();clearTimeout(stationTick);clearTimeout(stationExpiry);
 tabs(ready);controls();
}
function toggleFav(key){
 stationFav=stationFav.includes(key)?stationFav.filter(k=>k!==key):[key,...stationFav];
 save('stations',stationFav);star();
}
function star(){
 const on=stationFav.includes(stationKey);
 $('stationStar').replaceChildren($('pin').querySelector('svg').cloneNode(true));
 $('stationStar').setAttribute('aria-pressed',on);
 $('stationStar').setAttribute('aria-label',on?'駅をお気に入りから外す':'駅を保存');
}
$('stationStar').onclick=()=>toggleFav(stationKey);
let locationToken=0,showFolded=false;
function stationSearch(open){
 $('stationForm').hidden=$('locate').hidden=!open;
 $('stationTitle').setAttribute('aria-expanded',open);
 if(open){
  stationBox.input.value='';stationBox.close();quickSearch();window.scrollTo(0,0);
 }else{
  stationBox.close();$('quickSearch').hidden=true;locationToken++;
  $('localList').replaceChildren();$('locateNow').disabled=false;
 }
}
$('stationTitle').onclick=()=>stationSearch($('stationForm').hidden);
$('locateNow').onclick=async()=>{
 const tag=++locationToken,out=$('localList');
 $('locateNow').disabled=true;
 out.textContent='現在地を確認中…';
 try{
  const {coords}=await new Promise((ok,bad)=>navigator.geolocation.getCurrentPosition(ok,bad,{timeout:12000,maximumAge:60000,enableHighAccuracy:false}));
  if(tag!==locationToken)return;
  const {default:points}=await import('./station-points.js');
  if(tag!==locationToken)return;
  const hits=closest(graph,points,coords.latitude,coords.longitude);
  out.textContent=hits.length?'近くの駅・直線距離':'10km以内に対応駅が見つかりません。';
  for(const {key,metres} of hits){
   const r=btn(name(key)+'駅',()=>enterStation(key));
   r.append(el('small','約'+(metres>=1000?(metres/1000).toFixed(1)+'km':Math.max(10,Math.round(metres/10)*10)+'m')+'　›'));
   out.append(r);
  }
 }catch(e){
  if(tag===locationToken)out.textContent=e?.code===1?'位置情報はオフです。駅名でも検索できます。':'現在地を確認できません。駅名で検索してください。';
 }finally{if(tag===locationToken)$('locateNow').disabled=false}
};
$('folded').onclick=()=>{showFolded=!showFolded;drawStation()};
$('stationMore').onclick=()=>{
 const m=menu(name(stationKey)+'駅');
 const add=(text,fn)=>m.append(btn(text,()=>{$('stationMenu').close();fn()},'stationAction'));
 add('行き先を追加',()=>$('addDest').click());
 add('方面の固定・並べ替え',()=>$('boardTools').click());
 add(chron?'路線別に戻す':'発車順で見る',()=>$('chronological').click());
 add('運行状況',()=>{
  const host=menu('運行状況');
  for(const b of boards){
   const d=b.data;
   const late=!d?.stale&&d?.rows?.filter(t=>t.until>Date.now()&&Number.isInteger(t.delay));
   const status=d?.message&&!d.stale&&Date.now()-d.ts<120000?d.message:late?.length?'確認した便の遅れ　最大'+Math.max(...late.map(t=>t.delay))+'分':'遅れ未確認';
   host.append(btn(b.line.name+'　'+b.direction,()=>{$('stationMenu').close();stationAnalysis(b)},'stationAction'),el('p',status));
  }
 });
 add('全画面表示',()=>$('wide').click());
 add('ウィジェット',()=>$('widgets').click());
 add('設定',()=>$('preferences').click());
 if(!$('install').hidden)add('アプリを追加',()=>$('install').click());
};
$('stationForm').onsubmit=e=>{
 e.preventDefault();const k=stationBox.resolve();
 if(k)enterStation(k);else stationBox.input.focus();
};
function quickSearch(){
 const host=$('quickSearch'),seen=new Set();
 host.replaceChildren();
 const unified=document.body.classList.contains('searching');
 const groups=[['お気に入り',unified?[...stationFav.map(station=>({station})),...bookmarks]:stationMode?stationFav.map(station=>({station})):bookmarks],
  ['最近の検索',savedSearches().recent]];
 for(const [title,items] of groups){
  const buttons=[];
  for(const q of items){
   if(!unified&&stationMode!==!!q.station)continue;
   if(q.station?!graph.stations.has(q.station):!jrRoute(q))continue;
   const key=q.station||q.id||label(q);
   if(seen.has(key))continue;
   seen.add(key);
   const button=btn(q.station?name(q.station)+'駅':label(q),()=>q.station?enterStation(q.station):lookup(q));
   button.append(el('span','›'));
   buttons.push(button);
   if(buttons.length===(unified?2:5))break;
  }
  if(buttons.length)host.append(el('h3',title),...buttons);
 }
 host.hidden=!host.childElementCount;
}
function openSearch(station,from=''){
 epoch++;cancelRefresh?.abort();clearTimeout(expiryTimer);busy=false;stop();
 legs=[];selected=null;activeRows=[];shown=[];trainChoices=[];
 $('legs').replaceChildren();$('chooser').replaceChildren();$('choices').hidden=true;
 $('pin').hidden=true;
 fail('');
 stationKey='';boards=[];stationBox.input.value='';
 if(station){stationMode=true;tabs(false)}else leaveStation(false);
 $('stationHead').hidden=$('stationForm').hidden=$('locate').hidden=false;
 fill({a:from,b:''});editRoute(true);
 window.scrollTo(0,0);
 quickSearch();syncRide();
}
$('byStation').onclick=()=>{
 if(!graph)return;
 if(document.body.classList.contains('searching')){
  stationBox.input.focus();return;
 }
 if(stationMode){
  if(stationKey)$('stationTitle').click();
  else stationBox.input.focus();
  return;
 }
 const key=selected?.a||savedSearches().station;
 if(graph.stations.has(key))enterStation(key);
 else openSearch(true);
};
$('byRoute').onclick=()=>{
 if(!graph)return;
 if(document.body.classList.contains('searching')){
  (aBox.resolve()?bBox:aBox).input.focus();return;
 }
 if(!stationMode){
  if(selected)editRoute($('editor').hidden);
  else (aBox.resolve()?bBox:aBox).input.focus();
  return;
 }
 const old=savedSearches().last;
 if(jrRoute(old)&&old.a===stationKey)return lookup(old);
 openSearch(false,stationKey);
 (stationKey?bBox:aBox).input.focus();
};
$('chronological').onclick=()=>{chron=!chron;save('chron',chron);drawStation()};
function enterStation(key){
 clearRevert();
 if(!graph.stations.has(key))return;
 fail('');
 cancelRefresh?.abort();epoch++;busy=false;stop();clearTimeout(autoTimer);clearTimeout(expiryTimer);
 showFolded=false;delete $('legs').dataset.limit;stationMode=true;stationKey=key;remember({station:key});save('station',key);save('stationPicked',true);
 chron=read('chron',false);prefs=read('prefs-'+key,{});
 stationBox.close();stationBox.input.value=name(key);editRoute(false);tabs();star();
 $('stationTitle').textContent=name(key)+'駅';
 $('bell').classList.remove('active');
 boards=atStation(graph,key);
 boards.sort(sortBoards);
 window.scrollTo(0,0);
 $('legs').classList.remove('many');$('refresh').disabled=false;syncRide();refreshStation();
}
function setPref(b,what){
 const item=prefs[b.id]??={};
 item[what]=!item[what];
 if(what==='pin'&&item.pin){item.hide=false;item.order=Math.min(0,...boards.map(x=>prefs[x.id]?.order??0))-1}
 if(what==='hide'&&item.hide)item.pin=false;
 save('prefs-'+stationKey,prefs);
 boards.sort(sortBoards);
 drawStation();
}
function menu(title){
 $('menuTitle').textContent=title;
 const body=$('menuBody');body.replaceChildren();
 $('stationMenu').showModal();return body;
}
$('boardTools').onclick=()=>{
 const body=menu('方面の表示設定');body.append(el('p','右のつまみで並べ替えます。固定した方面は上にまとまります。'));
 for(const b of boards){
  const r=el('div','','prefRow'),display=btn('',()=>{setPref(b,'hide');$('boardTools').click()}),pin=btn('',()=>{setPref(b,'pin');$('boardTools').click()});
  function text(){
   pin.textContent=prefs[b.id]?.pin?'固定中':'固定';
   display.textContent=prefs[b.id]?.hide?'非表示':'表示中';
   display.setAttribute('aria-pressed',!prefs[b.id]?.hide);pin.setAttribute('aria-pressed',!!prefs[b.id]?.pin);
  }
  const n=el('div');n.append(chip(b.line),el('small',b.direction));
  r.append(n,pin,display);reorder(r,boards,b,()=>{boards.forEach((x,i)=>(prefs[x.id]??={}).order=i);save('prefs-'+stationKey,prefs);drawStation()});body.append(r);text();
 }
};
function stationAnalysis(b){
 const now=Date.now();
 const train=connections([b.data],[],now).stages[0].rows.find(t=>t.depart>=service(now).minute+walking());
 showInsight([{line:b.line,from:b.from,dir:b.dir,label:b.direction,data:b.data,train}],now,true);
}
function boardMenu(b){
 const body=menu(b.line.name+'　'+b.direction);
 const action=(title,f)=>body.append(btn(title,()=>{$('stationMenu').close();f()},'outline'));
 if(native)for(const [a,title] of [['alert','この方面の通知を作成'],['widget','ウィジェットに追加']]){
  action(title,()=>{
   window.trainBoardSelection=()=>({line:b.line,from:b.from,dir:b.dir});
   location.href='/android-board-'+a;
  });
 }else action('Android 版の通知・ウィジェット',()=>$('widgetHelp').showModal());
 action('遅れの推移・走行位置',()=>stationAnalysis(b));
 action(prefs[b.id]?.hide?'表示に戻す':'この方面をたたむ',()=>setPref(b,'hide'));
 action('表示を編集',()=>$('boardTools').click());
}
async function refreshStation(){
 if(!stationKey)return;
 stationAbort?.abort();clearTimeout(stationTick);clearTimeout(stationExpiry);
 const token=++stationSeq,abort=stationAbort=new AbortController();
 const queue=boards.slice(),timer=setTimeout(()=>abort.abort(),45000);
 $('refresh').setAttribute('aria-busy','true');drawStation(boards.some(b=>b.data));
 async function worker(){
  while(queue.length&&token===stationSeq){
   const b=queue.shift();
   const cacheKey=b.id+'/'+b.from;
   try{const data=await loadBoard(b,abort.signal);if(data.unavailable==='table')throw Error();b.data=rememberBoard(cacheKey,data)}catch{b.data=previousBoard(cacheKey)||{error:true}}
   if(token===stationSeq)drawStation(true);
  }
 }
 await Promise.all(Array.from({length:4},worker));clearTimeout(timer);
 if(token!==stationSeq)return;
 $('refresh').setAttribute('aria-busy','false');
 if(!document.hidden)stationTick=setTimeout(refreshStation,60000);
}
function drawStation(automatic=false){
 if(automatic&&postpone())return;
 syncRide();
 if(!stationMode||!stationKey)return;
 clearTimeout(stationExpiry);
 const list=$('legs'),now=Date.now(),all=[],empty=[],hidden=boards.filter(b=>prefs[b.id]?.hide);
 const seen=boards.filter(b=>!prefs[b.id]?.hide).concat(showFolded?hidden:[]);
 $('folded').hidden=!hidden.length;
 $('folded').textContent=showFolded?'ほかの方面を閉じる':'ほかの方面を表示（'+hidden.length+'）';
 $('folded').setAttribute('aria-expanded',showFolded);
 let next=60000-now%60000;
 $('chronological').setAttribute('aria-pressed',chron);
 $('chronological').textContent=chron?'路線別':'発車順';
 $('refresh').classList.toggle('warning',seen.some(b=>b.data?.error||b.data?.unavailable));
 const visibleRows=[];
 const stamps=seen.map(b=>b.data?.ts).filter(Number.isFinite);
 $('clock').textContent=stamps.length?jst(Math.min(...stamps)).hm+' 更新':'';
 const nodes=[];
 function panel(b,rows,combined=false){
  const data=b.data,section=departureSign(el('section','','lineBoard stationBoard'),b.line);
  section.dataset.code=b.line.code;
  const cap=el('div','','boardTitle');
  const head=btn('',()=>openNearby(0,b,show[0]),'bandButton');
  head.setAttribute('aria-label',b.line.name+' '+b.direction+'の前後の便');
  head.setAttribute('aria-haspopup','dialog');
  head.append(chip(b.line),el('span',b.direction,'toward'),el('span','','scheduleArrow'));
  cap.append(head);section.append(cap);
  if(!combined&&!rows.some(t=>t.id===b.choice))b.choice=null;
  const show=boardRows(rows,b.choice,mode==='approach',combined);
  const alert=boardAlert(data,show,now);
  if(alert){
   const urgent=btn(alert.title+'　'+alert.text+'　›',()=>{
    const body=menu(b.line.name+'　'+alert.title);
    body.append(el('p',alert.text),btn('別の経路を探す',()=>{$('stationMenu').close();$('addDest').click()},'primary'));
   },'railWarning');
   urgent.title=alert.text;
   section.append(urgent);
  }
  visibleRows.push(...show);
  section.classList.toggle('hasDelay',show.some(t=>t.depart!==t.time));
  if(!rows.length){
   const reason=!data?'確認中…':data.error||data.unavailable==='table'?'時刻表を取得できません':!data.count?.table?'本日の時刻表なし':'本日の発車候補なし';
   section.append(el('div',reason,'empty'));
  }
  for(const [index,t] of show.entries()){
   const row=stationRow(t,b);
   if(mode==='approach'&&Number.isInteger(t.delay)&&t.until>now){
    const left=t.depart-service(now).minute;
    const timing=row.querySelector('.timing');
    row.classList.remove('retimed');
    timing.className='timing approaching';
    timing.replaceChildren(...(left<=0?[el('strong','まもなく')]:[el('small','約'),el('time',left),el('small','分後')]));
    row.querySelector('.remaining')?.remove();
   }
   section.append(row);
   if(!index&&mode==='approach')section.append(showPosition(t,0,b));
  }
  return section;
 }
 for(const b of seen){
  const {stages,nextExpiry}=connections([b.data],[],now);
  next=Math.min(next,nextExpiry-now);
  const rows=stages[0].rows.filter(t=>b.choice||t.depart>=service(now).minute+walking());
  if(!chron)nodes.push(panel(b,rows));
  else if(!rows.length)empty.push(panel(b,[]));
  else rows.forEach(t=>all.push({b,t}));
 }
 if(chron){
  all.sort((a,b)=>a.t.depart-b.t.depart);
  const limit=list.dataset.limit?+list.dataset.limit:12;
  for(const {b,t} of all.slice(0,limit))nodes.push(panel(b,[t],true));
  if(all.length>limit)nodes.push(btn('次の15本',()=>{list.dataset.limit=limit+15;drawStation()},'outline'));
  nodes.push(...empty);
 }
 if(!seen.length)nodes.push(el('p','表示設定から方面を選択してください。','empty'));

 quality(seen.map(b=>b.data),visibleRows);
 showInsight(seen.map(b=>({line:b.line,from:b.from,dir:b.dir,label:b.direction,data:b.data,
  train:connections([b.data],[],now).stages[0].rows.find(t=>t.depart>=service(now).minute+walking())})),now);
 $('insight').hidden=true;
 list.replaceChildren(...nodes);fitBoard();
 stationExpiry=setTimeout(()=>drawStation(true),Math.max(100,next+50));
}
let detailToken=0;
async function detailsFor(b,t,route){
 const token=++detailToken,box=$('trainBody'),line=b.line;
 const header=el('div','','detailHeader');
 header.append(chip(line),el('b',t.kind+'　'+(t.end||'行先不明')+(t.end&&!t.end.endsWith('行')?'行':'')));
 const source=el('p',t.loc||'位置未確認'),view=el('div','停車駅を確認しています…','stops');
 box.replaceChildren(header,source);
 if(native&&!t.stationEstimate&&t.depart<=service(Date.now()).minute)box.append(btn('この電車に乗った',()=>{
  $('trainDetail').close();pickRide(route?.index??0,t,route?null:b);
 },'primary'));
 if(route?.choose)box.append(btn(route.fixed?'この便の固定を解除':'この便を固定',()=>{
  $('trainDetail').close();route.choose();
 },'outline'));
 if(route?.info?.childElementCount>1){
  route.info.open=!route.choose;
  box.append(route.info);
 }
 box.append(view);
 $('trainDetail').showModal();
 const openAt=Date.now();
 let stops=[];
 try{
  if(t.number){
   const r=await fetch('./api/train?'+new URLSearchParams({line:line.id,from:b.from,time:t.time,number:t.number,full:1,date:service(openAt).ymd}),{signal:AbortSignal.timeout(12000)});
   if(r.ok)stops=(await r.json()).stops;
  }
 }catch{}
 if(token!==detailToken)return;
 const incomplete=!stops?.length;
 if(incomplete){
  stops=[{name:line.stops[b.from][1],dep:t.time,platform:t.platform}];
  if(t.arrival!=null&&b.to!=null)stops.push({name:line.stops[b.to][1],arr:t.arrival,platform:t.destinationPlatform});
 }
 const boarding=stops.findIndex(s=>s.name===line.stops[b.from][1]&&s.dep===t.time);
 const goal=route&&b.to!=null?stops.findIndex((s,i)=>i>boarding&&s.name===line.stops[b.to][1]):-1;
 const show=()=>{
  const live=t.until>Date.now()&&t.at;
  const delay=live&&Number.isInteger(t.delay)?t.delay:0;
  view.replaceChildren();
  source.textContent=t.stationEstimate?'到着は駅時刻表からの推定です。':live?t.loc||'位置未確認':'位置未確認';
  const loc=source.textContent.split(' → ')[0].replace(/付近$/,'');
  const idx=stops.findIndex(s=>s.name===loc);
  const moving=source.textContent.includes(' → ');
  const history=read('lag-'+line.id+'-'+service(openAt).ymd+'-'+t.number,[]);
  if(t.number&&live&&Number.isInteger(t.delay)){
   if(history.at(-1)!==delay){history.push(delay);save('lag-'+line.id+'-'+service(openAt).ymd+'-'+t.number,history.slice(-4))}
   source.textContent+='　'+(history.length>1?history.slice(-3).map(v=>v+'分').join(' → '):delay?delay+'分遅れ':'定刻');
  }
  for(const [i,s] of stops.entries()){
   const a=i!==boarding&&s.arr>=0,time=a?s.arr:s.dep;
   if(!(time>=0))continue;
   const r=el('div','','stopDetail'+(idx===i?' present':''));
   if(idx>=0&&(i<idx||moving&&i===idx))r.classList.add('past');
   if(i===goal||i===boarding)r.classList.add('myStop');
   const tag=i===boarding?'乗車　':i===goal?(b.b===selected?.b?'降車　':'乗換　'):'';
   r.append(el('strong',tag+s.name+(s.platform?'　'+s.platform+'番線':'')),timePair(time,time+(r.classList.contains('past')?0:delay),i>0&&(!a||incomplete&&!!(t.approx||t.departureProxy))),el('small',a?'着':'発'));
   view.append(r);
   if(idx===i&&moving)view.append(el('div','▼　'+source.textContent.split('　')[0],'between'));
  }
  if(incomplete)view.append(el('p','停車駅一覧を取得できないため、確認できた駅のみ表示しています。'));
  if(delay)view.append(el('p','現在の遅れを各駅の時刻に反映しています。'));
 };
 show();
 if(t.until>Date.now())setTimeout(()=>{if(token===detailToken)show()},t.until-Date.now()+30);
}
// Route search and display preferences.
function deleteTime(q){delete q.when;delete q.at;delete q.keepTime}
function cleanQuery(q){const copy={...q};deleteTime(copy);return copy}
function setWhen(q){
 $('when').value=q.when||'now';
 $('atTime').value=q.at||jst(Date.now()).hm;
 $('when').onchange();
}
$('when').onchange=()=>{
 const enabled=['arrive','depart'].includes($('when').value);
 $('atTime').hidden=!enabled;$('atTime').required=enabled;
};
$('reviewRide').onclick=()=>openNearby(0,null,null,true);
$('timeHint').onclick=()=>lookup(cleanQuery(selected));
function queryMinute(){
 const [h,m]=(selected?.at||'00:00').split(':').map(Number);
 return (h<3?h+24:h)*60+m;
}
function pickRide(leg,train,board=null,direct=!!train){
 if(train?.stationEstimate){$('feedback').textContent='推定の便は乗車記録に使えません。';return}
 const clock=train?.depart??(selected?.at?queryMinute():service(Date.now()).minute);
 window.trainPickData=()=>({leg,train,clock,direct,day:Math.floor((Date.now()+6*3600000)/86400000),board:board?{line:board.line,from:board.from,dir:board.dir}:null,route:board?null:window.trainNotificationRoutes()});
 location.href='/android-pick';
}
let revertTimer;
function clearRevert(){clearTimeout(revertTimer);$('revert').hidden=true}
function undoChoice(fn){
 clearRevert();
 const box=$('revert');box.hidden=false;
 box.querySelector('span').textContent='便を変更しました';
 box.querySelector('button').onclick=()=>{clearRevert();fn()};
 revertTimer=setTimeout(clearRevert,8500);
}
function openNearby(i,b=null,initial=null,pastOnly=false){
 const now=Date.now(),leg=legs[i],feed=b?b.data:activeRows[i],line=b?.line||getLine(leg);
 const after=!b&&!webTrip&&i>0&&shown[i-1]?.arrive!=null?shown[i-1].arrive+p.transfer:null;
 const rows=nearby(feed,now,b?initial:shown[i],after).filter(t=>!pastOnly||t.past);
 const reviewing=pastOnly||(!b&&!webTrip&&!liveRide?.aboard&&(!!selected?.when||rows.some(t=>t.past&&t.stationEstimate)));
 if(reviewing)for(const t of rows)if(t.past){
  t.review=true;
  if(after!=null&&t.depart<after)t.blocked=true;
 }
 const rank=!pastOnly&&!b&&i===0&&!feed?.rows?.some(t=>t.stationEstimate)?new Map(fastest(activeRows,now,p.transfer).map(x=>[x.t.id,x])):null;
 function choose(t,path){
  if(t.review||t.stationEstimate&&t.past&&!b){
   const previous=trainChoices.slice(),query={...selected};
   selected.when='depart';
   selected.at=hm(i?shown[0].depart:t.depart);
   setWhen(selected);
   rowAnchors.length=i;
   trainChoices=[...shown.slice(0,i),t];
   draw();notify(false);
   undoChoice(()=>{trainChoices=previous;selected=query;setWhen(selected);draw();notify(false)});
   return;
  }
  if(!native&&!b&&webTrip&&webTrip.q.id===selected?.id){
   if(t.depart<=service(Date.now()).minute+1)return webBoard(i,t);
   if(i===webTrip.i+1){
    webTrip.link=t;webTrip.fixed=t.id;webTrip.skip=webTrip.skip.filter(id=>id!==t.id);
    storeTrip();syncRide();return;
   }
   $('feedback').textContent='乗車した便を選んでください。';return;
  }
  if(t.past){
   if(native)return pickRide(i,t,b);
   if(!b)return webBoard(i,t);
   return detailsFor(b||{...leg,line},t,b?null:{index:i});
  }
  if(b){
   const old=b.choice,wasChron=chron;
   b.choice=t.id;chron=false;drawStation();
   undoChoice(()=>{b.choice=old;chron=wasChron;drawStation()});
  }else{
   const prev=trainChoices.slice(),query={...selected};
   trainChoices=path?path.slice():[...shown.slice(0,i),t];
   if(selected.when&&!trainChoices.slice(0,i).some(x=>x?.past)){deleteTime(selected);setWhen(selected)}
   draw();notify(false);
   undoChoice(()=>{trainChoices=prev;selected=query;setWhen(selected);draw();notify(false)});
  }
 }
 const extras=$('nbExtras');
 extras.replaceChildren();extras.hidden=!b;
 if(b){
  const on=prefs[b.id]?.pin;
  extras.append(btn(on?'固定を解除':'上に固定',()=>{$('nearby').close();setPref(b,'pin');if(!on)window.scrollTo(0,0)}),
   btn('通知・表示設定',()=>{$('nearby').close();boardMenu(b)}));
 }
 sheet({title:name(b?stationKey:leg.a)+'駅',subtitle:line.name+'　'+(b?b.direction:name(leg.b)+'方面'),rows,clock:service(now).minute,rank,web:!native&&!!b,
  choose,pastOnly,manual:native&&!pastOnly?()=>pickRide(i,null,b):null,refresh:()=>openNearby(i,b,initial,pastOnly)});
}
window.trainLivePicker=data=>{
 $('nbExtras').hidden=true;
 const send=index=>{location.href='/android-live-choice?session='+data.session+'&index='+index};
 sheet({...data,choose:t=>send(t.index),manual:()=>send(-1),refresh:()=>{location.href='/android-choose'}});
 return true;
};
function timed(data,now){
 if(walking()&&(!trainChoices[0]||data!==activeRows)&&data[0]?.rows)
  return [{...data[0],since:service(now).minute+walking()},...data.slice(1)];
 const [h,m]=(selected?.at||'00:00').split(':').map(Number);
 return searchBoards(data,now,p.transfer,selected?.when||'now',(h<3?h+24:h)*60+m);
}
function remember(q){
 const key=x=>x.station||x.id;
 save('recent',[{...cleanQuery(q),picked:true},...read('recent',[]).filter(x=>key(x)!==key(q))].slice(0,10));
}
function sortBoards(a,b){
 return Number(!!prefs[b.id]?.pin)-Number(!!prefs[a.id]?.pin)||(prefs[a.id]?.order??999)-(prefs[b.id]?.order??999);
}
function reorder(row,items,item,commit){
 const handle=btn('☰',()=>{},'grip');
 handle.setAttribute('aria-label','長押しして並べ替え');
 function move(delta){
  const dest=delta>0?row.nextElementSibling:row.previousElementSibling;
  if(!dest?.classList.contains(row.classList[0]))return;
  const from=items.indexOf(item),to=from+delta;
  if(items===boards&&!!prefs[item.id]?.pin!==!!prefs[items[to]?.id]?.pin)return;
  if(from<0||to<0||to>=items.length)return;
  items.splice(to,0,...items.splice(from,1));
  if(delta>0)dest.after(row);else dest.before(row);
  commit();
 }
 handle.onpointerdown=e=>{handle.setPointerCapture(e.pointerId);row.classList.add('dragging')};
 handle.onpointermove=e=>{
  if(!handle.hasPointerCapture(e.pointerId))return;
  const r=row.getBoundingClientRect();
  if(e.clientY>r.bottom)move(1);
  if(e.clientY<r.top)move(-1);
  const doc=row.closest('dialog');
  if(doc&&e.clientY>innerHeight-90)doc.scrollTop+=12;
  else if(doc&&e.clientY<80)doc.scrollTop-=12;
 };
 handle.onlostpointercapture=()=>row.classList.remove('dragging');
 handle.onkeydown=e=>{if(e.key==='ArrowDown'||e.key==='ArrowUp'){e.preventDefault();move(e.key==='ArrowDown'?1:-1);handle.focus()}};
 row.append(handle);
}
const cachePrefix='rail-v1-cache:';
function rememberBoard(key,b){
 if(!b?.rows||!b.ts)return b;
 try{
  const saved=read('cache:'+key,null);
  if(saved?.ts>b.ts)return b;
  b=withHistory(b,saved);
  const keys=Object.keys(localStorage).filter(k=>k.startsWith(cachePrefix)&&k!==cachePrefix+key);
  if(keys.length>=20)localStorage.removeItem(keys[0]);
  const snapshot={...b,stationEstimates:undefined,rows:b.rows.slice(0,180),positions:[],message:''};
  localStorage.setItem(cachePrefix+key,JSON.stringify(snapshot));
 }catch{}
 return b;
}
function previousBoard(key){
 const b=read('cache:'+key,null),now=Date.now();
 if(!b||now-b.ts>900000||now<b.ts||service(now).ymd!==service(b.ts).ymd)return;
 const strip=t=>({...t,delay:null,loc:'',until:0,at:null});
 return {...b,stale:true,rows:b.rows.map(strip),inTransit:[],past:b.past?.map(strip)};
}
function quality(parts,rows){
 const bad=parts.some(b=>b?.error||b?.stale||b?.unavailable);
 const partial=parts.some(b=>b?.legacy);
 const live=rows.filter(t=>t.until>Date.now()&&t.at&&Number.isInteger(t.delay)).length;
 const info=bad?['更新できない路線があります。前回のデータは最長15分間、遅れを除いて表示します。','bad']:
 partial?['区間データで表示しています。通過列車など、一部の便が含まれない場合があります。','partial']:
 parts.some(b=>!b)?['運行情報を確認しています。','partial']:
 !live?['時刻表のみ。遅れは未確認です。','unknown']:
 live<rows.length?['一部の列車のみ遅れを確認できました。','partial']:['表示中の直近の列車は最新の運行情報を取得済みです。','live'];
 const button=$('quality'),[message,state]=info;
 button.hidden=!parts.some(Boolean);
 button.className='quality '+state;
 button.textContent=state==='bad'?'!':'';
 button.setAttribute('aria-label',message);
 button.onclick=()=>menu('データの状態').append(el('p',message));
}
$('clock').before($('quality'));
function routineSlot(r,now){
 const morning=r.start||'03:00',evening=r.time||'17:00';
 return now.hm>=morning&&now.hm<evening?'am':'pm';
}
function applyRoutine(){
 if(!graph||liveRide)return false;
 const r=read('routine',{}),slot=routineSlot(r,jst(Date.now()));
 const key=r[slot]??r.am;
 if(typeof key!=='string'||!key)return false;
 if(key.startsWith('route:')){
  const q=bookmarks.find(v=>v.id===key.slice(6));
  if(!jrRoute(q)||!graph.search(q.a,q.b,q.via).length)return false;
  lookup(cleanQuery(q));return true;
 }
 if(graph.stations.has(key)){enterStation(key);return true}
 return false;
}
$('routine').onclick=()=>{
 const root=menu('朝・夕の自動切替'),r=read('routine',{});
 function choice(title,current){
  const label=el('label',title,'setting'),input=el('select');
  input.append(new Option('指定なし',''));
  for(const key of stationFav.filter(x=>graph.stations.has(x)))input.append(new Option(name(key)+'駅',key));
  for(const q of bookmarks.filter(jrRoute))input.append(new Option(labelText(q),'route:'+q.id));
  input.value=current||'';label.append(input);root.append(label);return input;
 }
 const labelText=q=>label(q)+(q.via?'（'+name(q.via)+'経由）':'');
 const time=(text,value)=>{
  const l=el('label',text,'setting'),input=el('input');input.type='time';input.value=value;
  l.append(input);root.append(l);return input;
 };
 const am=choice('朝',r.am),start=time('開始',r.start||'03:00');
 const pm=choice('夕方',r.pm),end=time('開始',r.time||'17:00');
 if(!stationFav.length&&!bookmarks.length)root.append(el('p','駅や経路をお気に入りに追加すると選べます。'));
 const error=el('p','','error');root.append(error);
 root.append(btn('保存',()=>{
  if(!start.value||!end.value||start.value>=end.value){error.textContent='夕方は朝より後の時刻にしてください。';return}
  save('routine',{am:am.value,pm:pm.value,start:start.value,time:end.value});$('stationMenu').close();lastAuto='';
 },'primary'));
};
function quickSearchIfEmpty(){if(!selected&&!stationKey)applyRoutine()}
let lastAuto='',pendingRoutine=false,lastTouch=-5000,redrawTimer=0;
function checkRoutine(){
 const r=read('routine',{}),stamp=routineSlot(r,jst(Date.now()));
 if(lastAuto&&stamp!==lastAuto)pendingRoutine=true;
 lastAuto=stamp;
 if(!pendingRoutine||document.hidden||!graph||liveRide||active||document.querySelector('dialog[open]')||!$('stationForm').hidden||!$('editor').hidden||performance.now()-lastTouch<2500)return;
 pendingRoutine=false;quickSearchIfEmpty();
}
checkRoutine();setInterval(checkRoutine,15000);
document.addEventListener('visibilitychange',checkRoutine);
function holdBoard(){
 lastTouch=performance.now();
}
function postpone(){
 if(!document.querySelector('dialog[open]')&&performance.now()-lastTouch>650)return false;
 clearTimeout(redrawTimer);
 redrawTimer=setTimeout(()=>{if(stationMode)drawStation(true);else if(legs.length)draw(true)},800);
 return true;
}
document.addEventListener('pointerdown',holdBoard,{passive:true});
window.addEventListener('scroll',holdBoard,{passive:true});
document.addEventListener('touchmove',holdBoard,{passive:true});
let gesture=null;
document.addEventListener('touchstart',e=>{
 gesture=e.touches.length===1&&!document.querySelector('dialog[open]')&&!e.target.closest('input,select,.railMap')?[e.touches[0].clientX,e.touches[0].clientY,scrollY]:null;
},{passive:true});
document.addEventListener('touchend',e=>{
 if(!gesture||!graph)return;
 const [x,y,scroll]=gesture;gesture=null;
 const dx=e.changedTouches[0].clientX-x,dy=e.changedTouches[0].clientY-y;
 if(scroll<2&&dy>94&&Math.abs(dx)<42&&!busy)$('refresh').click();
 if(!stationMode&&selected&&variants.length>1&&$('editor').hidden&&!liveRide&&Math.abs(dx)>75&&Math.abs(dy)<45){
  const index=variants.indexOf(legs);
  pick((index+(dx<0?1:-1)+variants.length)%variants.length);
 }
 if(stationMode&&Math.abs(dx)>75&&Math.abs(dy)<45&&stationFav.length){
  const i=stationFav.indexOf(stationKey);
  enterStation(stationFav[i<0?0:(i+(dx<0?1:-1)+stationFav.length)%stationFav.length]);
 }
},{passive:true});
const scheme=matchMedia('(prefers-color-scheme: light)');
$('appearance').value=read('theme','light');$('fontSize').value=read('scale','100');
function visual(){
 const theme=$('appearance').value,light=theme==='light'||theme==='system'&&scheme.matches;
 document.documentElement.dataset.theme=light?'light':'dark';
 document.querySelector('meta[name=theme-color]').content=light?'#ffffff':'#111923';
 document.documentElement.dataset.size=$('fontSize').value;
 document.documentElement.style.setProperty('--scale',Number($('fontSize').value)/100);
 fitBoard();
}
$('appearance').onchange=$('fontSize').onchange=()=>{
 save('theme',$('appearance').value);save('scale',$('fontSize').value);visual();
 if(native)location.href='/android-style?theme='+$('appearance').value+'&scale='+$('fontSize').value;
};
scheme.addEventListener('change',visual);visual();
const keysAllowed=/^rail-v1-(?:theme|scale|favorites|stations|routine|view|options|last|station|stationPicked|mode|chron|twoRides|clockMode|walk-.+|prefs-.+)$/;
window.trainExport=()=>Object.fromEntries(Object.keys(localStorage).filter(k=>keysAllowed.test(k)).map(k=>[k,localStorage.getItem(k)]));
window.trainRestore=data=>{
 const pairs=Object.entries(data);
 for(const [key,raw] of pairs){
  if(!keysAllowed.test(key)||typeof raw!=='string')throw Error();
  const value=JSON.parse(raw),k=key.slice(8);
  if(k==='stationPicked'&&typeof value!=='boolean'||k==='stations'&&(!Array.isArray(value)||value.some(x=>typeof x!=='string'))||
    k==='favorites'&&(!Array.isArray(value)||value.some(x=>!x||typeof x.id!=='string'))||
    k==='last'&&(!value||typeof value.id!=='string')||k==='options'&&!validate(value)||
    k==='routine'&&!value||k==='scale'&&!['90','100','115','130'].includes(value)||
    k==='theme'&&!['system','dark','light'].includes(value))throw Error();
 }
 const prior=window.trainExport();
 try{
  Object.keys(prior).forEach(k=>localStorage.removeItem(k));
  pairs.forEach(([k,v])=>localStorage.setItem(k,v));
 }catch(e){Object.entries(prior).forEach(([k,v])=>localStorage.setItem(k,v));throw e}
 return true;
};
$('backup').hidden=!native;
$('backup').onclick=()=>location.href='/android-backup';
$('travel').onclick=()=>{
 if(native){location.href=$('onTrip').hidden?'/android-ride':'/android-trip';return}
 if(shown[0]?.depart<=service(Date.now()).minute+1)return webBoard(0,shown[0]);
 if(shown[0]){trainChoices=shown.slice();draw();$('feedback').textContent=hm(shown[0].depart)+' 発を選択しました。'}
};
$('routeAlert').onclick=()=>{if(native)location.href='/android-plan';else openNotifications()};
$('onTrip').onclick=()=>{
 if(!native&&webTrip)return lookup(webTrip.q);
 if(liveRide?.aboard&&liveRide.legs?.length&&$('ridePanel').hidden){
  const path=liveRide.legs.map(x=>({line:x.id,from:x.from,to:x.to,a:graph.byId.get(x.id)?.keys[x.from],b:graph.byId.get(x.id)?.keys[x.to]}));
  if(path.every(l=>l.a&&l.b)){
   leaveStation();editRoute(false);selected={a:path[0].a,b:path.at(-1).b,via:''};fill(selected);
   variants=[path];pick(0);syncRide();window.scrollTo(0,0);return;
  }
 }
 location.href='/android-trip';
};
$('tripUndo').onclick=()=>location.href='/android-trip-action?action=undo';
// A browser trip is explicit and belongs to this tab. Keep the confirmed train
// even when the feed drops it, but never keep its stale delay or position.
let webTrip=null;
if(!native)try{
 const old=JSON.parse(sessionStorage.getItem('ta-trip'));
 if(old&&old.expires>Date.now()&&old.day===service(Date.now()).ymd)webTrip=old;
}catch{}
function storeTrip(){
 try{if(webTrip)sessionStorage.setItem('ta-trip',JSON.stringify(webTrip));else sessionStorage.removeItem('ta-trip')}catch{}
}
function webBoard(i,t){
 if(!t||!selected||stationMode)return;
 const now=Date.now(),day=service(now);
 if(t.cancelled||t.depart<day.minute-180||t.depart>day.minute+1)return;
 const before=webTrip;
 if(selected.when){deleteTime(selected);setWhen(selected)}
 webTrip={q:cleanQuery(selected),day:day.ymd,expires:now+10800000,i,t,skip:[],
  history:before?.q.id===selected.id?[...before.history,{i:before.i,t:before.t}].slice(-12):[]};
 storeTrip();syncRide();
}
function endWebTrip(){
 webTrip=null;storeTrip();trainChoices=[];syncRide();
 if(!stationMode&&legs.length)draw();
}
async function checkBranch(trip,current,board,actions){
 if(trip.stay||!current||legs.length!==1||!legs[0].line.startsWith('JR-East.'))return;
 const l=legs[0],alt=variants.find(v=>v.length===2&&v[0].line===l.line&&v[0].from===l.from&&
  (v[0].to-l.from)*(l.to-v[0].to)>0&&v[0].b===v[1].a&&v[1].line.startsWith('JR-East.'));
 if(!alt)return;
 const parts=await Promise.all(alt.map(async ({line,from,to})=>{
  const r=await fetch('./api/departures?'+new URLSearchParams({line,from,to}),{cache:'no-store',signal:AbortSignal.timeout(6000)});
  return r.ok?checkedBoard(await r.json()):null;
 }));
 if(!board.isConnected||trip!==webTrip||trip.stay)return;
 const offer=transferOffer(current,...parts,Date.now(),p.transfer,desired());
 if(!offer)return;
 const item=el('p',name(alt[0].b)+'で'+getLine(alt[1]).name+'へ　'+hm(offer.next.arrive)+'着見込み');
 const stay=btn('このまま',()=>{trip.stay=true;storeTrip();syncRide()});
 const change=btn('乗換に変更',()=>{
  if(trip!==webTrip||Date.now()>=offer.until)return refresh();
  webTrip={...trip,q:{...trip.q,id:sig(alt)},t:offer.stop,link:offer.next,fixed:offer.next.id,
   history:[...trip.history,{i:0,t:trip.t,q:trip.q,stay:true}].slice(-12)};
  storeTrip();lookup(webTrip.q);
 });
 board.append(item);actions.append(change,stay);
 setTimeout(()=>{item.remove();change.remove();stay.remove()},Math.max(0,offer.until-Date.now()));
}
function webGuidance(){
 if(webTrip&&(webTrip.expires<=Date.now()||webTrip.day!==service(Date.now()).ymd))endWebTrip();
 const panel=$('ridePanel'),same=!!webTrip&&!stationMode&&!selected?.when&&webTrip.q.id===selected?.id;
 document.body.classList.toggle('tripFocus',same);
 document.body.classList.toggle('riding',!!webTrip);
 panel.hidden=!same;
 $('onTrip').hidden=!webTrip||same;
 if(webTrip)$('onTrip').textContent='案内に戻る　'+label(webTrip.q);
 if(!same){panel.replaceChildren();return}
 const now=Date.now(),m=service(now).minute,{t,i}=webTrip,feed=activeRows[i],leg=legs[i];
 if(!leg)return;
 const live=[...(feed?.inTransit||[]),...(feed?.rows||[])].find(x=>x.time===t.time&&x.number===t.number&&x.end===t.end&&x.until>now);
 const arrival=t.arrival==null?null:t.arrival+(live?.delay||0);
 const board=departureSign(el('div','','rideBoard'),getLine(legs[i+1]||leg)),actions=el('div','','rideActions'),tools=el('div','','rideTools');
 const cap=el('div','','rideCap');cap.append(el('b',name(leg.b)),el('span',legs[i+1]?'乗換':'降車'));board.append(cap);
 if(arrival!=null){
  const row=el('div','','rideTime');
  row.append(el('strong','到着見込み'),timePair(t.arrival,arrival,t.departureProxy||live?.delay==null));board.append(row);
 }
 if(legs[i+1]&&arrival!=null){
  const data=activeRows[i+1];
  const choice=webTrip.link;
  const eligible=connections([data],[],now).stages[0].rows.filter(x=>x.depart>=arrival+p.transfer&&!webTrip.skip.includes(x.id));
  const next=eligible.find(x=>x.id===webTrip.fixed)||eligible[0];
  const confirm=choice&&choice.depart<m&&!webTrip.skip.includes(choice.id)&&
    !(data?.rows||[]).some(x=>x.time===choice.time&&x.number===choice.number&&x.until>now&&(x.cancelled||x.time+x.delay>=m));
  const target=confirm?choice:next;
  if(target){
   if(!confirm){webTrip.link=target;storeTrip()}
   board.append(el('p',getLine(legs[i+1]).name+'　'+target.end+'行'));
   const row=el('div','','rideTime');
   row.append(el('strong',confirm?'乗りましたか？':'次の発車'),timePair(target.time,target.depart));
   board.append(row);
   if(confirm)actions.append(btn('まだ',()=>{webTrip.skip.push(target.id);storeTrip();syncRide()}));
   if(target.depart<=m+1)actions.append(btn(confirm?'乗った':'乗り換えた',()=>webBoard(i+1,target)));
   else board.append(el('p','乗換 '+(target.depart-arrival)+'分　'+(target.depart-arrival-p.transfer<2?'余裕わずか':'')));
  }else board.append(el('p','乗換先を確認できません'));
  actions.append(btn('別の便',()=>openNearby(i+1)));
 }
 tools.append(btn('乗った便を修正',()=>openNearby(i)));
 if(webTrip.history.length)tools.append(btn('元に戻す',()=>{
  const old=webTrip.history.pop();
  Object.assign(webTrip,old,{link:null,skip:[],fixed:null});storeTrip();
  if(old.q)lookup(old.q);else syncRide();
 }));
 tools.append(btn('終了',endWebTrip));
 panel.replaceChildren(board,actions,tools);
 if(!legs[i+1])checkBranch(webTrip,live,board,actions).catch(()=>{});
}

function syncRide(){
 if(!native)return webGuidance();
 const s=liveRide,panel=$('ridePanel');
 const same=s?.aboard&&!selected?.when&&!stationMode&&s.legs?.length&&(
  (s.legs.length===legs.length&&legs.every((l,i)=>{
  const leg=s.legs[i];return leg.id===l.line&&leg.from===l.from&&leg.to===l.to;
 }))||(legs.length===1&&s.legs.length===2&&s.legs[0].id===legs[0].line&&s.legs[0].from===legs[0].from&&
   graph.byId.get(s.legs[1].id)?.keys[s.legs[1].to]===legs[0].b));
 $('tripUndo').hidden=!s?.undo||!!same;
 panel.hidden=!same;
 document.body.classList.toggle('tripFocus',!!same);
 if(!same){panel.replaceChildren();rideStamp='';return}
 const stamp=JSON.stringify(s)+(s.branchUntil>Date.now());
 if(rideStamp===stamp)return;
 rideStamp=stamp;
 const open=panel.querySelector('details')?.open;
 const previous=el('details');
 previous.open=!!open;
 previous.append(el('summary','区間を選んで修正'));
 s.legs.forEach((leg,i)=>previous.append(btn(leg.text+(leg.taken?'　'+leg.taken:'')+'　›',()=>location.href='/android-choose?leg='+i,'segmentEdit')));
 function timeLine(label,old,actual,est,suffix='着'){
  const row=el('div','','rideTime');
  row.append(el('strong',label));
  if(actual!=null){
   const digits=timePair(old,actual,est&&old===actual);
   digits.append(el('small',' '+suffix));row.append(digits);
  }else row.append(el('span','未確認'));
  return row;
 }
 const next=el('div','','rideBoard'),actions=el('div','','rideActions');
 const action=(title,command)=>btn(title,()=>{location.href='/android-trip-action?action='+command});
 if(s.changeLine){
  departureSign(next,s.legs.map(l=>graph.byId.get(l.id)).find(l=>l?.name===s.changeLine));
  const cap=el('div','','rideCap');
  cap.append(el('b',(s.near?'まもなく ':'')+s.viaName),el('span',s.gap));
  next.append(cap);
  if(s.ask)next.append(el('p',hm(s.changeTime)+'発に乗りましたか？','rideRisk'));
  else if(s.missed)next.append(el('p',s.missed+' の便から変更','rideRisk'));
  next.append(el('p',s.changeLine),
   timeLine(s.changeEnd||'次の便',s.changeOld,s.changeTime,false,'発'));
  if(s.changeLoc)next.append(el('p',s.changeLoc));
  if(s.later)next.append(el('p','次発　'+s.later,'rideLater'));
  actions.append(btn(s.confirm?'別の便':'前後の便',()=>location.href='/android-choose'));
  if(s.confirm)actions.append(action('まだ','next'));
  if(s.transfer||s.confirm)actions.append(action(s.confirm?'乗った':'乗り換えた','transfer'));
 }
 const current=departureSign(el('div','','rideCurrent'),s.legs.map(l=>graph.byId.get(l.id)).find(l=>l?.name===s.currentLine));
 current.append(el('p',s.currentLine+(s.location?'　'+s.location:'')));
 if(s.changeLine)current.append(timeLine(s.viaName,s.viaOld,s.viaTime,s.viaEstimate));
 current.append(timeLine(s.destination,s.originalEta,s.eta,s.estimate));
 const tools=el('div','','rideTools');
 if(!s.changeLine)actions.append(btn('前後の便',()=>location.href='/android-choose'));
 if(s.undo)tools.append(action('元に戻す','undo'));
 tools.append(btn('アラーム・終了',()=>location.href='/android-trip'));
 panel.replaceChildren(...(s.changeLine?[next]:[]),current,actions,previous,tools);
 if(s.branch&&s.branchUntil>Date.now()){
  const change=el('div','','branch');
  change.append(el('strong',s.branch),action('乗換に変更','branch'),action('このまま乗る','stay'));
  panel.prepend(change);
 }
}
window.trainPicked=()=>{
 if(!stationMode&&selected?.when){
  deleteTime(selected);setWhen(selected);trainChoices=[];draw();
 }
};
window.trainRide=status=>{
 liveRide=status;
 $('onTrip').hidden=!status;
 document.body.classList.toggle('riding',!!status);
 $('onTrip').replaceChildren(el('strong',status?.title||''),el('span',status?.short||''));
 for(const mini of document.querySelectorAll('.miniTrip'))mini.textContent=$('onTrip').innerText;
 $('travel').textContent=status?'案内中　›':'案内開始';
 syncRide();
};
window.openBoard=station=>{if(graph?.stations.has(canon(station)))enterStation(canon(station))};
window.trainTab=key=>{
 for(const d of document.querySelectorAll('dialog[open]'))d.close();
 if(key==='search'){
  if(stationMode)$('byRoute').click();
  editRoute(true);(aBox.resolve()?bBox:aBox).input.focus();
 }else if(key==='home')$('home').click();
 else if(['saved','preferences','bell','widgets','byStation','byRoute'].includes(key))$(key).click();
};
for(const [key,id] of [['saved','favorites'],['preferences','preferencesPanel'],['bell','notifications'],['widgets','widgetHelp']]){
 if(native&&['bell','widgets'].includes(key))continue;
 const d=$(id),nav=document.querySelector('nav').cloneNode(true);
 nav.querySelectorAll('button').forEach(b=>{
  const tab=b.id;b.removeAttribute('id');b.removeAttribute('aria-current');
  if(tab===key)b.setAttribute('aria-current','page');
  b.onclick=()=>{if(tab!==key)window.trainTab(tab)};
 });
 const ride=btn('',()=>$('onTrip').click(),'miniTrip');
 nav.prepend(ride);d.addEventListener('focusin',()=>{ride.textContent=$('onTrip').innerText});
 d.classList.add('tabPage');d.append(nav);
}
init();
