#!/usr/bin/env python3
"""
Bert's LAN Speed - headless agent for Linux / Raspberry Pi / any machine with Python 3.8+.

  python3 bls_agent.py serve                 # be discoverable + act as a test target
  python3 bls_agent.py list                  # list devices found on the network
  python3 bls_agent.py test 192.168.1.20     # run a test against a device
        [--seconds 10] [--streams 4]

Speaks the same protocol as the Windows and Android apps (see PROTOCOL.md). No dependencies.
"""
import argparse, json, os, platform, socket, statistics, threading, time, uuid

APP = "berts-lan-speed"
VER = 1
APP_VERSION = "1.0.0"
UDP_PORT = 47800
TCP_PORT = 47801
CHUNK = 128 * 1024
PAYLOAD = os.urandom(CHUNK)
ID_FILE = os.path.join(os.path.expanduser("~"), ".berts-lan-speed-id")


def device_id():
    try:
        with open(ID_FILE) as f:
            return f.read().strip()
    except OSError:
        i = uuid.uuid4().hex
        try:
            with open(ID_FILE, "w") as f:
                f.write(i)
        except OSError:
            pass
        return i


DEVICE_ID = device_id()


def link_info():
    """Best effort: interface carrying the default route and its speed (Linux sysfs)."""
    try:
        with open("/proc/net/route") as f:
            for line in f.readlines()[1:]:
                p = line.split()
                if p[1] == "00000000":
                    iface = p[0]
                    wifi = os.path.isdir(f"/sys/class/net/{iface}/wireless")
                    mbps = 0
                    try:
                        with open(f"/sys/class/net/{iface}/speed") as s:
                            mbps = max(0, int(s.read().strip()))
                    except (OSError, ValueError):
                        pass
                    return ("wifi" if wifi else "ethernet"), mbps, iface
    except OSError:
        pass
    return "unknown", 0, ""


def beacon():
    lt, mbps, desc = link_info()
    return {"app": APP, "v": VER, "type": "beacon", "id": DEVICE_ID, "name": socket.gethostname(),
            "platform": "linux", "port": TCP_PORT, "appVersion": APP_VERSION,
            "linkType": lt, "linkMbps": mbps, "linkDesc": desc}


def enc(obj):
    return json.dumps(obj, separators=(",", ":")).encode()


# ---------------------------------------------------------------- discovery
class Discovery:
    def __init__(self, announce=True):
        self.announce = announce
        self.peers = {}
        self.lock = threading.Lock()
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        try:
            self.sock.bind(("", UDP_PORT))
        except OSError:
            self.sock.bind(("", 0))
        threading.Thread(target=self._rx, daemon=True).start()
        if announce:
            threading.Thread(target=self._tx, daemon=True).start()

    def send_all(self, obj):
        for addr in ("255.255.255.255",):
            try:
                self.sock.sendto(enc(obj), (addr, UDP_PORT))
            except OSError:
                pass

    def probe(self):
        self.send_all({"app": APP, "v": VER, "type": "probe", "id": DEVICE_ID})

    def _tx(self):
        while True:
            self.send_all(beacon())
            time.sleep(2)

    def _rx(self):
        while True:
            try:
                data, addr = self.sock.recvfrom(4096)
                m = json.loads(data.decode("utf-8"))
            except (OSError, ValueError):
                continue
            if m.get("app") != APP or m.get("id") == DEVICE_ID:
                continue
            if m.get("type") == "probe" and self.announce:
                try:
                    self.sock.sendto(enc(beacon()), addr)
                except OSError:
                    pass
            elif m.get("type") == "beacon":
                m["ip"] = addr[0]
                m["seen"] = time.time()
                with self.lock:
                    self.peers[m["id"]] = m

    def list(self):
        now = time.time()
        with self.lock:
            return [p for p in self.peers.values() if now - p["seen"] < 8]


# ---------------------------------------------------------------- server
def read_header(conn):
    buf = bytearray()
    while len(buf) < 1024:
        b = conn.recv(1)
        if not b:
            break
        if b == b"\n":
            break
        buf += b
    return json.loads(buf.decode("utf-8"))


def handle(conn):
    try:
        conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        conn.settimeout(75)
        h = read_header(conn)
        cmd = h.get("cmd")
        secs = min(60, max(1, int(h.get("seconds", 10))))
        if cmd == "info":
            conn.sendall(enc(beacon()) + b"\n")
        elif cmd == "echo":
            while True:
                d = conn.recv(4096)
                if not d:
                    break
                conn.sendall(d)
        elif cmd == "download":
            end = time.monotonic() + secs
            while time.monotonic() < end:
                conn.sendall(PAYLOAD)
            conn.shutdown(socket.SHUT_WR)
        elif cmd == "upload":
            total, t0 = 0, time.monotonic()
            while True:
                d = conn.recv(CHUNK)
                if not d:
                    break
                total += len(d)
            ms = int((time.monotonic() - t0) * 1000)
            conn.sendall(enc({"bytes": total, "ms": ms}) + b"\n")
    except (OSError, ValueError):
        pass
    finally:
        conn.close()


def serve():
    Discovery(announce=True)
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("", TCP_PORT))
    srv.listen(16)
    b = beacon()
    print(f"Bert's LAN Speed agent '{b['name']}' listening on TCP {TCP_PORT} / UDP {UDP_PORT} "
          f"(link: {b['linkType']} {b['linkMbps']} Mbps). Ctrl+C to stop.")
    while True:
        c, _ = srv.accept()
        threading.Thread(target=handle, args=(c,), daemon=True).start()


# ---------------------------------------------------------------- client
def connect(ip, cmd, seconds=0):
    s = socket.create_connection((ip, TCP_PORT), timeout=5)
    s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    s.settimeout(seconds + 15)
    s.sendall(enc({"cmd": cmd, "seconds": seconds}) + b"\n")
    return s


def info(ip):
    s = connect(ip, "info")
    data = b""
    while not data.endswith(b"\n"):
        d = s.recv(4096)
        if not d:
            break
        data += d
    s.close()
    return json.loads(data.decode())


def ping(ip, count=20):
    s = connect(ip, "echo")
    rtts = []
    for _ in range(count):
        t = time.perf_counter()
        s.sendall(b"p")
        if not s.recv(1):
            break
        rtts.append((time.perf_counter() - t) * 1000)
        time.sleep(0.05)
    s.close()
    return rtts


def download(ip, seconds, streams):
    counts = [0] * streams

    def run(i):
        s = connect(ip, "download", seconds)
        buf = bytearray(CHUNK)
        while True:
            n = s.recv_into(buf)
            if n <= 0:
                break
            counts[i] += n
        s.close()

    t0 = time.monotonic()
    th = [threading.Thread(target=run, args=(i,)) for i in range(streams)]
    [t.start() for t in th]
    [t.join() for t in th]
    return sum(counts) * 8 / ((time.monotonic() - t0) * 1e6)


def upload(ip, seconds, streams):
    res = [None] * streams

    def run(i):
        s = connect(ip, "upload", seconds)
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            s.sendall(PAYLOAD)
        s.shutdown(socket.SHUT_WR)
        data = b""
        while not data.endswith(b"\n"):
            d = s.recv(1024)
            if not d:
                break
            data += d
        s.close()
        res[i] = json.loads(data.decode())

    th = [threading.Thread(target=run, args=(i,)) for i in range(streams)]
    [t.start() for t in th]
    [t.join() for t in th]
    total = sum(r["bytes"] for r in res)
    ms = max(r["ms"] for r in res)
    return total * 8 / ms / 1000


def verdict(d, u, a, b, avg_ms):
    out = []
    mx, mn = max(d, u), min(d, u)
    wired = a.get("linkType") == "ethernet" and b.get("linkType") == "ethernet"
    wifi = "wifi" in (a.get("linkType"), b.get("linkType"))
    if 80 <= mx <= 100:
        if a.get("linkMbps", 0) >= 1000 and b.get("linkMbps", 0) >= 1000:
            out.append("Capped at ~100 Mbps even though both devices link at 1 Gbps: something BETWEEN them "
                       "(switch uplink, patch lead, wall cable) is running at 100 Mbps.")
        else:
            out.append("Capped at ~100 Mbps: a link in the path is running at Fast Ethernet (100 Mbps).")
    elif wired and mx >= 2000:
        out.append("Multi-gig path - healthy.")
    elif wired and mx >= 850:
        out.append("Full gigabit path - healthy.")
    elif wifi:
        out.append("Wi-Fi is in the path: results depend on signal strength, band and channel congestion.")
    elif wired and mx < 80:
        out.append("Slow wired path: check for a damaged cable, a duplex mismatch, or a faulty or overloaded switch.")
    if mx > 0 and mn < 0.5 * mx:
        out.append("Upload and download differ a lot: possible duplex mismatch or a one-sided Wi-Fi problem.")
    if wired and avg_ms > 5:
        out.append(f"Latency is high for a wired LAN ({avg_ms:.1f} ms).")
    return out or ["No obvious problems."]


def cmd_test(ip, seconds, streams):
    me = beacon()
    peer = info(ip)
    print(f"Testing {me['name']} -> {peer['name']} ({ip})")
    print(f"  This device : {me['linkType']} {me['linkMbps']} Mbps")
    print(f"  Peer        : {peer.get('linkType')} {peer.get('linkMbps')} Mbps  {peer.get('linkDesc', '')}")
    r = ping(ip)
    avg = statistics.mean(r) if r else 0
    jit = statistics.mean(abs(r[i] - r[i - 1]) for i in range(1, len(r))) if len(r) > 1 else 0
    print(f"  Latency     : avg {avg:.2f} ms  min {min(r):.2f}  max {max(r):.2f}  jitter {jit:.2f} ms")
    d = download(ip, seconds, streams)
    print(f"  Download    : {d:.1f} Mbps")
    u = upload(ip, seconds, streams)
    print(f"  Upload      : {u:.1f} Mbps")
    for v in verdict(d, u, me, peer, avg):
        print("  -> " + v)


def main():
    ap = argparse.ArgumentParser(description="Bert's LAN Speed headless agent")
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("serve")
    sub.add_parser("list")
    t = sub.add_parser("test")
    t.add_argument("ip")
    t.add_argument("--seconds", type=int, default=10)
    t.add_argument("--streams", type=int, default=1)
    a = ap.parse_args()
    if a.cmd == "serve":
        serve()
    elif a.cmd == "list":
        d = Discovery(announce=False)
        d.probe()
        time.sleep(3)
        for p in d.list():
            print(f"{p['ip']:15}  {p['name']:24} {p['platform']:8} {p.get('linkType')} {p.get('linkMbps')} Mbps")
    else:
        cmd_test(a.ip, a.seconds, a.streams)


if __name__ == "__main__":
    main()
