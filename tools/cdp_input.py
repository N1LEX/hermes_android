"""Send trusted CDP input to the Hermes WebView: key chords and text. Usage:
  cdp_input.py key <key> <code> <vk> [modifiers]   (modifiers: 1 alt, 2 ctrl, 4 meta, 8 shift)
  cdp_input.py text <string>
"""
import asyncio, json, sys, urllib.request
import websockets


async def main(argv):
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
                    return m

        if argv[0] == 'key':
            key, code, vk = argv[1], argv[2], int(argv[3])
            mods = int(argv[4]) if len(argv) > 4 else 0
            for typ in ('rawKeyDown', 'keyUp'):
                await call('Input.dispatchKeyEvent', type=typ, key=key, code=code, windowsVirtualKeyCode=vk,
                           nativeVirtualKeyCode=vk, modifiers=mods)
        elif argv[0] == 'text':
            await call('Input.insertText', text=argv[1])
        print('ok')


asyncio.run(main(sys.argv[1:]))
