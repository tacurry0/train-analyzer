import {atStation,loadBoard,fastest,baseline} from './boards.js';
import {position} from './position.js';
import {connections,observations} from './connection.js';
import {canon,makeGraph} from './network.js';
import {jst,dayLabel,isTime} from './core.js';
import {hm,service,changes,describe,inWindow} from './jc-data.js';
const $=id=>document.getElementById(id);
function el(tag,txt='',cls=''){
 const node=document.createElement(tag);node.className=cls;node.textContent=txt;return node;
}
function btn(text,cb,cls=''){
 const b=el('button',text,cls);b.type='button';b.onclick=cb;return b;
}
function read(k,defaultValue){try{return JSON.parse(localStorage.getItem('rail-v1-'+k))??defaultValue}catch{return defaultValue}}
function save(k,x){try{localStorage.setItem('rail-v1-'+k,JSON.stringify(x))}catch{$('feedback').textContent='このブラウザでは設定を保存できません。'}}
function validate(s){return s&&[1,3,5,10].includes(s.limit)&&(s.transfer===undefined||[0,3,5,10].includes(s.transfer))&&isTime(s.start)&&isTime(s.end)&&s.start<s.end&&Array.isArray(s.days)&&s.days.length&&s.days.every(d=>Number.isInteger(d)&&d>=0&&d<7)}
let p=read('options',null);
if(!validate(p))p={days:[1,2,3,4,5],skip:true,limit:3,start:'08:15',end:'08:45',transfer:3};
p.transfer??=3;
let graph,variants=[],legs=[],selected,bookmarks=read('favorites',[]);
if(!Array.isArray(bookmarks))bookmarks=[];
let trainChoices=[],observeOpen=[],autoTimer,summaryEl;
const variantCache=new Map();
function jrRoute(q){
 return q&&graph.stations.has(q.a)&&graph.stations.has(q.b)&&(!q.via||graph.stations.has(q.via))&&
  (!q.id||q.id.split('|').every(k=>graph.byId.has(k.split('/')[0])));
}
let epoch=0,cancelRefresh,busy=false,active=false,immediate=false,deadline=0,reg,noticeTimer,expiryTimer,activeRows=[],historyByLeg=[],maxRows=[];
const name=k=>graph.stations.get(k)?.name||k;
const getLine=leg=>graph.byId.get(leg.line);
const sig=a=>a.map(l=>[l.line,l.a,l.b].join('/')).join('|');
const label=path=>name(path.a)+' → '+name(path.b);
const planText=ls=>ls.map(l=>getLine(l).name).join(' · ');
function chip(line){
 const c=el('span','','chip'),logo=el('b',line.code,'emblem');
 logo.style.border='3px solid '+(/^#[0-9a-f]{6}$/i.test(line.color)?line.color:'#187362');
 c.append(logo,document.createTextNode(line.name));return c;
}
function inputBox(id,title){
 const host=$(id),input=el('input'),list=el('div','','suggestions'),label=el('label',title);
 input.id=id+'Text';label.htmlFor=input.id;input.placeholder='駅名を入力';input.autocomplete='off';input.spellcheck=false;input.maxLength=45;
 list.id=id+'Menu';list.hidden=true;list.setAttribute('role','listbox');
 input.setAttribute('role','combobox');input.setAttribute('aria-autocomplete','list');input.setAttribute('aria-controls',list.id);input.setAttribute('aria-expanded','false');
 const clear=btn('×',()=>{input.value='';input.focus();show()},'clear');clear.setAttribute('aria-label',title+'をクリア');
 host.className='place';host.append(label,input,clear,list);
 let options=[],cursor=-1;
 function close(){list.hidden=true;input.setAttribute('aria-expanded','false');input.removeAttribute('aria-activedescendant');cursor=-1}
 function choose(i){if(!options[i])return;input.value=options[i].name;close();$('alert').textContent='';input.blur();if(id==='stationInput')enterStation(options[i].key)}
 function show(){
  if(!graph)return;
  cursor=-1;options=graph.suggest(input.value);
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
let stationMode=false,stationKey='',boards=[],prefs={},stationFav=read('stations',[]),chron=false,ranking=false;
let stationSeq=0,stationAbort,stationTick,stationExpiry;
const stationBox=inputBox('stationInput','駅名');
const aBox=inputBox('origin','乗車駅'),bBox=inputBox('destination','降車駅'),viaBox=inputBox('mid','乗換駅');
function viaMode(on){$('mid').hidden=$('del').hidden=!on;$('add').hidden=on;if(!on)viaBox.input.value=''}
$('add').onclick=()=>{viaMode(true);viaBox.input.focus()};
$('del').onclick=()=>viaMode(false);
$('swap').onclick=()=>{[aBox.input.value,bBox.input.value]=[bBox.input.value,aBox.input.value];if(graph)lookup()};
function fail(text){$('alert').textContent=text}
function fill(q){aBox.input.value=name(q.a);bBox.input.value=name(q.b);viaMode(!!q.via);if(q.via)viaBox.input.value=name(q.via)}
const native=new URLSearchParams(location.search).get('android')==='1' && navigator.userAgent.includes('TrainAnalyzer/');
function editRoute(open){
 $('editor').hidden=!open;
 $('change').setAttribute('aria-expanded',String(open));
 $('change').setAttribute('aria-label',open?'閉じる':'経路を変更');
 if(open)$('editor').scrollIntoView({block:'nearest'});
}
$('change').onclick=()=>editRoute($('editor').hidden);
$('trip').onclick=()=>{if(selected)$('change').click()};
$('preferences').onclick=()=>$('preferencesPanel').showModal();
function openNotifications(){
 if(native)location.href='/android-notifications';
 else $('notifications').showModal();
}
$('bell').onclick=openNotifications;
if(native){
 $('bell').setAttribute('aria-label','通知センター');
 $('prefs').textContent='乗り換え時間などの設定';
 $('prefs').before(btn('通知センター',openNotifications,'primary'));
 $('prefs').className='outline';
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
   const other=graph.search(path[0].a,path.at(-1).b,'').find(x=>x.length<=6&&sig(x)!==sig(path));
   const alternate=(other||[]).map(l=>{
    const line=getLine(l);
    lines[l.line]={id:line.id,name:line.name,code:line.code,color:line.color,stops:line.stops};
    return {line:l.line,from:l.from,to:l.to};
   });
   routes.push({title,legs:entries,alternate});
  };
  if(graph&&selected&&!stationMode)add(label(selected),legs,trainChoices);
  const hasCurrent=routes.length>0;
  if(graph)for(const q of bookmarks.filter(jrRoute).slice(0,39)){
   const paths=graph.search(q.a,q.b,q.via);
   const path=paths.find(a=>sig(a)===q.id)||paths[0];
   if(path)add(label(q),path);
  }
  return {routes,lines,hasCurrent,transfer:p.transfer};
 };
}
$('widgets').onclick=()=>{
 if(native)location.href='/android-widgets';
 else $('widgetHelp').showModal();
};
document.querySelector('.logo').onclick=e=>{e.preventDefault();$('home').click()};
$('home').onclick=()=>{if(stationMode)$('stationForm').hidden=true;else if(selected)editRoute(false);window.scrollTo(0,0)};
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
 const d=document.querySelector('dialog[open]#settings')||document.querySelector('dialog[open]');
 if(d)d.close();
 else if(document.body.classList.contains('wide'))fullscreen(false);
 else if(stationMode&&!$('stationForm').hidden)$('stationForm').hidden=true;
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
 const query=q||{a:aBox.resolve(),b:bBox.resolve(),via:$('mid').hidden?'':viaBox.resolve()};
 if(!query.a||!query.b||(!q&&!$('mid').hidden&&!query.via))return fail('候補から駅を選択してください。');
 if(query.a===query.b||[query.a,query.b].includes(query.via))return fail('乗車駅・降車駅・乗換駅に異なる駅を指定してください。');
 const paths=graph.search(query.a,query.b,query.via);
 if(!paths.length)return fail('対応路線でつながる経路が見つかりません。駅名と乗換駅を確認してください。');
 leaveStation();
 $('change').hidden=false;
 editRoute(false);
 variants=paths;selected={...query};fill(selected);fail('');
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
async function variantSummary(path){
 const key=sig(path)+'/'+p.transfer,cached=variantCache.get(key);
 if(cached&&Date.now()-cached.ts<60000)return cached.text;
 const parts=await Promise.all(path.map(async leg=>{
  try{
   const r=await fetch('./api/departures?'+new URLSearchParams({line:leg.line,from:leg.from,to:leg.to}),{cache:'no-store',signal:AbortSignal.timeout(26000)});
   const body=await r.json();
   return r.ok&&Array.isArray(body.rows)?body:null;
  }catch{return null}
 }));
 const {stages}=connections(parts,[],Date.now(),p.transfer);
 const first=stages[0]?.picked,last=stages.at(-1)?.picked;
 const text=first&&last&&last.arrive!==null?hm(first.depart)+'発 → '+hm(last.arrive)+'着・所要'+(last.arrive-first.depart)+'分':'到着時刻を確認できません';
 variantCache.set(key,{ts:Date.now(),text});
 return text;
}
function fillChoiceSummaries(){
 variants.forEach((path,i)=>{
  const slot=$('choices').children[i]?.querySelector('.choiceSummary');
  if(slot)variantSummary(path).then(text=>{slot.textContent=text});
 });
}
function pick(index){
 ranking=false;stop();expanded.clear();trainChoices=[];observeOpen=[];legs=variants[index];selected.id=sig(legs);save('last',selected);
 openInfo.clear();
 $('trip').replaceChildren(document.createTextNode(name(selected.a)),el('span','→'),document.createTextNode(name(selected.b)));$('pin').hidden=false;pinLabel();
 $('choices').hidden=true;
 const row=el('div','','chooser');summaryEl=el('span','','tripSummary');row.append(summaryEl);
 if(variants.length>1){
  const b=btn('別の経路  〉',()=>{$('choices').hidden=!$('choices').hidden;b.setAttribute('aria-expanded',!$('choices').hidden);if(!$('choices').hidden)fillChoiceSummaries()});
  b.setAttribute('aria-expanded','false');row.append(b);
 }
 $('chooser').replaceChildren(row);$('choices').replaceChildren();
 variants.forEach((path,i)=>{
  const b=btn('',()=>pick(i));b.append(chain(path),el('small','到着時刻を確認中…','choiceSummary'),el('small',path.length===1?'乗り換えなし':'乗り換え '+(path.length-1)+'回'));b.setAttribute('aria-pressed',i===index);$('choices').append(b);
 });
 $('routeinfo').textContent=legs.length>1?legs.slice(1).map((l,i)=>name(legs[i].b)+(l.a===legs[i].b?'で乗り換え':' から '+name(l.a)+' へ徒歩で乗り換え')).join(' ／ ')+'　｜　乗り換えは最低'+p.transfer+'分で計算します。':'乗り換えなし　｜　乗車駅と降車駅の両方に停まる列車を表示しています。';
 $('feedback').textContent='';$('notice').textContent='列車を確認しています。';
 activeRows=legs.map(()=>null);maxRows=legs.map(()=>2);
 draw();refresh();syncPush();
}
function pinLabel(){
 const exists=bookmarks.some(b=>b.id===selected.id);
 $('pin').setAttribute('aria-pressed',String(exists));
 $('pin').setAttribute('aria-label',exists?'保存済みの経路を表示':'経路を保存');
}
$('pin').onclick=()=>{
 if(bookmarks.some(b=>b.id===selected.id))return $('saved').click();
 bookmarks.unshift({...selected,description:planText(legs)});save('favorites',bookmarks);pinLabel();
};
function listSaved(){
 const box=$('bookmarks');box.replaceChildren();
  for(const key of stationFav.filter(k=>graph.stations.has(k))){
  const row=el('div','','savedrow');
  row.append(btn(name(key)+'駅',()=>{$('favorites').close();enterStation(key)}),btn('削除',()=>{toggleFav(key);listSaved()}));box.append(row);
 }
 if(!bookmarks.some(jrRoute)&&!box.children.length)box.append(el('p','経路名の右のブックマークを押すと、ここから呼び出せます。'));
 bookmarks.forEach((q,i)=>{
  if(!jrRoute(q))return;
  const row=el('div','','savedrow'),button=btn(label(q),()=>{$('favorites').close();lookup(q)});
  button.append(el('small',q.description));row.append(button,btn('削除',()=>{bookmarks.splice(i,1);save('favorites',bookmarks);if(selected)pinLabel();listSaved()}));box.append(row);
 });
 box.append(el('small','設定と経路はこの端末に保存されます。','bookhint'));
}
$('saved').onclick=()=>{if(!graph)return;listSaved();$('favorites').showModal()};
function updateClock(){
 const stamps=activeRows.map(d=>d?.ts).filter(Number.isFinite);
 $('clock').textContent=stamps.length?jst(Math.min(...stamps)).hm+' 更新':'';
 $('refresh').classList.toggle('warning',activeRows.some(d=>d?.error||d?.unavailable));
}
let mode=read('mode','times');
if(!['times','approach'].includes(mode))mode='times';
const expanded=new Set();
function syncMode(){
 for(const key of ['times','approach'])$(key).setAttribute('aria-pressed',String(mode===key));
}
for(const key of ['times','approach'])$(key).onclick=()=>{
 mode=key;save('mode',mode);expanded.clear();syncMode();if(stationMode)drawStation();else draw();
};
syncMode();
function displayBand(leg,line){
 const band=el('h3','','boardTitle');
 band.append(el('strong',name(leg.a)+'駅'),chip(line),el('span',name(leg.b)+'方面','toward'));
 return band;
}
function showPosition(t,index,b){
 const leg=b||legs[index],track=position(b?.line||getLine(leg),leg,t.loc);
 if(!track)return el('div',t.loc||'位置未確認','noTrack');
 const host=el('div','','railMap');
 host.setAttribute('aria-label','現在地 '+t.loc);
 track.stops.forEach((stop,k)=>{
  const node=el('span',stop,'stopName');
  if(k===track.stops.length-1)node.classList.add('originStop');
  if(stop==='…')node.classList.add('skipped');
  if(k===0&&track.near)node.append(el('i','','vehicle'));
  host.append(node);
  if(k===track.stops.length-1)return;
  const link=el('span','','railLink');
  if(k===0&&!track.near)link.append(el('i','','vehicle'));
  host.append(link);
 });
 return host;
}
function renderRow(t,index,chosen,b,rank,journey){
 const fixed=!b&&trainChoices[index]?.id===t.id;
 const row=btn('',()=>{
  if(b)return detailsFor(b,t);
  trainChoices.length=index;
  if(!fixed){
   if(journey)trainChoices=journey.slice();
   else trainChoices[index]=t;
  }
  for(let k=index+1;k<legs.length;k++){maxRows[k]=2;expanded.delete(k)}
  draw();notify(false);
 },'ride');
 row.setAttribute('aria-pressed',String(fixed));
 if(chosen)row.classList.add('picked');
 const timing=el('span','','timing'),kind=el('strong',t.kind||'種別不明','trainKind');
 const live=Number.isInteger(t.delay)&&t.delay>=0;
 const late=t.depart!==t.time;
 if(late){
  timing.classList.add('delayed');
  timing.append(el('small',hm(t.time)),el('span','→','timeArrow'));
 }else{
  const signal=el('i','','signal '+(!live?'unknown':t.seconds>0?'slight':'checked'));
  signal.setAttribute('aria-hidden','true');timing.append(signal);
  if(!live)timing.classList.add('unconfirmed');
  else if(t.seconds>0)timing.classList.add('slightDelay');
 }
 timing.append(el('time',hm(t.depart)));
 const dest=el('strong',t.end||'行先不明','endName');
 if(t.end&&!/(行|行き|回り|方面|行先不明)$/.test(t.end))dest.append(el('small','行'));
 const approx=t.approx||t.departureProxy;
 const arrival=b||t.arrive==null?'':name(legs[index].b)+(approx?' ≈ ':' ')+hm(t.arrive)+' 着';
 const flags=el('span','','flags');
 if(fixed){
  const pin=$('pin').firstElementChild.cloneNode(true);
  pin.setAttribute('class','fixedPin');flags.append(pin);
 }
 if(rank)flags.append(el('span',rank,'bestLabel'));
 if(t.platform)flags.append(el('span',t.platform+'番線','platform'));
 if(arrival){
  const tag=el('span','','arrivalTag');
  tag.append(name(legs[index].b)+' ',timePair(t.arrival,t.arrive,approx),' 着');
  flags.append(tag);
 }
 row.setAttribute('aria-label',[kind.textContent,hm(t.depart)+'発',dest.textContent,live?describe(t):'遅れ未確認',arrival,b?'列車詳細':fixed?'固定を解除':'この便を固定'].join(' '));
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
const openInfo=new Set();
function draw(){
 clearTimeout(expiryTimer);
 if(stationMode)return;
 const hero=$('arrivalHero');hero.hidden=true;hero.replaceChildren();
 const list=$('legs');list.replaceChildren();list.classList.toggle('many',legs.length>1);
 const now=Date.now();
 updateClock();
 const {stages,nextExpiry}=connections(activeRows,trainChoices,now,p.transfer);
 const first=stages[0]?.picked,last=stages.at(-1)?.picked;
 const original=baseline(activeRows,first,now,p.transfer);
 const ranked=fastest(activeRows,now,p.transfer);
 const best=ranked[0]?.best;
 const compare=ranked.some(r=>r.end!==best.end);
 const byTrain=new Map(ranked.map(r=>[r.t.id,r]));
 if(summaryEl)summaryEl.replaceChildren();
 if(first&&last&&last.arrive!=null){
  const planned=original.length===legs.length?original.at(-1):null;
  const changed=planned&&original.some((r,i)=>r.time!==stages[i].picked.time||r.number!==stages[i].picked.number);
  const old=changed&&stages.slice(1).some((s,i)=>trainChoices[i+1]?.id===s.picked.id)?last.arrival:planned?.arrival??last.arrival;
  const est=stages.some(s=>s.picked.approx||s.picked.departureProxy);
  const main=el('div','','heroTime');
  main.append(el('strong',name(selected.b)),timePair(old,last.arrive,est),el('small','着'));
  const sub=el('div','','heroMeta');
  sub.append(el('span',stages.every(s=>Number.isInteger(s.picked.delay))?'到着見込み':'到着見込み・時刻表含む'),
   el('span',hm(first.depart)+' 発　'+(last.arrive-first.depart)+'分　乗換'+(legs.length-1)+'回'));
  hero.append(sub,main);hero.hidden=false;
  if(best&&best.end<last.arrive)summaryEl.append(btn('最速 '+hm(best.end)+'着に変更',()=>{trainChoices=best.path;draw();notify(false)},'fastAction'));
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
  if(i){
   const link=el('div','','transfer');
   const same=legs[i-1].b===leg.a;
   link.style.setProperty('--before',getLine(legs[i-1]).color);link.style.setProperty('--after',line.color);
   link.append(el('strong',same?name(leg.a):name(legs[i-1].b)+' → '+name(leg.a)+' 徒歩'));
   if(stages[i].arrive!=null&&picked){
    const wait=picked.depart-stages[i].arrive;
    const prev=stages[i-1].picked,planned=original[i];
    const pair=el('div','','pairTime');
    pair.append(timePair(prev.arrival,prev.arrive,prev.approx||prev.departureProxy),el('small','着'),el('i','→'),timePair(picked.time,picked.depart),el('small','発'));
    link.append(el('b','乗換 '+wait+'分',wait<=p.transfer+1?'tight':''),pair);
    if(prev.destinationPlatform||picked.platform)link.append(el('small',[prev.destinationPlatform&&prev.destinationPlatform+'番線着',picked.platform&&picked.platform+'番線発'].filter(Boolean).join(' → ')));
    if(planned&&planned.time!==picked.time){
     const was=data.rows.find(x=>x.time===planned.time&&x.number===planned.number);
     const left=planned.time+(was?.until>now?Math.max(0,was.delay||0):0)-prev.arrive;
     if(left<p.transfer)link.append(el('small',hm(planned.time)+'発は'+(left<0?'接続できない':'乗換'+left+'分の')+'ため '+hm(picked.depart)+'発に変更','changeReason'));
    }
   }else link.append(el('span',after==null?'接続確認中':hm(after)+' 以降'));
   if(lost)link.append(el('small',picked?'固定した便に接続できないため変更しました':'固定した便に接続できません','missed'));
   else if(after!=null&&data?.rows&&!picked&&!data.unavailable)link.append(el('small','接続できる便がありません','missed'));
   list.append(link);
  }
  const panel=el('section','','lineBoard');
  panel.style.setProperty('--rail',/^#[0-9A-Fa-f]{6}$/.test(line.color)?line.color:'#56bda0');
  panel.dataset.code=line.code;
  panel.append(displayBand(leg,line));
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
  const cancelled=(data?.rows||[]).filter(t=>t.cancelled===true&&t.at&&t.until>now&&t.time>=after);
  if(cancelled.length)panel.append(el('div','運休　'+cancelled.map(t=>hm(t.time)+' '+(t.kind||'')+' '+(t.end||'')).join(' ／ '),'cancelled'));
  if(!data||data.error||!rows.length){
   const msg=!data?'列車を確認しています…':after===null?'前の区間の到着時刻がわからないため、乗り継ぎを表示できません。':data.error||(data.unavailable==='table'?'時刻表を取得できません。':!data.count.table?'この路線の列車時刻表は本日取得できません。':!data.count.trips?'直通の停車列車を確認できません。乗換駅を指定して再検索してください。':i?hm(after)+' 以降に乗り継げる本日の便はありません。':'本日の乗車候補はありません。');
   panel.append(el('div',msg,'empty'));
  }else{
   const map=mode==='approach';
   const showAll=expanded.has(i);
   const ordered=i===0&&ranking?rows.slice().sort((a,b)=>(byTrain.get(a.id)?.end??Infinity)-(byTrain.get(b.id)?.end??Infinity)):rows;
   const visible=map&&!showAll?[picked]:ordered.slice(0,maxRows[i]);
   if(!visible.includes(picked))visible.unshift(picked);
   panel.classList.toggle('hasDelay',visible.some(t=>t.depart!==t.time));
   for(const t of visible){
    const score=i===0?byTrain.get(t.id):null;
    panel.append(renderRow(t,i,t===picked,null,score&&compare&&score.end===best.end?'最速着':score&&ranking&&legs.length>1?name(selected.b)+' '+hm(score.end)+'着':'',ranking?score?.path:null));
    if(map&&t===picked)panel.append(showPosition(t,i));
   }
   const foot=el('div','','boardfoot');
   if(data.unavailable==='live'&&info.childElementCount===1)info.append(el('p','現在、列車位置を取得できません。'));
   if(data.scheduled)info.append(el('p','現在は時刻表を表示しています。'));
   if(info.childElementCount>1)foot.append(info);
   if(rows.length>visible.length)foot.append(btn(maxRows[i]===2?'ほかの便':'さらに表示',()=>{
    if(map&&!showAll)expanded.add(i);else maxRows[i]+=5;
    draw();
   },'show'));
   else if(showAll||maxRows[i]>2)foot.append(btn('閉じる',()=>{expanded.delete(i);maxRows[i]=2;draw()},'show'));
   const actions=el('div','','rowActions');
   actions.append(btn('列車詳細',()=>detailsFor({...leg,line},picked)));
   if(i===0&&ranked.length>1)actions.append(btn(ranking?'発車順に戻す':'到着が早い順',()=>{ranking=!ranking;if(map)expanded.add(i);draw()}));
   panel.append(foot,actions);
  }
  list.append(panel);
 });
 fitBoard();
 expiryTimer=setTimeout(()=>{draw();if(!busy)notify(false)},Math.max(100,next+50));
}
// Shrink only the labels that exceed their own cell. Preserve glyph proportions.
function fitBoard(){
 for(const node of document.querySelectorAll('.boardTitle,.trainKind,.endName,.timing,.transfer strong,#trip')){
  node.style.removeProperty('font-size');
  const size=parseFloat(getComputedStyle(node).fontSize);
  if(node.scrollWidth>node.clientWidth+1&&node.clientWidth){
   const scale=node.clientWidth/node.scrollWidth;
   node.style.fontSize=Math.max(10,Math.floor(size*scale*9.8)/10)+'px';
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
 const {stages}=connections(activeRows,trainChoices,now,p.transfer);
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
   const params=new URLSearchParams({line:leg.line,from:leg.from,to:leg.to});
   const r=await fetch('./api/departures?'+params,{cache:'no-store',signal:abort.signal});
   const body=await r.json();
   if(!r.ok||!Array.isArray(body.rows)||!body.count)throw Error();
   return body;
  }catch{return {error:'情報を取得できません。時間をおいて更新してください。'}}
 }));
 clearTimeout(timeout);if(v!==epoch)return;
 busy=false;activeRows=results;
 $('updates').textContent='';
 if(active&&Date.now()>=deadline)stop('追跡時間が終了しました。');
 controls();draw();notify(true);scheduleVisible();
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
  draw();notify(false);
  if(!busy&&activeRows.some(d=>!d?.ts||Date.now()-d.ts>=60000))refresh();
  else scheduleVisible();
 }
});
function option(n,l,name,checked,type){
 const label=document.createElement('label'),input=document.createElement('input'),span=document.createElement('span');
 input.type=type;input.value=n;input.name=name;input.checked=checked;span.textContent=l;label.append(input,span);return label;
}
$('edit').onclick=$('prefs').onclick=()=>{
 $('days').replaceChildren(...[1,2,3,4,5,6,0].map(i=>option(i,'日月火水木金土'[i],'day',p.days.includes(i),'checkbox')));
 $('limits').replaceChildren(...[1,3,5,10].map(i=>option(i,i+'分','limit',p.limit===i,'radio')));
 $('transfers').replaceChildren(...[0,3,5,10].map(i=>option(i,i+'分','transfer',p.transfer===i,'radio')));
 $('start').value=p.start;$('end').value=p.end;$('skip').checked=p.skip;
 $('error').textContent='';$('settings').showModal();
};
$('options').onsubmit=e=>{
 e.preventDefault();const f=new FormData(e.target),next={...p,days:f.getAll('day').map(Number),limit:+f.get('limit'),transfer:+f.get('transfer'),start:$('start').value,end:$('end').value,skip:$('skip').checked};
 if(!validate(next)){$('error').textContent='曜日を選び、開始より後の終了時刻を指定してください。';return}
 p=next;save("options",p);settingsLabel();$("settings").close();$("preferencesPanel").close();variantCache.clear();if(!stationMode&&legs.length)pick(Math.max(0,variants.findIndex(v=>sig(v)===selected.id)));stop("設定を保存しました。");
};
document.querySelectorAll('.close').forEach(b=>b.onclick=()=>b.closest('dialog').close());
async function init(){
 settingsLabel();
 try{
  const res=await fetch('./api/lines',{cache:'no-store',signal:AbortSignal.timeout(23000)});
  const lines=await res.json();if(!lines.length)throw Error();
  graph=makeGraph(lines);
  const jr=lines.filter(l=>l.id.startsWith('JR-East.')).length;
  $('coverage').textContent=lines.length+'系統（JR東日本 '+jr+'）・'+graph.stations.size+'駅';
  $('lineInfo').textContent='取得済みの事業者　'+[...new Set(lines.map(l=>({'JR-East':'JR東日本',Toei:'東京都交通局',Seibu:'西武',TokyoMetro:'東京メトロ',Tobu:'東武',Keikyu:'京急',Keio:'京王'})[l.id.split('.')[0]]))].join('・')+'。路線・区間により時刻表や遅れが提供されない場合があります。';
  if(!lines.some(l=>l.id.startsWith('TokyoMetro.'))) $('lineInfo').textContent+=' 東京メトロは現在未接続です。';
  lines.sort((a,b)=>a.name.localeCompare(b.name,'ja')).forEach(l=>{
   const d=el('details'),sum=el('summary');sum.append(chip(l));d.append(sum,el('p',l.stops.map(s=>s[1]).join('・')));$('lineList').append(d);
  });
  const query=new URLSearchParams(location.search),entry=canon(query.get('station')),dest=canon(query.get('dest'));
  const q=read('last',null);
  $('go').disabled=false;
  if(graph.stations.has(entry)){if(graph.stations.has(dest)&&graph.search(entry,dest,'').length)lookup({a:entry,b:dest,via:''});else enterStation(entry);return}
  if(read('view',q?'route':'station')==='station'){
   const key=read('station',q?.a||'国分寺');
   enterStation(graph.stations.has(key)?key:graph.stations.keys().next().value);
   return;
  }
  if(jrRoute(q))lookup(q);
  if(!legs.length)lookup(graph.stations.has('国分寺')?{a:'国分寺',b:'三鷹'}:{a:lines[0].keys[0],b:lines[0].keys[1]});
  if(!jr)$('lineInfo').textContent+=' JRの路線情報は未取得です。';
 }catch{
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
async function postSubscription(sub){
 const res=await fetch('./api/subscribe',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({
  subscription:sub.toJSON(),
  legs:legs.map(l=>({line:l.line,from:l.from,to:l.to,aName:name(l.a)})),
  label:label(selected),
  options:p
 })});
 if(!res.ok)throw Error((await res.json().catch(()=>({}))).error||'登録に失敗しました。');
}
async function syncPush(){
 if(native)return;
 try{
  const sub=await currentSubscription();
  if(sub&&legs.length&&selected)await postSubscription(sub);
  refreshPushUI(sub);
 }catch{/* keep the page usable; the button shows the state */}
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
   await postSubscription(sub);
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
function tabs(){
 $('byStation').setAttribute('aria-pressed',stationMode);
 $('byRoute').setAttribute('aria-pressed',!stationMode);
 $('stationHead').hidden=$('chronological').hidden=!stationMode;
 document.querySelector('.summary').hidden=stationMode;
 $('legs').classList.toggle('stationList',stationMode);
 $('arrivalHero').hidden=true;
 $('stationForm').hidden=true;
 save('view',stationMode?'station':'route');
}
function leaveStation(){
 stationMode=false;stationSeq++;stationAbort?.abort();clearTimeout(stationTick);clearTimeout(stationExpiry);
 tabs();controls();
}
function toggleFav(key){
 stationFav=stationFav.includes(key)?stationFav.filter(k=>k!==key):[key,...stationFav];
 save('stations',stationFav);star();
}
function star(){
 const on=stationFav.includes(stationKey);
 $('stationStar').textContent=on?'★':'☆';
 $('stationStar').setAttribute('aria-pressed',on);
 $('stationStar').setAttribute('aria-label',on?'駅を保存一覧から外す':'駅を保存');
}
$('stationStar').onclick=()=>toggleFav(stationKey);
$('stationTitle').onclick=()=>{
 const form=$('stationForm');form.hidden=!form.hidden;
 if(!form.hidden)stationBox.input.focus();
};
$('stationForm').onsubmit=e=>{
 e.preventDefault();const k=stationBox.resolve();
 if(k)enterStation(k);else stationBox.input.focus();
};
$('byStation').onclick=()=>{
 if(!graph)return;
 if(stationMode)return $('stationTitle').click();
 const key=selected?.a||read('station','国分寺');
 enterStation(graph.stations.has(key)?key:graph.stations.keys().next().value);
};
$('byRoute').onclick=()=>{
 if(!graph)return;
 if(!stationMode)return editRoute($('editor').hidden);
 const old=read('last',null);
 if(jrRoute(old)&&old.a===stationKey)return lookup(old);
 leaveStation();legs=[];selected=null;activeRows=[];controls();
 $('legs').replaceChildren();$('chooser').replaceChildren();$('choices').hidden=true;
 $('trip').textContent='目的地を選択';$('pin').hidden=$('change').hidden=true;
 fill({a:stationKey,b:''});editRoute(true);bBox.input.focus();
};
$('chronological').onclick=()=>{chron=!chron;save('chron',chron);drawStation()};
function enterStation(key){
 if(!graph.stations.has(key))return;
 cancelRefresh?.abort();epoch++;busy=false;stop();clearTimeout(autoTimer);clearTimeout(expiryTimer);
 stationMode=true;stationKey=key;save('station',key);
 chron=read('chron',false);prefs=read('prefs-'+key,{});
 stationBox.close();stationBox.input.value=name(key);editRoute(false);tabs();star();
 $('stationTitle').textContent=name(key)+'駅 ⌄';
 $('bell').classList.remove('active');
 boards=atStation(graph,key);
 boards.sort((a,b)=>Number(!!prefs[b.id]?.pin)-Number(!!prefs[a.id]?.pin));
 boards.forEach((b,i)=>b.open=!!prefs[b.id]?.pin||(!i&&boards.length<7));
 $('legs').classList.remove('many');$('refresh').disabled=false;refreshStation();
}
function setPref(b,what){
 const item=prefs[b.id]??={};
 item[what]=!item[what];
 if(what==='pin'&&item.pin){item.hide=false;b.open=true}
 save('prefs-'+stationKey,prefs);
 boards.sort((a,b)=>Number(!!prefs[b.id]?.pin)-Number(!!prefs[a.id]?.pin));
 drawStation();
}
function menu(title){
 $('menuTitle').textContent=title;
 const body=$('menuBody');body.replaceChildren();
 $('stationMenu').showModal();return body;
}
$('boardTools').onclick=()=>{
 const body=menu('方面の表示設定');
 for(const b of boards){
  const r=el('div','','prefRow'),display=btn('',()=>{setPref(b,'hide');text()}),pin=btn('',()=>{setPref(b,'pin');text()});
  function text(){
   pin.textContent=prefs[b.id]?.pin?'固定中':'固定';
   display.textContent=prefs[b.id]?.hide?'非表示':'表示中';
   display.setAttribute('aria-pressed',!prefs[b.id]?.hide);pin.setAttribute('aria-pressed',!!prefs[b.id]?.pin);
  }
  const n=el('div');n.append(chip(b.line),el('small',b.direction));
  r.append(n,pin,display);body.append(r);text();
 }
};
function boardMenu(b){
 const body=menu(b.line.name+'　'+b.direction);
 const action=(title,f)=>body.append(btn(title,()=>{$('stationMenu').close();f()},'outline'));
 if(native)for(const [a,title] of [['alert','この方面の通知を作成'],['widget','ウィジェットに追加']]){
  action(title,()=>{
   window.trainBoardSelection=()=>({line:b.line,from:b.from,dir:b.dir});
   location.href='/android-board-'+a;
  });
 }else action('Android 版の通知・ウィジェット',()=>$('widgetHelp').showModal());
 action(prefs[b.id]?.pin?'固定を解除':'上部に固定',()=>setPref(b,'pin'));
 action('この方面を非表示',()=>setPref(b,'hide'));
}
async function refreshStation(){
 stationAbort?.abort();clearTimeout(stationTick);clearTimeout(stationExpiry);
 const token=++stationSeq,abort=stationAbort=new AbortController();
 const queue=boards.slice(),timer=setTimeout(()=>abort.abort(),45000);
 $('refresh').setAttribute('aria-busy','true');drawStation();
 async function worker(){
  while(queue.length&&token===stationSeq){
   const b=queue.shift();
   try{b.data=await loadBoard(b,abort.signal)}catch{b.data={error:true}}
   if(token===stationSeq)drawStation();
  }
 }
 await Promise.all(Array.from({length:4},worker));clearTimeout(timer);
 if(token!==stationSeq)return;
 $('refresh').setAttribute('aria-busy','false');
 if(!document.hidden)stationTick=setTimeout(refreshStation,60000);
}
function drawStation(){
 if(!stationMode)return;
 clearTimeout(stationExpiry);
 const list=$('legs'),now=Date.now(),all=[],empty=[],seen=boards.filter(b=>!prefs[b.id]?.hide);
 let next=60000-now%60000;
 $('chronological').setAttribute('aria-pressed',chron);
 $('chronological').textContent=chron?'路線別':'発車順';
 $('refresh').classList.toggle('warning',seen.some(b=>b.data?.error||b.data?.unavailable));
 const stamps=seen.map(b=>b.data?.ts).filter(Number.isFinite);
 $('clock').textContent=stamps.length?jst(Math.min(...stamps)).hm+' 更新':'';
 const nodes=[];
 function panel(b,rows,combined=false){
  const data=b.data,section=el('section','','lineBoard stationBoard');
  section.dataset.code=b.line.code;
  section.style.setProperty('--rail',/^#[0-9a-f]{6}$/i.test(b.line.color)?b.line.color:'#56bda0');
  const cap=el('div','','boardTitle');
  const head=btn('',()=>{if(combined){chron=false;save('chron',false);b.open=true}else b.open=!b.open;drawStation()},'bandButton');
  head.setAttribute('aria-expanded',b.open&&!combined);
  head.append(chip(b.line),el('span',b.direction,'toward'),el('span',prefs[b.id]?.pin?'★':b.open&&!combined?'⌃':'⌄','caret'));
  const more=btn('•••',()=>boardMenu(b),'dots');more.setAttribute('aria-label',b.line.name+b.direction+'のメニュー');
  cap.append(head,more);section.append(cap);
  const show=rows.slice(0,combined||!b.open?1:b.count||2);
  section.classList.toggle('hasDelay',show.some(t=>t.depart!==t.time));
  if(!rows.length){
   const reason=!data?'確認中…':data.error||data.unavailable==='table'?'時刻表を取得できません':!data.count?.table?'本日の時刻表なし':'本日の発車候補なし';
   section.append(el('div',reason,'empty'));
  }
  for(const [index,t] of show.entries()){
   section.append(renderRow(t,0,false,b));
   if(!index&&mode==='approach'&&(b.open||combined))section.append(showPosition(t,0,b));
  }
  if(!combined&&b.open&&rows.length>2)section.append(btn(show.length<rows.length?'さらに表示':'2本に戻す',()=>{
   b.count=show.length<rows.length?show.length+5:2;drawStation();
  },'showMore'));
  return section;
 }
 for(const b of seen){
  const {stages,nextExpiry}=connections([b.data],[],now);
  next=Math.min(next,nextExpiry-now);
  const rows=stages[0].rows;
  if(!chron)nodes.push(panel(b,rows));
  else if(!rows.length)empty.push(panel(b,[]));
  else rows.forEach(t=>all.push({b,t}));
 }
 if(chron){
  all.sort((a,b)=>a.t.depart-b.t.depart);
  const limit=list.dataset.limit?+list.dataset.limit:12;
  for(const {b,t} of all.slice(0,limit))nodes.push(panel(b,[t],true));
  if(all.length>limit)nodes.push(btn('さらに表示',()=>{list.dataset.limit=limit+15;drawStation()},'outline'));
  nodes.push(...empty);
 }
 if(!seen.length)nodes.push(el('p','表示設定から方面を選択してください。','empty'));
 if(seen.some(b=>b.data?.legacy))nodes.push(el('p','区間検索から表示中。一部の列車は対象外です。','boardHint'));
 list.replaceChildren(...nodes);fitBoard();
 stationExpiry=setTimeout(drawStation,Math.max(100,next+50));
}
let detailToken=0;
async function detailsFor(b,t){
 const token=++detailToken,box=$('trainBody'),line=b.line;
 const header=el('div','','detailHeader');
 header.append(chip(line),el('b',t.kind+'　'+(t.end||'行先不明')+(t.end&&!t.end.endsWith('行')?'行':'')));
 const source=el('p',t.loc||'位置未確認'),view=el('div','停車駅を確認しています…','stops');
 box.replaceChildren(header,source,view);
 $('trainDetail').showModal();
 const openAt=Date.now();
 let stops=[];
 try{
  if(t.number){
   const r=await fetch('./api/train?'+new URLSearchParams({line:line.id,from:b.from,time:t.time,number:t.number,date:service(openAt).ymd}),{signal:AbortSignal.timeout(12000)});
   if(r.ok)stops=(await r.json()).stops;
  }
 }catch{}
 if(token!==detailToken)return;
 const incomplete=!stops?.length;
 if(incomplete){
  stops=[{name:line.stops[b.from][1],dep:t.time,platform:t.platform}];
  if(t.arrival!=null&&b.to!=null)stops.push({name:line.stops[b.to][1],arr:t.arrival,platform:t.destinationPlatform});
 }
 const show=()=>{
  const live=t.until>Date.now()&&t.at;
  const delay=live&&Number.isInteger(t.delay)?t.delay:0;
  view.replaceChildren();
  source.textContent=live?t.loc||'位置未確認':'位置未確認';
  const loc=source.textContent.split(' → ')[0].replace(/付近$/,'');
  const idx=stops.findIndex(s=>s.name===loc);
  for(const [i,s] of stops.entries()){
   const a=i>0&&s.arr>=0,time=a?s.arr:s.dep;
   if(!(time>=0))continue;
   const r=el('div','','stopDetail'+(idx===i?' present':''));
   r.append(el('strong',s.name+(s.platform?'　'+s.platform+'番線':'')),timePair(time,time+delay,i>0&&(!a||incomplete&&!!(t.approx||t.departureProxy))),el('small',a?'着':'発'));
   view.append(r);
  }
  if(incomplete)view.append(el('p','停車駅一覧を取得できないため、確認できた駅のみ表示しています。'));
  if(delay)view.append(el('p','現在の遅れを各駅の時刻に反映しています。'));
 };
 show();
 if(t.until>Date.now())setTimeout(()=>{if(token===detailToken)show()},t.until-Date.now()+30);
}
init();
