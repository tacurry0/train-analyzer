// In 2.2 the initial board and route were also written to recent history.
// Keep the old entries intact, but don't reopen unconfirmed examples.
export const legacyStation='国分寺';
export function savedChoices({station,stationPicked,last=null,recent=[],favorites=[],stations=[],routine={},stationPrefs={}}){
 const sampleRoute=q=>q?.a===legacyStation&&q.b==='三鷹'&&!q.via;
 const keepStation=stations.includes(legacyStation)||[routine.am,routine.pm].includes(legacyStation)||Object.keys(stationPrefs).length>0;
 const keepRoute=favorites.some(sampleRoute);
 return {
  station:station===legacyStation&&!stationPicked&&!keepStation?'':station||'',
  last:sampleRoute(last)&&!last.picked&&!keepRoute?null:last,
  recent:recent.filter(q=>q.picked||(q.station===legacyStation?keepStation:!sampleRoute(q)||keepRoute))
 };
}
