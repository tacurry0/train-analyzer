import {readFileSync,readdirSync,writeFileSync} from 'node:fs';
const types={html:'text/html',js:'text/javascript',css:'text/css',png:'image/png',webmanifest:'application/manifest+json'};
const assets={};
for(const f of readdirSync('dist')){
 if(f.startsWith('.'))continue;
 // Binary assets (icons) are kept in Git as .b64 text; decode the name back.
 const name=f.endsWith('.b64')?f.slice(0,-4):f;
 const type=types[name.split('.').pop()];
 if(!type)continue;
 const encoded=f.endsWith('.b64')?readFileSync('dist/'+f,'utf8').trim():readFileSync('dist/'+f).toString('base64');
 assets['/'+name]=[type+(type.startsWith('text/')?'; charset=utf-8':''),encoded];
}
writeFileSync('worker.js',"import {journey} from './cloud/journey.js';\nimport {androidReady,androidConfig,androidAlerts,checkAndroid} from './cloud/android.js';\nimport {railCatalog,railDepartures,stationBoard,trainStops} from './cloud/rail.js';\nimport {subscribe,unsubscribe,testPush,checkSubscriptions} from './cloud/push.js';\nimport {railWidget} from './cloud/widget.js';\nimport {railSummary} from './cloud/summary.js';\nconst assets="+JSON.stringify(assets)+";\n"+readFileSync('handler.js','utf8'));
