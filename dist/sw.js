self.addEventListener('push',event=>{
 event.waitUntil((async()=>{
  let data={};try{data=event.data.json()}catch{}
  const expired=!data.until||Date.now()>=data.until;
  if(expired)return;
  const late=data.severity==='late';
  await self.registration.showNotification(expired?'Train Analyzer｜情報更新':data.title,{
   body:expired?'最新の運行情報をアプリでご確認ください。':data.body,
   icon:'./train512.png',
   badge:'./train192.png',
   tag:'itsumo-'+(data.id||'delay'),
   renotify:true,
   timestamp:Date.now(),
   vibrate:late?[220,110,220]:[120],
   actions:[{action:'open',title:'経路を見る'}],
   data:{url:data.url||'./route.html'}
  });
  try{await self.navigator?.setAppBadge?.(late?1:0)}catch{}
 })());
});
self.addEventListener('notificationclick',event=>{
 event.notification.close();
 const url=event.notification.data?.url||'./route.html';
 event.waitUntil((async()=>{
  try{await self.navigator?.clearAppBadge?.()}catch{}
  const windows=await clients.matchAll({type:'window',includeUncontrolled:true});
  const target=windows.find(w=>w.url.startsWith(self.registration.scope));
  if(target){await target.focus();if('navigate'in target)await target.navigate(url).catch(()=>{});return}
  return clients.openWindow(url);
 })());
});
