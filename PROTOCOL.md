# Bert's LAN Speed – wire protocol (v1)

Every app (Windows, Android, Python agent) speaks the same protocol, so any device can test against any other.

| Purpose   | Transport | Port  |
|-----------|-----------|-------|
| Discovery | UDP       | 47800 |
| Testing   | TCP       | 47801 |

All control messages are UTF-8 JSON. The `app` field is always `"berts-lan-speed"`, and `v` is `1`.
Receivers ignore anything else, including their own messages (matched by `id`).

## 1. Discovery (UDP 47800)

### Beacon
Every running app sends a beacon every 2 seconds to `255.255.255.255:47800` and to the directed broadcast
address of each active IPv4 interface (e.g. `192.168.1.255`). It also sends a beacon straight back
(unicast) to anyone who sends a probe.

```json
{
  "app": "berts-lan-speed", "v": 1, "type": "beacon",
  "id": "8d1f…",             // random per install
  "name": "OFFICE-PC",
  "platform": "windows",     // windows | android | linux
  "port": 47801,             // TCP test port
  "appVersion": "1.0.0",
  "linkType": "ethernet",    // ethernet | wifi | other | unknown
  "linkMbps": 1000,          // negotiated link speed, 0 = unknown
  "linkDesc": "Intel(R) Ethernet I219-V"   // free text, e.g. "Wi-Fi 5 GHz · -54 dBm"
}
```

The beacon's source IP is the device's address. A device is removed from the list after 8 seconds without a beacon.

### Probe
When an app starts, or the user presses Refresh, it broadcasts:

```json
{ "app": "berts-lan-speed", "v": 1, "type": "probe", "id": "…" }
```

Everyone who receives it unicasts a beacon back to the probe's source IP:port.

## 2. Tests (TCP 47801)

The client opens a TCP connection (with `TCP_NODELAY`) and sends **one header line**: JSON ending in `\n`
(max 1024 bytes). The server reads the header byte by byte, so nothing after the `\n` gets swallowed.

| `cmd`      | Extra fields          | Behaviour |
|------------|-----------------------|-----------|
| `info`     | –                     | Server writes its beacon JSON + `\n` and closes. Used for "Add by IP". |
| `echo`     | –                     | Server echoes every byte back as soon as it arrives, until the client closes. The client sends 1 byte and times the reply = latency. |
| `download` | `"seconds": 1–60`     | Server streams bulk data for `seconds`, then closes. The client counts the bytes. |
| `upload`   | `"seconds": 1–60`     | The client streams bulk data for `seconds` and then shuts down its send side. The server counts the bytes until EOF, then writes `{"bytes":N,"ms":M}\n` and closes. |

Parallel streams = the client opens N connections with the same header at the same time, then adds the results together.

Throughput (Mbps) = `bytes * 8 / ms / 1000`.

## 3. Verdict rules (same in every client)

Given download `d`, upload `u` (Mbps), and both ends' `linkType`/`linkMbps`:

1. `max(d,u)` between 80 and 100 → **100 Mbps cap**. If both ends report a link of 1000 Mbps or more, the bottleneck is *between* them (switch uplink, patch lead, wall cable).
2. Both ends wired and `max(d,u)` ≥ 850 → **healthy gigabit**. If it's ≥ 2000 → multi-gig.
3. Either end on Wi-Fi → **Wi-Fi limited**: the result depends on signal and band.
4. `min(d,u) < 0.5 * max(d,u)` → **asymmetric** (possible duplex mismatch, or a one-sided Wi-Fi problem).
5. Both ends wired and `max(d,u)` < 80 → **slow wired path** (bad cable, duplex mismatch, or a faulty or overloaded switch).
6. Average latency > 5 ms on a wired-only path → **high latency** warning.
