export default {
 async fetch(req,env,ctx){
  const path=new URL(req.url).pathname;
  if(path==='/api/v1/journey/evaluate')return journey(req,env);
  if(path==='/api/capabilities')return Response.json({version:4,release:'4.2.2',candidateRows:env.JOURNEY_COMPARISON==='off'?0:2,journey:env.JOURNEY_COMPARISON==='off'?0:1,commute:1,ride:1,history:180,nearby:true,widget:true,station:true,train:true,android:androidReady(env)},{headers:{'Cache-Control':'no-store'}});
  if(path==='/api/android/config'&&req.method==='GET')return androidConfig(req,env);
  if(path==='/api/android/alerts'&&['POST','DELETE'].includes(req.method))return androidAlerts(req,env);
  if(path==='/api/station')return stationBoard(req,env);
  if(path==='/api/train')return trainStops(req,env);
  if(path==='/api/lines')return railCatalog(req,env);
  if(path==='/api/departures')return railDepartures(req,env);
  if(path==='/api/widget')return railWidget(req,env);
  if(path==='/api/summary')return railSummary(req,env);
  if(path==='/api/subscribe'&&req.method==='POST')return subscribe(req,env);
  if(path==='/api/subscribe'&&req.method==='DELETE')return unsubscribe(req,env);
  if(path==='/api/test-push'&&req.method==='POST')return testPush(req,env,ctx);
  if(!['GET','HEAD'].includes(req.method))return new Response(null,{status:405});
  const file=['/','/index.html','/chuo.html'].includes(path)?'/route.html':path;
  if(!Object.hasOwn(assets,file))return new Response('Not found',{status:404});
  const [type,encoded]=assets[file];
  const bytes=Uint8Array.from(atob(encoded),c=>c.charCodeAt(0));
  return new Response(req.method==='HEAD'?null:bytes,{headers:{
   'Content-Type':type,'Cache-Control':'private, no-store','X-Content-Type-Options':'nosniff','Referrer-Policy':'no-referrer'
  }});
 },
 async scheduled(event,env,ctx){ctx.waitUntil(checkSubscriptions(env));ctx.waitUntil(checkAndroid(env))}
};
