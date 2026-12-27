export const canon=v=>String(v||'').normalize('NFKC').trim().replace(/駅$/,'').replace(/[ヶケヵ]/g,'ケ').replace(/四谷/g,'四ツ谷').replace(/市谷/g,'市ケ谷').replace(/阿佐谷/g,'阿佐ケ谷').replace(/お茶の水/g,'御茶ノ水').replace(/\s/g,'').toLowerCase();
const cross=[['馬喰町','馬喰横山','東日本橋'],['秋葉原','岩本町'],['浜松町','大門'],['田町','三田'],['御徒町','上野御徒町'],['有楽町','日比谷'],['新宿','新宿西口'],['新橋','汐留'],['板橋','新板橋']];
const reading={東京:'とうきょう',国分寺:'こくぶんじ',西国分寺:'にしこくぶんじ',三鷹:'みたか',馬喰横山:'ばくろよこやま',大宮:'おおみや',新宿:'しんじゅく',川越:'かわごえ',九段下:'くだんした',武蔵浦和:'むさしうらわ',戸田公園:'とだこうえん',池袋:'いけぶくろ',赤羽:'あかばね',大崎:'おおさき',新橋:'しんばし',渋谷:'しぶや',秋葉原:'あきはばら',高田馬場:'たかだのばば',戸田:'とだ',北戸田:'きたとだ',大手町:'おおてまち',馬喰町:'ばくろちょう',立川:'たちかわ',武蔵境:'むさしさかい',横浜:'よこはま',本八幡:'もとやわた',大船:'おおふな',上野:'うえの',高尾:'たかお',舞浜:'まいはま',千葉:'ちば'};
const lowerKana=x=>x.replace(/[ァ-ヶ]/g,c=>String.fromCharCode(c.charCodeAt(0)-96));
const fold=x=>lowerKana(canon(x)).replace(/[-ー]/g,'').replace(/ou|oo/g,'o').replace(/uu/g,'u');
export function makeGraph(lines){
 const stations=new Map(),byId=new Map(),walk=new Map();
 for(const line of lines){
  byId.set(line.id,line);line.keys=line.stops.map(s=>canon(s[1]));
  line.stops.forEach(([code,name],i)=>{
   const key=line.keys[i];
   if(!stations.has(key))stations.set(key,{key,name,terms:new Set([fold(name),fold(reading[name])]),members:[]});
   const st=stations.get(key);st.terms.add(fold(code));st.members.push({line,i});
  });
 }
 for(const group of cross)for(const a of group.map(canon))if(stations.has(a))walk.set(a,group.map(canon).filter(b=>stations.has(b)&&a!==b));
 function suggest(text,avoid=[]){
  const q=fold(text);
  return [...stations.values()].filter(s=>!avoid.includes(s.key)).map(st=>{
   const rank=Math.min(...[...st.terms].map(v=>q?(q===v?0:v.startsWith(q)?1:v.includes(q)?2:3):1));
   return {st,rank};
  }).filter(x=>x.rank<3).sort((a,b)=>a.rank-b.rank||b.st.members.length-a.st.members.length||a.st.name.length-b.st.name.length).slice(0,9).map(x=>({...x.st,rank:x.rank}));
 }
 function direct(a,b){
  const choices=[];
  for(const {line,i} of stations.get(a)?.members||[]){
   for(const {line:l,i:j} of stations.get(b)?.members||[]){
    if(l.id!==line.id||i===j)continue;
    let d=Math.abs(j-i);
    if(l.id==='JR-East.Yamanote')d=Math.min(d,line.stops.length-1-d);
    const mult=({ChuoRapid:.73,ChuoSobuLocal:1.16,SaikyoKawagoe:.92,KeihinTohokuNegishi:1.12})[l.id.split('.')[1]]||1;
    choices.push({line:line.id,from:i,to:j,a,b,cost:d*mult+14});
   }
  }
  return choices.sort((a,b)=>a.cost-b.cost);
 }
 function best(a,b,ban,noChange){
  const todo=new Set([a]),cost=new Map([[a,0]]),prev=new Map(),used=new Set();
  while(todo.size){
   let here;for(const k of todo)if(!here||cost.get(k)<cost.get(here))here=k;
   todo.delete(here);if(here===b)break;used.add(here);
   for(const board of [here,...(here===a?[]:walk.get(here)||[])]){
    for(const {line,i} of stations.get(board)?.members||[]){
     if(line.id===ban)continue;
     const mult=({ChuoRapid:.73,ChuoSobuLocal:1.16,SaikyoKawagoe:.92,KeihinTohokuNegishi:1.12})[line.id.split('.')[1]]||1;
     for(let j=0;j<line.keys.length;j++){
      const stop=line.keys[j];if(stop===here||stop===board||stop===noChange||used.has(stop))continue;
      let d=Math.abs(j-i);
      if(line.id==='JR-East.Yamanote')d=Math.min(d,line.stops.length-1-d);
      const price=d*mult+14+(board!==here?3:0);
      const total=cost.get(here)+price;
      if(total>=(cost.get(stop)??Infinity))continue;
      cost.set(stop,total);todo.add(stop);
      prev.set(stop,{line:line.id,from:i,to:j,a:board,b:stop,cost:price,previous:here});
     }
    }
   }
  }
  if(!prev.has(b))return null;
  const legs=[];while(b!==a){const leg=prev.get(b);legs.unshift(leg);b=leg.previous}
  return legs;
 }
 function choices(a,b){
  if(!stations.has(a)||!stations.has(b)||a===b)return [];
  const first=best(a,b);if(!first)return [];
  const others=[...new Set(first.map(t=>t.line))].map(id=>best(a,b,id));
  for(const [i,leg] of first.entries()){
   if(i+1<first.length)others.push(best(a,b,null,leg.b));
   for(const alt of direct(leg.a,leg.b)){
    if(alt.line!==leg.line)others.push(first.map((l,k)=>k===i?alt:l));
   }
  }
  return [first,...direct(a,b).map(t=>[t]),...others.filter(path=>path&&score(path)<=score(first)*1.65+8)];
 }
 function search(a,b,via=''){
  const raw=via?choices(a,via).flatMap(one=>choices(via,b).map(two=>one.concat(two))):choices(a,b);
  const variants=raw.map(mergeLegs);
  const seen=new Set(),result=[];
  for(const legs of variants.sort((a,b)=>score(a)-score(b))){
   const id=legs.map(l=>[l.line,l.a,l.b].join('/')).join('|');if(seen.has(id))continue;
   seen.add(id);result.push(legs);
  }
  // Include a possible intermediate transfer even when the through train
  // wins on stop count. Limit this to named interchange hubs on the same JR network.
  const through=result.find(x=>x.length===1&&x[0].line.startsWith('JR-East.'));
  if(!via&&through){
   const l=through[0],line=byId.get(l.line);
   if(line.id!=='JR-East.Yamanote'){
    const sign=Math.sign(l.to-l.from);
    for(let i=l.from+sign;i!==l.to;i+=sign){
     const hub=line.keys[i];
     if(!['池袋','新宿','渋谷','東京','品川','上野','赤羽','大崎'].includes(hub))continue;
     const other=direct(hub,b).find(t=>t.line!==l.line&&t.line.startsWith('JR-East.'));
     if(!other)continue;
     if(!result.some(v=>v.length===2&&v[0].line===l.line&&v[0].b===hub&&v[1].line===other.line))
      result.splice(1,0,[{...l,to:i,b:hub},other]);
     break;
    }
   }
  }
  return result.slice(0,8);
 }
 return {stations,byId,suggest,search};
}
// A via station on the same line is a pass-through, not a transfer:
// merge adjacent legs of one line running in the same direction.
export function mergeLegs(legs){
 const out=[];
 for(const leg of legs){
  const prev=out.at(-1);
  if(prev&&prev.line===leg.line&&prev.b===leg.a&&prev.to===leg.from&&Math.sign(prev.to-prev.from)===Math.sign(leg.to-leg.from))
   out[out.length-1]={...prev,to:leg.to,b:leg.b,cost:prev.cost+leg.cost-14};
  else out.push({...leg});
 }
 return out;
}
const score=legs=>legs.reduce((n,l)=>n+l.cost,0);

