"""List touch/wheel/scroll listeners (with passive flag) on the chat scroller, its ancestors, document
and window. Non-passive touchstart/touchmove/wheel make scrolling wait on the main thread."""
import asyncio, json, urllib.request
import websockets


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

        expr = '''(() => { const els=[...document.querySelectorAll('*')].filter(e=>{const s=getComputedStyle(e); return /(auto|scroll)/.test(s.overflowY) && e.scrollHeight>e.clientHeight+20 && e.clientHeight>200;});
          const sc = els.sort((a,b)=>b.clientHeight-a.clientHeight)[0]; const chain=[]; for(let e=sc;e;e=e.parentElement) chain.push(e); chain.push(document, window); window.__chain=chain;
          return chain.length + ' scroller=' + (sc && ((sc.getAttribute('data-slot')||'') + '.' + String(sc.className).slice(0,50))); })()'''
        print((await call('Runtime.evaluate', expression=expr, returnByValue=True))['result']['value'])
        cnt = (await call('Runtime.evaluate', expression='window.__chain.length', returnByValue=True))['result']['value']
        for i in range(cnt):
            obj = (await call('Runtime.evaluate', expression=f'window.__chain[{i}]'))['result']
            ls = (await call('DOMDebugger.getEventListeners', objectId=obj['objectId']))['listeners']
            ls = [l for l in ls if l['type'] in ('touchstart', 'touchmove', 'wheel', 'mousewheel', 'scroll', 'pointermove')]
            if ls:
                desc = obj.get('description', '')[:60]
                for l in ls:
                    print(f"{i:2} {desc:60} {l['type']:10} passive={l['passive']} {l.get('scriptId')}:{l.get('lineNumber')}")


asyncio.run(main())
