// The station index stays on-device. Do not transmit or persist a user's fix.
export function closest(graph,points,lat,lon){
 const found=new Map(),rad=Math.PI/180;
 if(!Number.isFinite(lat)||!Number.isFinite(lon))return [];
 for(const [op,key,y,x] of points){
  const s=graph.stations.get(key);
  if(!s?.members.some(m=>m.line.id.startsWith(op+'.')))continue;
  const h=Math.sin((lat-y)*rad/2)**2+Math.cos(lat*rad)*Math.cos(y*rad)*Math.sin((lon-x)*rad/2)**2;
  const metres=Math.round(12742000*Math.asin(Math.min(1,Math.sqrt(h))));
  if(metres<=10000&&(!found.has(key)||found.get(key).metres>metres))found.set(key,{key,metres});
 }
 return [...found.values()].sort((a,b)=>a.metres-b.metres).slice(0,6);
}
export function boardRows(rows,choice,approach,chron){
 const index=chron?0:Math.max(0,rows.findIndex(t=>t.id===choice));
 return rows.slice(index,index+(chron||approach?1:2));
}
export function boardAlert(data,rows,now){
 if(!data||data.stale||data.error)return null;
 const message=data.message||'';
 if(data.ts<=now+10000&&now-data.ts<120000&&/運転見合|運転を見合|運休|運転休止/.test(message)&&
  !/再開しました|解消|平常運転|運休はありません/.test(message))return {title:'運行情報',text:message};
 const delays=rows.filter(t=>t.until>now&&t.at<=now+10000&&t.at>0&&t.delay>=10);
 return delays.length?{title:'大幅な遅れ',text:'最大'+Math.max(...delays.map(t=>t.delay))+'分の遅れ'}:null;
}
