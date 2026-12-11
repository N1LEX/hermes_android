"""CPU profile the page for N seconds; print self time by function and by script URL.
Usage: cpu_profile.py [seconds]"""
import asyncio, collections, json, sys, urllib.request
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

        await call('Profiler.enable')
        await call('Profiler.setSamplingInterval', interval=1000)
        await call('Profiler.start')
        await asyncio.sleep(SECS)
        prof = (await call('Profiler.stop'))['profile']
        nodes = {nd['id']: nd for nd in prof['nodes']}
        deltas = prof['timeDeltas']
        counts = collections.Counter(prof['samples'])
        total = sum(deltas) / 1000
        by_fn, by_url = collections.Counter(), collections.Counter()
        per_sample = total / max(1, len(prof['samples']))
        for nid, c in counts.items():
            cf = nodes[nid]['callFrame']
            name = cf['functionName'] or '(anon)'
            url = cf['url'].rsplit('/', 1)[-1] or cf['url'] or '-'
            by_fn[f"{name} @{url}:{cf['lineNumber']}"] += c * per_sample
            by_url[url] += c * per_sample
        print(f'total {total:.0f} ms over {SECS:.0f}s')
        print('-- by script')
        for k, v in by_url.most_common(8):
            print(f'{v:8.0f} ms  {k}')
        print('-- by function (self)')
        for k, v in by_fn.most_common(18):
            print(f'{v:8.0f} ms  {k[:110]}')


asyncio.run(main())
