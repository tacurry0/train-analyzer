import {connections} from './connection.js';
import {withPast} from './boards.js';
import {service,hm} from './jc-data.js';

// Take a stable snapshot. Never replace the row under a finger on a refresh.
export function nearby(feed,now,picked,after){
 const part=withPast(feed,now,service(now).minute-180);
 const rows=connections([part],[],now).stages[0].rows;
 return rows.map(t=>({...t,selected:t.id===picked?.id,blocked:!t.past&&after!=null&&t.depart<after}));
}
export function locationLabel(t,now){
 if(t.until>now&&t.loc&&t.loc!=='位置未確認')return t.loc;
 if(t.historyLoc&&t.historyLoc!=='位置未確認'&&t.historyAt<=now&&now-t.historyAt<=10800000)
  return hm(service(t.historyAt).minute)+'頃 '+t.historyLoc;
 return '';
}
export function sheet({title,subtitle,rows,clock,choose,manual,rank,web,refresh,pastOnly=false}){
 const dialog=document.getElementById('nearby'),body=dialog.querySelector('.nbList');
 const opened=Date.now();
 dialog.querySelector('h2').textContent=title;
 dialog.querySelector('.nbInfo').textContent=subtitle;
 const hand=dialog.querySelector('.nbManual'),sort=dialog.querySelector('.nbSort');
 hand.hidden=!manual;
 hand.onclick=()=>{dialog.close();manual()};
 sort.hidden=!rank;
 let fastest=false;
 function draw(){
  body.replaceChildren();
  const before=rows.filter(t=>t.past),future=rows.filter(t=>!t.past);
  if(fastest)future.sort((a,b)=>(rank.get(a.id)?.end??Infinity)-(rank.get(b.id)?.end??Infinity));
  const marker=document.createElement('div');marker.className='nbNow';marker.textContent='現在　'+hm(clock);
  const add=(parent,tag,str,cls)=>{
   const node=document.createElement(tag);node.textContent=str;node.className=cls||'';parent.append(node);return node;
  };
  function row(t){
   const b=add(body,'button','','nbTrain'+(t.past?' nbPast':'')+(t.selected?' nbActive':''));
   const time=add(b,'span','','nbTime');
   if(t.time!==t.depart)add(time,'small',hm(t.time)+' →');
   add(time,'b',hm(t.depart),t.depart===t.time?'':'nbLate');
   const meta=add(b,'span','','nbTrainText');
   add(meta,'strong',(t.end||'行先未確認')+(t.end&&!/(行|方面|回り|行先不明)$/.test(t.end)?'行':''));
   const position=locationLabel(t,opened);
   const source=t.past&&!position?(t.recorded||Number.isInteger(t.pastDelay)||t.known?'記録':'時刻表'):'';
   const eta=fastest&&rank.get(t.id)?.end;
   add(meta,'small',[t.kind,eta?hm(eta)+'着':position||source].filter(Boolean).join('　'));
   const text=t.blocked?'接続不可':t.past&&!t.review?(web?'詳細':'乗った'):t.selected?'選択中':'選ぶ';
   add(b,'span',text,'nbSelect');b.disabled=!!t.blocked;
   b.onclick=()=>{
    if(refresh&&(!t.past&&t.depart<service(Date.now()).minute||service(opened).ymd!==service(Date.now()).ymd)){
     dialog.close();refresh();return;
    }
    dialog.close();choose(t,fastest?rank.get(t.id)?.path:null);
   };
  }
  before.forEach(row);
  if(!before.length)add(body,'p','過去の記録なし','nbHint');
  if(!pastOnly)body.append(marker);
  future.forEach(row);
  if(!pastOnly&&!future.length)add(body,'p','この後の便はありません','nbHint');
  const anchor=pastOnly?(body.querySelector('.nbActive')||body.lastElementChild):(!fastest&&body.querySelector('.nbActive')&&rows.some(t=>t.selected&&Math.abs(t.depart-clock)>24))?body.querySelector('.nbActive'):marker;
  requestAnimationFrame(()=>{if(dialog.open&&anchor?.isConnected)body.scrollTop=anchor.offsetTop-Math.min(142,body.clientHeight*.37)});
 }
 sort.onclick=()=>{fastest=!fastest;sort.textContent=fastest?'発車順に戻す':'到着が早い順';draw()};
 sort.textContent='到着が早い順';
 if(!dialog.open)dialog.showModal();
 draw();
}
