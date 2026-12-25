// Never interpolate a distance from the observation timestamp.
export function position(line,leg,loc){
 if(!loc||loc==='位置未確認')return null;
 const [a,b]=loc.split(' → '),near=!b&&a.endsWith('付近');
 if(!b&&!near)return null;
 const names=line.stops.map(s=>s[1]);
 const loop=line.id==='JR-East.Yamanote';
 if(loop&&names[0]===names.at(-1))names.pop();
 const n=names.length,from=leg.from%n;
 let dir=Math.sign(leg.to-leg.from);
 if(loop&&Math.abs(leg.to-leg.from)>n/2)dir*=-1;
 const at=i=>names[loop?(i+n)%n:i];
 const start=near?a.slice(0,-2):a;
 const index=names.indexOf(start);
 if(index<0||!dir||(b&&at(index+dir)!==b))return null;
 let distance=(from-index)*dir;
 if(loop)distance=(distance+n)%n;
 if(distance<0||(distance===0&&b))return null;
 const stops=[start];
 if(distance>3)stops.push(at(index+dir),'…',at(from));
 else for(let k=1;k<=distance;k++)stops.push(at(index+dir*k));
 return {stops,near};
}
