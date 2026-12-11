"""CPU profile while scrolling the chat with adb swipes. Usage: scroll_profile.py [swipes] [up|down]"""
import asyncio, collections, json, subprocess, sys, urllib.request
import websockets

SWIPES = int(sys.argv[1]) if len(sys.argv) > 1 else 6
UP = (sys.argv[2] if len(sys.argv) > 2 else 'up') == 'up'
ADB = '/opt/android-sdk/platform-tools/adb'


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
        pick = lambda r: {m['name']: m['value'] for m in r['metrics']}
        a = pick(await call('Performance.getMetrics'))
        await call('Profiler.enable')
        await call('Profiler.setSamplingInterval', interval=1000)
        await call('Profiler.start')
        y1, y2 = (900, 1700) if UP else (1700, 900)
        for _ in range(SWIPES):
            await asyncio.to_thread(subprocess.run, [ADB, 'shell', 'input', 'swipe', '540', str(y1), '540', str(y2), '250'])
            await asyncio.sleep(0.3)
        await asyncio.sleep(1)
        prof = (await call('Profiler.stop'))['profile']
        b = pick(await call('Performance.getMetrics'))
        for k in ('LayoutCount', 'RecalcStyleCount', 'LayoutDuration', 'RecalcStyleDuration', 'ScriptDuration', 'TaskDuration'):
            print(f'{k}: {b[k] - a[k]:.3f}')
        nodes = {nd['id']: nd for nd in prof['nodes']}
        total = sum(prof['timeDeltas']) / 1000
        per = total / max(1, len(prof['samples']))
        by_fn, by_url = collections.Counter(), collections.Counter()
        for nid, c in collections.Counter(prof['samples']).items():
            cf = nodes[nid]['callFrame']
            url = cf['url'].rsplit('/', 1)[-1] or '-'
            by_fn[f"{cf['functionName'] or '(anon)'} @{url}:{cf['lineNumber']}"] += c * per
            by_url[url] += c * per
        print(f'profile {total:.0f} ms')
        for k, v in by_url.most_common(6):
            print(f'{v:8.0f} ms  {k}')
        for k, v in by_fn.most_common(16):
            print(f'{v:8.0f} ms  {k[:110]}')


asyncio.run(main())
