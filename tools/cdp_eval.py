"""Evaluate a JS expression in the Hermes WebView over CDP and print the result."""
import asyncio, json, sys, urllib.request
import websockets

PORT = 9333


async def main(expr):
    t = next(t for t in json.load(urllib.request.urlopen(f'http://localhost:{PORT}/json')) if t['type'] == 'page')
    async with websockets.connect(t['webSocketDebuggerUrl'], max_size=None) as ws:
        await ws.send(json.dumps({'id': 1, 'method': 'Runtime.evaluate',
                                  'params': {'expression': expr, 'returnByValue': True, 'awaitPromise': True}}))
        while True:
            m = json.loads(await ws.recv())
            if m.get('id') == 1:
                r = m['result']
                print(json.dumps(r.get('result', {}).get('value', r), indent=1, ensure_ascii=False)[:6000])
                return


asyncio.run(main(sys.argv[1] if len(sys.argv) > 1 else sys.stdin.read()))
