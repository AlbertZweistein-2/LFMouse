#!/usr/bin/env python3
"""LFMouse cable mode: turns data from the phone into mouse and key events on macOS.

Only reachable from this computer (127.0.0.1 + adb reverse). Start: python3 server.py
Bluetooth mode does not need this program.
"""
import base64, ctypes, hashlib, json, socketserver, struct, subprocess, sys, threading, time
from ctypes import c_bool, c_double, c_int32, c_int64, c_uint32, c_void_p

PORT = 8765
HOSTS = {f'localhost:{PORT}', f'127.0.0.1:{PORT}'}
DRY = '--dry-run' in sys.argv  # only print, do not move the pointer


class Point(ctypes.Structure):
    _fields_ = [('x', c_double), ('y', c_double)]


class Size(ctypes.Structure):
    _fields_ = [('w', c_double), ('h', c_double)]


class Rect(ctypes.Structure):
    _fields_ = [('o', Point), ('s', Size)]


Q = ctypes.CDLL('/System/Library/Frameworks/ApplicationServices.framework/ApplicationServices')


def sig(name, res, *args):
    f = getattr(Q, name)
    f.restype, f.argtypes = res, list(args)
    return f


AXIsProcessTrusted = sig('AXIsProcessTrusted', c_bool)
EventCreate = sig('CGEventCreate', c_void_p, c_void_p)
EventGetLocation = sig('CGEventGetLocation', Point, c_void_p)
MouseEvent = sig('CGEventCreateMouseEvent', c_void_p, c_void_p, c_uint32, Point, c_uint32)
ScrollEvent = sig('CGEventCreateScrollWheelEvent2', c_void_p, c_void_p, c_uint32, c_uint32, c_int32, c_int32, c_int32)
SetInt = sig('CGEventSetIntegerValueField', None, c_void_p, c_uint32, c_int64)
Post = sig('CGEventPost', None, c_uint32, c_void_p)
Release = sig('CFRelease', None, c_void_p)
DisplayBounds = sig('CGDisplayBounds', Rect, c_uint32)
ActiveDisplays = sig('CGGetActiveDisplayList', c_int32, c_uint32, c_void_p, c_void_p)


KeyEvent = sig('CGEventCreateKeyboardEvent', c_void_p, c_void_p, ctypes.c_uint16, c_bool)
GetFlags = sig('CGEventGetFlags', ctypes.c_uint64, c_void_p)
SetFlags = sig('CGEventSetFlags', None, c_void_p, ctypes.c_uint64)

# USB HID code -> macOS key code. Only these keys are accepted.
KEYS = {**dict(zip(range(0x04, 0x1E), [0, 11, 8, 2, 14, 3, 5, 4, 34, 38, 40, 37, 46, 45, 31, 35, 12, 15, 1, 17, 32, 9, 13, 7, 16, 6])),
        **dict(zip(range(0x1E, 0x28), [18, 19, 20, 21, 23, 22, 26, 28, 25, 29])),
        0x28: 36, 0x29: 53, 0x2B: 48, 0x2C: 49,
        **dict(zip(range(0x3A, 0x46), [122, 120, 99, 118, 96, 97, 98, 100, 101, 109, 103, 111])),
        **dict(zip(range(0x54, 0x64), [75, 67, 78, 69, 76, 83, 84, 85, 86, 87, 88, 89, 91, 92, 82, 65]))}


class Mouse:
    def __init__(self):
        self.lock = threading.Lock()
        self.down = {'l': False, 'r': False, 'm': False}
        self.keys = set()
        self.rx = self.ry = 0.0
        self.last_click = ('', 0.0, 0)

    def pos(self):
        e = EventCreate(None)
        p = EventGetLocation(e)
        Release(e)
        return p

    @staticmethod
    def clamp(old, new):
        ids, n = (c_uint32 * 16)(), c_uint32()
        ActiveDisplays(16, ids, ctypes.byref(n))
        rects = [DisplayBounds(ids[i]) for i in range(n.value)]
        inside = lambda r, p: r.o.x <= p.x < r.o.x + r.s.w and r.o.y <= p.y < r.o.y + r.s.h
        if not rects or any(inside(r, new) for r in rects):
            return new
        r = next((r for r in rects if inside(r, old)), rects[0])
        return Point(min(max(new.x, r.o.x), r.o.x + r.s.w - 1), min(max(new.y, r.o.y), r.o.y + r.s.h - 1))

    def post(self, kind, p, button, dx=0, dy=0, clicks=None):
        e = MouseEvent(None, kind, p, button)
        SetInt(e, 4, dx)  # games read these deltas while turning the camera
        SetInt(e, 5, dy)
        if clicks is not None:
            SetInt(e, 1, clicks)
        Post(0, e)
        Release(e)

    def move(self, dx, dy):
        with self.lock:
            self.rx += dx
            self.ry += dy
            ix, iy = int(self.rx), int(self.ry)
            if not (ix or iy):
                return
            self.rx -= ix
            self.ry -= iy
            old = self.pos()
            new = self.clamp(old, Point(old.x + ix, old.y + iy))
            kind, button = (7, 1) if self.down['r'] else (6, 0) if self.down['l'] else (27, 2) if self.down['m'] else (5, 0)
            self.post(kind, new, button, ix, iy)

    def button(self, b, down):
        with self.lock:
            if b not in self.down or self.down[b] == down:
                return
            self.down[b] = down
            name, when, count = self.last_click
            if down:
                now = time.time()
                count = count + 1 if name == b and now - when < 0.4 else 1
                self.last_click = (b, now, count)
            self.post({('l', True): 1, ('l', False): 2, ('r', True): 3, ('r', False): 4,
                       ('m', True): 25, ('m', False): 26}[(b, down)],
                      self.pos(), 'lrm'.index(b), clicks=count)

    def scroll(self, lines):
        e = ScrollEvent(None, 1, 1, lines, 0, 0)
        Post(0, e)
        Release(e)

    def key(self, usage, down):
        code = KEYS.get(usage)
        if code is None:
            return
        with self.lock:
            if (usage in self.keys) == down:
                return
            (self.keys.add if down else self.keys.discard)(usage)
            e = KeyEvent(None, code, down)
            if 0x54 <= usage <= 0x63:
                SetFlags(e, GetFlags(e) | 0x200000)  # marks numpad keys
            Post(0, e)
            Release(e)

    def release_all(self):
        for b in ('l', 'r', 'm'):
            self.button(b, False)
        for k in list(self.keys):
            self.key(k, False)


mouse = Mouse()


class Handler(socketserver.StreamRequestHandler):
    disable_nagle_algorithm = True

    def handle(self):
        request = self.rfile.readline(4096).decode('latin1').split()
        headers = {}
        while True:
            line = self.rfile.readline(8192).decode('latin1').strip()
            if not line:
                break
            k, _, v = line.partition(':')
            headers[k.lower()] = v.strip()
        # web pages open in the browser of this Mac must not control the mouse
        if len(request) < 2 or headers.get('host') not in HOSTS:
            return self.reply('403 Forbidden', 'text/plain', b'')
        if request[1] == '/ws':
            if headers.get('origin', '').replace('http://', '', 1) not in HOSTS:
                return self.reply('403 Forbidden', 'text/plain', b'')
            return self.websocket(headers.get('sec-websocket-key', ''))
        self.reply('404 Not Found', 'text/plain', b'')

    def reply(self, status, mime, body):
        self.wfile.write(f'HTTP/1.1 {status}\r\nContent-Type: {mime}\r\nContent-Length: {len(body)}\r\n'
                         'Cache-Control: no-store\r\nConnection: close\r\n\r\n'.encode() + body)

    def send(self, text):
        data = text.encode()
        head = bytes([0x81, len(data)]) if len(data) < 126 else b'\x81\x7e' + struct.pack('>H', len(data))
        self.wfile.write(head + data)

    def websocket(self, key):
        accept = base64.b64encode(hashlib.sha1((key + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11').encode()).digest()).decode()
        self.wfile.write(('HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n'
                          f'Sec-WebSocket-Accept: {accept}\r\n\r\n').encode())
        print('Phone connected', flush=True)
        try:
            while True:
                head = self.rfile.read(2)
                if len(head) < 2 or head[0] & 15 == 8:
                    break
                n = head[1] & 127
                if n == 126:
                    n = struct.unpack('>H', self.rfile.read(2))[0]
                if n > 4096 or not head[1] & 128:
                    break
                mask, data = self.rfile.read(4), self.rfile.read(n)
                if head[0] & 15 == 1:
                    self.message(json.loads(bytes(c ^ mask[i & 3] for i, c in enumerate(data))))
        except (ValueError, KeyError, TypeError, OSError) as e:
            print('Connection closed:', e, flush=True)
        finally:
            if not DRY:
                mouse.release_all()
            print('Phone disconnected', flush=True)

    def message(self, m):
        t = m['t']
        if t == 'ping':
            self.send(json.dumps({'t': 'pong', 'at': m['at']}))
        elif DRY:
            print(m, flush=True)
        elif t == 'm':
            dx, dy = float(m['x']), float(m['y'])
            if abs(dx) < 3000 and abs(dy) < 3000:
                mouse.move(dx, dy)
        elif t == 'b':
            mouse.button(m['b'], bool(m['d']))
        elif t == 'k':
            mouse.key(int(m['k']), bool(m['d']))
        elif t == 's':
            mouse.scroll(max(-20, min(20, int(m['n']))))


class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True


if __name__ == '__main__':
    if not AXIsProcessTrusted():
        print('Note: allow your terminal under System Settings > Privacy & Security > Accessibility, '
              'otherwise the pointer will not move.', flush=True)
    r = subprocess.run(['adb', 'reverse', f'tcp:{PORT}', f'tcp:{PORT}'], capture_output=True, text=True)
    print('Phone found over USB' if r.returncode == 0 else 'adb: ' + r.stderr.strip(), flush=True)
    print('Now open LFMouse on the phone and choose Cable.', flush=True)
    with Server(('127.0.0.1', PORT), Handler) as s:
        try:
            s.serve_forever()
        except KeyboardInterrupt:
            mouse.release_all()
