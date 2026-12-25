self.addEventListener('push',event=>{
 event.waitUntil((async()=>{
  let data={};try{data=event.data.json()}catch{}
  const expired=!data.until||Date.now()>=data.until;
  await self.registration.showNotification(expired?'いつもの電車｜情報更新':data.title,{
   body:expired?'最新の運行情報をアプリでご確認ください。':data.body,icon:'./train192.png',tag:'itsumo-'+data.id
  });
 })());
});
self.addEventListener('notificationclick',event=>{
 event.notification.close();
 event.waitUntil((async()=>{
  const windows=await clients.matchAll({type:'window',includeUncontrolled:true});
  const target=windows.find(w=>w.url.startsWith(self.registration.scope));
  return target?target.focus():clients.openWindow(self.registration.scope);
 })());
});
