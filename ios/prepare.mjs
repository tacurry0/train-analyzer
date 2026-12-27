import {readFileSync as read, writeFileSync as write, mkdirSync} from 'node:fs';
import {execFileSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';
process.chdir(fileURLToPath(new URL('..',import.meta.url)));
const source = f => read(f,'utf8');
const change = (str,from,to) => {
  if(!str.includes(from))throw Error('Unexpected guide layout: '+from);
  return str.replace(from,()=>to);
};
let route = source('dist/route.js');
route = change(route,"else action('Android 版の通知・ウィジェット',()=>$('widgetHelp').showModal());",
  "else action('発車通知・ウィジェット',()=>window.trainPreview(b));");
route = change(route,"list.replaceChildren(...nodes);fitBoard();",
  "if(seen.some(b=>b.data?.legacy))nodes.push(el('p','区間データのため、一部の便は表示されません。','empty'));list.replaceChildren(...nodes);fitBoard();");
const bundle = execFileSync('npx',['--yes','esbuild@0.25.12','--bundle','--target=safari17','--format=iife','--sourcefile=route.js','--log-level=warning'],
    {cwd:'dist',input:route,encoding:'utf8'});
const css = ['chuo','route'].map(k=>source('dist/'+k+'.css')).join('\n') +
  '\n#push,#pushState,#pushTest,#notify,#install{display:none!important}input,select{font-size:16px!important}body{touch-action:manipulation}';
let html = source('dist/route.html')
  .replace(/<meta http-equiv="Content-Security-Policy".*?>/,'<meta http-equiv="Content-Security-Policy" content="default-src \'none\'; img-src data:; style-src \'unsafe-inline\'; script-src \'unsafe-inline\'; base-uri \'none\'; form-action \'none\'">')
  .replace(/<link rel="manifest".*?(?=\n)/,()=>'<style>'+css+'</style>')
  .replace('src="train192.png"','src="data:image/png;base64,'+source('dist/train192.png.b64').trim()+'"');
html = change(html,'<script type="module" src="./route.js"></script>',
   '<script>'+[source('ios/bridge.js'),bundle].join('\n').replace(/<\/script/ig,'<\\/script')+'</script>');
mkdirSync('ios/Generated',{recursive:true});
write('ios/Generated/Guide.html',html);
write('ios/Generated/icon.png',Buffer.from(source('dist/train512.png.b64'),'base64'));
