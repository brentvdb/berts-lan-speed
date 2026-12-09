# Bert's LAN Speed

Find every device on your network that's running the app, then test the **real** speed between any two of them. It's like iperf, but with automatic discovery, a live graph and a plain-English diagnosis such as *"both devices link at 1 Gbps, but something between them is running at 100 Mbps"*.

| Platform | Download | Notes |
|---|---|---|
| Windows 10/11 (x64) | `BertsLanSpeed-Setup-x.y.z.exe` | Installer. Adds Start menu and desktop shortcuts, plus a firewall rule |
| Windows 10/11 (x64) | `BertsLanSpeed-Portable-x.y.z.exe` | Single exe that doesn't need installing or .NET. Run it from anywhere |
| Android 7+ (phones & TV boxes) | `BertsLanSpeed-x.y.z.apk` | Sideload |
| Linux / Raspberry Pi | `bls_agent.py` | Headless test target and command-line tester (Python 3, no dependencies) |

Get them from **Releases**, or from the **Actions** tab → latest run → *Artifacts*.

## How to use

1. Open the app on two or more devices on the same network. They find each other within a couple of seconds.
2. Pick a device and press **Run test**. The app measures latency, then download (them → you) and upload (you → them).
3. Read the **Diagnosis**. Every result is saved under **History**, which can be exported to CSV.

Tips:
- To find which part of the network is slow, run the tests in stages: two PCs on the **same switch** first, then across the uplink, then over Wi-Fi.
- Use the **Location label** (e.g. *Lounge*, *Office*) and walk around with a laptop or phone. The History tab then becomes a room-by-room map of your network.
- A result **stuck at about 94 Mbps** almost always means a 100 Mbps link somewhere: a bad patch lead (broken pair), a 10/100 port, or a switch uplink.
- **Parallel streams** (4 or 8) help max out 2.5G/10G links or fast Wi-Fi.
- Headless Pi or server: `python3 bls_agent.py serve` makes it show up in the apps. `python3 bls_agent.py test 192.168.1.20` tests from the command line.

### Firewall
Windows blocks incoming connections by default. The **installer** adds the firewall rule for you. In the **portable** exe, click **🛡 Allow through firewall** in the bottom-right corner once (it asks for admin).

### Devices on another subnet or VLAN
Discovery uses broadcast, which doesn't cross routers. To test across subnets, type the device's IP into **Add a device by IP**.

## How it works
Discovery uses UDP **47800** broadcast beacons and probes. Tests run over TCP **47801**. The full protocol is in [PROTOCOL.md](PROTOCOL.md). Every platform uses the same protocol, so any device can test against any other.

## Building

Everything builds on GitHub Actions (`.github/workflows/build.yml`):
- every push to `main` → artifacts (installer, portable exe, APK)
- pushing a tag like `v1.0.0` → a GitHub Release with all files attached

```
git tag v1.0.0 && git push origin v1.0.0
```

### Local builds
- **Windows:** you need the .NET 8 SDK.
  `dotnet publish windows/BertsLanSpeed/BertsLanSpeed.csproj -c Release -r win-x64 --self-contained -p:PublishSingleFile=true -o publish`
  then compile `windows/installer/BertsLanSpeed.iss` with Inno Setup 6.
- **Android:** open the `android` folder in Android Studio, or run `gradle -p android assembleRelease` (Gradle 8.9 or later, JDK 17).

### Android signing
Without secrets, the APK is signed with the CI runner's debug key. That key changes every run, so you may need to uninstall before installing a newer build. To sign with your own key, add these repo secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.

## Project layout
```
windows/BertsLanSpeed/   WPF (.NET 8) app – Core/ has discovery, test server, test client, verdict
windows/installer/       Inno Setup script
android/                 Kotlin + Jetpack Compose app (core/ mirrors the Windows Core)
agent/bls_agent.py       Python agent for Linux / Pi
art/                     Icons
PROTOCOL.md              Wire protocol shared by all three
```
