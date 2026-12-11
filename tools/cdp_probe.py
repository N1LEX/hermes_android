"""CDP driver for the Hermes WebView on the emulator: inject the debug session, open /, log errors."""
import asyncio, json, sys, time, urllib.request
import websockets

D = json.load(open('/root/.hermes/cache/scratch/debug-session.json'))
PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 9333
WAIT = float(sys.argv[2]) if len(sys.argv) > 2 else 40
SET_COOKIES = '--no-cookies' not in sys.argv


async def main():
    targets = json.load(urllib.request.urlopen(f'http://localhost:{PORT}/json'))
    page = next(t for t in targets if t['type'] == 'page')
    async with websockets.connect(page['webSocketDebuggerUrl'], max_size=None) as ws:
        n = 0

        async def call(method, **params):
            nonlocal n
            n += 1
            await ws.send(json.dumps({'id': n, 'method': method, 'params': params}))
            return n

        for dom in ('Runtime', 'Log', 'Network', 'Page'):
            await call(f'{dom}.enable')
        if SET_COOKIES:
            gw = D['gw']
            for name, val in ((f'__Host-hermes_session_at_{gw}', D['at']), (f'__Host-hermes_session_rt_{gw}', D['rt']),
                              (f'__Host-hermes_session_provider_{gw}', 'basic'), (f'__Host-hermes_webapp_signin_{gw}', D['signin'])):
                await call('Network.setCookie', name=name, value=val, url='https://hermes.kvnx.io/', secure=True,
                           httpOnly=True, sameSite='Lax', path='/', expires=time.time() + 86400 * 7)
            await call('Page.navigate', url=__import__('os').environ.get('TARGET_URL', 'https://hermes.kvnx.io/'))
        end = time.time() + WAIT
        while time.time() < end:
            try:
                msg = json.loads(await asyncio.wait_for(ws.recv(), timeout=end - time.time()))
            except asyncio.TimeoutError:
                break
            m, p = msg.get('method'), msg.get('params', {})
            if m == 'Runtime.exceptionThrown':
                d = p['exceptionDetails']
                print('EXC', d.get('text'), (d.get('exception') or {}).get('description', '')[:600])
            elif m == 'Runtime.consoleAPICalled' and p['type'] in ('error', 'warning', 'warn'):
                print('CONSOLE', p['type'], ' '.join(str(a.get('value', a.get('description', '')))[:300] for a in p['args']))
            elif m == 'Log.entryAdded' and p['entry']['level'] in ('error', 'warning'):
                e = p['entry']
                print('LOG', e['level'], e.get('source'), e['text'][:300], e.get('url', '')[:120])
            elif m == 'Network.loadingFailed':
                print('NETFAIL', p.get('errorText'), p.get('blockedReason'), p.get('corsErrorStatus'))
            elif m == 'Network.responseReceived' and p['response']['status'] >= 400:
                print('HTTP', p['response']['status'], p['response']['url'][:150])
            elif m == 'Network.webSocketClosed':
                print('WS closed', p)
            elif m == 'Network.webSocketCreated':
                print('WS open', p['url'][:120])
            elif m == 'Page.frameNavigated' and not p['frame'].get('parentId'):
                print('NAV', p['frame']['url'])
        await call('Runtime.evaluate', expression="JSON.stringify({href:location.href,title:document.title,"
                   "html:document.documentElement.outerHTML.length,body:document.body&&document.body.innerText.slice(0,400),"
                   "shell:document.documentElement.dataset.shell,theme:(document.querySelector('meta[name=theme-color]')||{}).content,"
                   "w:innerWidth,h:innerHeight,ua:navigator.userAgent})", returnByValue=True)
        while True:
            msg = json.loads(await ws.recv())
            if msg.get('id') == n:
                print('STATE', msg['result']['result'].get('value'))
                break


asyncio.run(main())
