"""Capture WebSocket frames (method/id/result timing) and HTTP requests while an action runs.
Usage: ws_trace.py <seconds> <js-to-run-at-start>"""
import asyncio, json, re, sys, urllib.request
import websockets

SECS = float(sys.argv[1])
JS = sys.argv[2] if len(sys.argv) > 2 else ''
QUIET = re.compile(r'ping|heartbeat|roster|pet\.|inbox|profiles\.list|approval\.pending|client\.activity')


async def main():
    t = next(t for t in json.load(urllib.request.urlopen('http://localhost:9333/json')) if t['type'] == 'page')
    async with websockets.connect(t['webSocketDebuggerUrl'], max_size=None) as ws:
        n = 0
        events = []
        pending = {}

        async def send(method, **params):
            nonlocal n
            n += 1
            await ws.send(json.dumps({'id': n, 'method': method, 'params': params}))
            pending[n] = asyncio.get_running_loop().create_future()
            return await pending[n]

        async def reader():
            while True:
                m = json.loads(await ws.recv())
                if 'id' in m and m['id'] in pending:
                    pending.pop(m['id']).set_result(m.get('result', m))
                elif 'method' in m:
                    events.append(m)

        rt = asyncio.create_task(reader())
        await send('Network.enable')
        t0 = (await send('Runtime.evaluate', expression='performance.timeOrigin + performance.now()', returnByValue=True))['result']['value']
        if JS:
            await send('Runtime.evaluate', expression=JS, awaitPromise=True)
        await asyncio.sleep(SECS)
        rt.cancel()
        base = None
        reqid_ts = {}
        for e in events:
            p = e['params']
            ts = p.get('timestamp')
            if ts is None:
                continue
            if base is None:
                base = ts
            ms = (ts - base) * 1000
            if e['method'] in ('Network.webSocketFrameSent', 'Network.webSocketFrameReceived'):
                d = p['response'].get('payloadData', '')
                m = re.search(r'"method":"([^"]+)"', d)
                i = re.search(r'"id":"?([\w-]+)"?', d)
                label = m.group(1) if m else ('result' if '"result"' in d else d[:40])
                if QUIET.search(d[:200]):
                    continue
                arrow = '>' if e['method'].endswith('Sent') else '<'
                print(f'{ms:8.0f} ws{arrow} {label:28} id={i.group(1) if i else "-"} {len(d)}B')
            elif e['method'] == 'Network.requestWillBeSent':
                u = p['request']['url']
                if '/api/' in u:
                    reqid_ts[p['requestId']] = (ms, u.split('/api/', 1)[1][:50])
            elif e['method'] == 'Network.loadingFinished' and p['requestId'] in reqid_ts:
                s, u = reqid_ts.pop(p['requestId'])
                print(f'{s:8.0f} http {u:50} {ms - s:6.0f} ms')


asyncio.run(main())
