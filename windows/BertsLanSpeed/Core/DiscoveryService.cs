using System.Net;
using System.Net.Sockets;

namespace BertsLanSpeed.Core;

/// <summary>Broadcasts beacons and listens for other devices running Bert's LAN Speed.</summary>
public sealed class DiscoveryService : IDisposable
{
    public event Action<Msg, IPAddress>? PeerSeen;
    public string Status { get; private set; } = "";

    private UdpClient? _udp;
    private readonly CancellationTokenSource _cts = new();

    public static Msg BuildBeacon(LinkSnapshot link) => new()
    {
        App = Proto.App,
        Type = "beacon",
        Id = AppPaths.DeviceId,
        Name = Environment.MachineName,
        Platform = "windows",
        Port = Proto.TcpPort,
        AppVersion = Proto.AppVersion,
        LinkType = link.Type,
        LinkMbps = link.Mbps,
        LinkDesc = link.Desc,
    };

    public void Start()
    {
        _udp = new UdpClient(AddressFamily.InterNetwork);
        _udp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
        _udp.EnableBroadcast = true;
        try
        {
            _udp.Client.Bind(new IPEndPoint(IPAddress.Any, Proto.UdpPort));
            Status = $"Discovery on UDP {Proto.UdpPort}";
        }
        catch (SocketException)
        {
            // Another copy is running – we can still probe and receive replies on a random port.
            _udp.Client.Bind(new IPEndPoint(IPAddress.Any, 0));
            Status = $"UDP {Proto.UdpPort} busy (another copy running?) – listening for replies only";
        }
        _ = Task.Run(ReceiveLoop);
        _ = Task.Run(BeaconLoop);
        Probe();
    }

    /// <summary>Ask every device to answer straight away.</summary>
    public void Probe()
    {
        var probe = Proto.Encode(new Msg { App = Proto.App, Type = "probe", Id = AppPaths.DeviceId });
        foreach (var target in BroadcastTargets())
            SendTo(probe, target.Address);
    }

    private IEnumerable<(IPAddress Address, LinkSnapshot Link)> BroadcastTargets()
    {
        var ifs = LinkInfo.GetInterfaces();
        yield return (IPAddress.Broadcast, ifs.Count > 0 ? ifs[0].Link : LinkSnapshot.Unknown);
        foreach (var i in ifs.GroupBy(i => i.Broadcast.ToString()).Select(g => g.First()))
            yield return (i.Broadcast, i.Link);
    }

    private void SendTo(byte[] data, IPAddress ip, int port = Proto.UdpPort)
    {
        try { _udp?.Send(data, data.Length, new IPEndPoint(ip, port)); }
        catch { /* interface may have gone away */ }
    }

    private async Task BeaconLoop()
    {
        while (!_cts.IsCancellationRequested)
        {
            try
            {
                // Each subnet gets a beacon describing the adapter on that subnet.
                foreach (var (addr, link) in BroadcastTargets())
                    SendTo(Proto.Encode(BuildBeacon(link)), addr);
            }
            catch { }
            try { await Task.Delay(2000, _cts.Token); } catch { break; }
        }
    }

    private async Task ReceiveLoop()
    {
        while (!_cts.IsCancellationRequested && _udp != null)
        {
            UdpReceiveResult r;
            try { r = await _udp.ReceiveAsync(_cts.Token); }
            catch (OperationCanceledException) { break; }
            catch (ObjectDisposedException) { break; }
            catch (SocketException) { continue; } // e.g. ICMP port unreachable resets
            var m = Proto.Decode<Msg>(r.Buffer);
            if (m == null || m.App != Proto.App || m.Id == AppPaths.DeviceId) continue;

            if (m.Type == "probe")
            {
                var local = LinkSnapshot.Unknown;
                var ifs = LinkInfo.GetInterfaces();
                // Answer with the adapter on the prober's subnet when we can find it.
                var sameNet = ifs.FirstOrDefault(i => SameSubnet(i, r.RemoteEndPoint.Address));
                local = sameNet?.Link ?? (ifs.Count > 0 ? ifs[0].Link : local);
                SendTo(Proto.Encode(BuildBeacon(local)), r.RemoteEndPoint.Address, r.RemoteEndPoint.Port);
            }
            else if (m.Type == "beacon")
            {
                PeerSeen?.Invoke(m, r.RemoteEndPoint.Address);
            }
        }
    }

    private static bool SameSubnet(LocalInterface i, IPAddress other)
    {
        var a = i.Ip.GetAddressBytes();
        var m = i.Mask.GetAddressBytes();
        if (other.IsIPv4MappedToIPv6) other = other.MapToIPv4();
        var o = other.GetAddressBytes();
        if (o.Length != 4) return false;
        for (int k = 0; k < 4; k++)
            if ((a[k] & m[k]) != (o[k] & m[k])) return false;
        return true;
    }

    public void Dispose()
    {
        _cts.Cancel();
        try { _udp?.Dispose(); } catch { }
    }
}
