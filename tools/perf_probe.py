"""Page cost probe: mutation rate, and Performance metrics deltas over N seconds of idle.
Usage: perf_probe.py [seconds]"""
import asyncio, json, sys, urllib.request
import websockets

SECS = float(sys.argv[1]) if len(sys.argv) > 1 else 5


async def main():
    t = next(t for t in json.load(urllib.request.urlopen('http://localhost:9333/json')) if t['type'] == 'page')
    async with websockets.connect(t['webSocketDebuggerUrl'], max_size=None) as ws:
        n = 0

        async def call(method, **params):
            nonlocal n
            n += 1
            await ws.send(json.dumps({'id': n, 'method': method, 'params': params}))
            while True:
                m = json.loads(await ws.recv())
                if m.get('id') == n:
                    return m.get('result', m)

        await call('Performance.enable')
        await call('Runtime.evaluate', expression='''(() => { window.__mut = {n:0, attrs:{}};
          new MutationObserver(l => { for (const r of l) { window.__mut.n++; const k = r.type + ':' + (r.attributeName||'') + ':' + (r.target.getAttribute && (r.target.getAttribute('data-slot') || r.target.tagName));
            window.__mut.attrs[k] = (window.__mut.attrs[k]||0)+1; } }).observe(document.documentElement, {subtree:true, childList:true, attributes:true, characterData:true}); })()''')

        def pick(r):
            return {m['name']: m['value'] for m in r['metrics']}
        a = pick(await call('Performance.getMetrics'))
        await asyncio.sleep(SECS)
        b = pick(await call('Performance.getMetrics'))
        for k in ('LayoutCount', 'RecalcStyleCount', 'LayoutDuration', 'RecalcStyleDuration', 'ScriptDuration', 'TaskDuration'):
            print(f'{k}: {b[k] - a[k]:.3f} /{SECS:.0f}s')
        r = await call('Runtime.evaluate', expression='JSON.stringify({n: __mut.n, top: Object.entries(__mut.attrs).sort((x,y)=>y[1]-x[1]).slice(0,8)})', returnByValue=True)
        print(r['result']['value'])


asyncio.run(main())
