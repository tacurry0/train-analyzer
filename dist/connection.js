import {service} from './jc-data.js';

function identify(t,day){
 return [day.ymd,t.number,t.time,t.arrival,t.end].join('/');
}
function estimate(source,day,now){
 const t=source.at&&source.at<=now+10000&&source.until>now?source:{...source,delay:null,at:null,seconds:null,loc:'位置未確認'};
 const offset=Number.isSafeInteger(t.delay)&&t.delay>=0?t.delay:
  source.past&&Number.isSafeInteger(source.pastDelay)?Math.max(0,source.pastDelay):0;
 const depart=t.time+offset;
 const arrive=Number.isInteger(t.arrival)&&t.arrival>=t.time?t.arrival+offset:null;
 return {...t,depart,arrive,id:identify(t,day)};
}

// Observe trains serving BOTH stops in order, before the onward time filter.
// Never give a future departure another train's delay.
export function observations(part,now=Date.now()){
 const samples=[];
 if(!part?.rows||service(part.ts).ymd!==service(now).ymd)return samples;
 for(const t of [...(part.inTransit||[]),...part.rows]){
  if(t.cancelled===true||!t.number||!t.at||!(t.until>now)||!Number.isSafeInteger(t.delay)||t.delay<0)continue;
  samples.push(t);
 }
 return samples.sort((x,y)=>y.delay-x.delay||x.time-y.time);
}

// Times are minutes on the service day, including hours after midnight.
export function connections(parts,choices=[],now=Date.now(),buffer=0){
 const day=service(now);
 let threshold=parts[0]?.since??day.minute,prevArrive=null,nextExpiry=Infinity;
 const stages=parts.map((part,index)=>{
  const after=threshold,rows=[],choice=choices[index];
  const key=typeof choice==='string'?choice:choice?.id;
  let aboard=null;
  if(after!==null&&part?.rows&&service(part.ts).ymd===day.ymd){
   const current=part.inTransit||[];
   const cancelled=t=>t.cancelled===true&&t.at&&t.until>now;
   let revoked=current.some(t=>cancelled(t)&&identify(t,day)===key);
   for(const t of current)if(t.until>now)nextExpiry=Math.min(nextExpiry,t.until);
   for(const source of part.rows){
    if(source.stopVerified===false||source.approx&&source.arrival!=null)continue;
    if(source.at&&source.at<=now+10000&&source.until>now)nextExpiry=Math.min(nextExpiry,source.until);
    if(cancelled(source)){
     if(identify(source,day)===key)revoked=true;
     continue;
    }
    const t=estimate(source,day,now);
    if(t.depart>=after)rows.push(t);
   }
   // An explicitly selected first train remains the reference after boarding.
   // Use a live in-transit match when available and discard expired delays.
   if(!revoked&&part.since==null&&index===0&&choice?.id&&!rows.some(t=>t.id===key)){
    const live=current.find(t=>identify(t,day)===key);
    const source=live||choice;
    const t=estimate(source,day,now);
    if(t.id===key&&t.arrive!==null&&t.arrive>=day.minute&&(live||choice.depart<=day.minute)){
     aboard={...t,aboard:true};
     if(t.until>now)nextExpiry=Math.min(nextExpiry,t.until);
    }
   }
  }
  rows.sort((a,b)=>a.depart-b.depart||a.time-b.time);
  if(aboard)rows.unshift(aboard);
  const picked=rows.find(r=>r.id===key)||rows[0]||null;
  const arrive=prevArrive;
  prevArrive=picked?.arrive??null;
  threshold=prevArrive===null?null:prevArrive+buffer;
  return {after,arrive,rows,picked};
 });
 return {stages,nextExpiry};
}
