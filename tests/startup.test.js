import test from 'node:test';
import assert from 'node:assert/strict';
import {savedChoices} from '../dist/startup.js';

const sample={a:'国分寺',b:'三鷹',via:'',id:'JR-East.ChuoRapid/国分寺/三鷹'};
const old={station:sample.a,last:sample,recent:[{station:sample.a},sample]};
test('初回は路線の先頭駅や見本の経路を選ばない',()=>{
 assert.deepEqual(savedChoices({}),{station:'',last:null,recent:[]});
});
test('旧版の自動表示は起動時と履歴で除外し、元の記録は書き換えない',()=>{
 assert.deepEqual(savedChoices(old),{station:'',last:null,recent:[]});
 assert.equal(old.recent.length,2);
});
test('同じ駅を選び直すと次回起動時に復元する',()=>{
 const picked={stationPicked:true,station:sample.a,last:{...sample,picked:true},recent:old.recent.map(x=>({...x,picked:true}))};
 const restored=savedChoices(picked);
 assert.equal(restored.station,picked.station);
 assert.deepEqual(restored.last,picked.last);
 assert.deepEqual(restored.recent,picked.recent);
});
test('お気に入り、時刻別の起動駅や方面設定を尊重する',()=>{
 assert.equal(savedChoices({...old,stations:['国分寺']}).station,'国分寺');
 assert.equal(savedChoices({...old,routine:{pm:'国分寺'}}).station,'国分寺');
 assert.equal(savedChoices({...old,stationPrefs:{JC:{pin:true}}}).station,'国分寺');
 assert.deepEqual(savedChoices({...old,favorites:[sample]}).last,sample);
});
test('国分寺や三鷹を含む別の経路・駅は保持する',()=>{
 for(const last of [{...sample,b:'渋谷'},{...sample,a:'十条'},{...sample,via:'立川'}]){
  const user={station:'三鷹',last,recent:[last,{station:'三鷹'}]};
  assert.deepEqual(savedChoices(user),user);
 }
});
