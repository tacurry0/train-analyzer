import test from 'node:test';
import assert from 'node:assert/strict';
import {railBoard,reduceRuns} from '../cloud/rail.js';
import {androidConfig} from '../cloud/android.js';
import {service} from '../dist/jc-data.js';

const now=Date.parse('2026-12-25T07:40:00+09:00');
const id='JR-East.Example',line={id,stops:['A','B','C','D'].map(x=>[x,x])};
const train={'odpt:railway':'odpt.Railway:'+id,'odpt:trainNumber':'A11'};
const raw={...train,'odpt:calendar':'odpt.Calendar:'+service(now).cal,'odpt:trainTimetableObject':[
 {'odpt:departureStation':'s.A','odpt:departureTime':'07:39','odpt:departurePlatformNumber':2},
 {'odpt:arrivalStation':'s.D','odpt:arrivalTime':'07:47','odpt:arrivalPlatformNumber':'3','odpt:departurePlatformNumber':4}
]};
const live={...train,'dc:date':new Date(now).toISOString(),'odpt:fromStation':'s.A','odpt:toStation':'s.D','odpt:delay':180};
const board=(r=raw,l=live)=>railBoard(line,[line],reduceRuns([r],id,service(now)),[l],0,3,now);
test('急行の降車判定と発着番線、所定の到着時刻は遅れと別に保持',()=>{
 const [t]=board().inTransit;
 assert.equal(t.remainingStops,1);
 assert.equal(t.platform,'2');assert.equal(t.destinationPlatform,'3');
 assert.equal(t.arrival,467);assert.equal(t.delay,3);
});
test('出発専用番線を到着番線に流用しない。期限切れ位置は使わない',()=>{
 const copy=structuredClone(raw);
 delete copy['odpt:trainTimetableObject'][1]['odpt:arrivalPlatformNumber'];
 assert.equal(board(copy).inTransit[0].destinationPlatform,undefined);
 assert.equal(board(copy,{...live,'dc:date':new Date(now-400000).toISOString()}).inTransit.length,0);
});
test('並行インストール用もFirebaseのプロジェクトとアプリIDを照合',async()=>{
 const config=(packageName,projectId='sample')=>JSON.stringify({packageName,apiKey:'test',appId:'id',senderId:'s',projectId});
 const env={SUBS:{},FCM_CLIENT:config('old'),FCM_CLIENT_GUIDE:config('guide'),FCM_SERVICE_ACCOUNT:JSON.stringify({project_id:'sample',client_email:'sample',private_key:'fake'})};
 const get=app=>androidConfig(new Request('https://example.org/?app='+app),env);
 assert.equal(get('guide').status,200);assert.equal(get('old').status,200);assert.equal(get('other').status,503);
 env.FCM_CLIENT_GUIDE=config('guide','different');assert.equal(get('guide').status,503);
});
