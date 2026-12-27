(() => {
  const call = message => window.webkit.messageHandlers.rail.postMessage(message);
  window.fetch = async (path, options = {}) => {
    const url = new URL(path, 'https://train-analyzer.tacurry.workers.dev/');
    if ((options.method || 'GET') !== 'GET' || url.origin !== 'https://train-analyzer.tacurry.workers.dev') {
      throw new TypeError('Unsupported request');
    }
    const signal = options.signal;
    if (signal?.aborted) throw new DOMException('Cancelled','AbortError');
    const result = await call({path:url.pathname + url.search});
    if (signal?.aborted) throw new DOMException('Cancelled','AbortError');
    let body=result.body;
    if(result.status===200 && window.recordCalls && ['/api/departures','/api/station'].includes(url.pathname)){
      body=JSON.stringify(window.recordCalls(url,JSON.parse(body)));
    }
    return new Response(body, {status:result.status,headers:{'content-type':'application/json'}});
  };
  window.trainPreview = (b) => {
    const key = b ? b.line.id + '/' + b.line.stops[b.from][0] + '/' + b.dir : '';
    return call({action:'preview', key});
  };
  const preview = () => window.trainPreview();
  document.querySelector('#widgets').addEventListener('click',e=>{
    e.stopImmediatePropagation();
    preview();
  },true);
  const notice = document.querySelector('#notifications .body');
  const alarm = document.createElement('button');
  alarm.textContent='駅を選んで発車5分前に通知';
  alarm.className='outline';
  alarm.onclick=preview;
  notice.prepend(alarm);
  document.querySelector('#widgetHelp .body').replaceChildren(alarm.cloneNode(true));
  document.querySelector('#widgetHelp .body button').onclick=preview;
  if (!AbortSignal.timeout) AbortSignal.timeout = ms => {
    const controller = new AbortController();
    setTimeout(()=>controller.abort(), ms);
    return controller.signal;
  };
})();
