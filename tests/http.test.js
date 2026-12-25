import test from 'node:test';
import assert from 'node:assert/strict';
import worker from '../worker.js';
test('移行先の画面とAPI',async()=>{
 const get=path=>worker.fetch(new Request('https://example.org'+path),{});
 assert.match(await (await get('/')).text(),/発車ご案内/);
 for(const path of ['/route.js','/route.css','/connection.js','/network.js','/train192.png','/train512.png'])assert.equal((await get(path)).status,200);
 assert.equal((await get('/api/departures')).status,400);
 assert.equal((await get('/.dev.vars')).status,404);
});
