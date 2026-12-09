using System.Diagnostics;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text.RegularExpressions;

namespace BertsLanSpeed.Core;

public sealed record LinkSnapshot(string Type, int Mbps, string Desc, IPAddress? Ip, string AdapterName)
{
    public string Text => Type switch
    {
        "ethernet" => $"Ethernet · {MbpsText}",
        "wifi" => $"Wi-Fi · {MbpsText}",
        _ => MbpsText,
    };
    public string MbpsText => Mbps <= 0 ? "speed unknown" : Mbps >= 1000 && Mbps % 1000 == 0 ? $"{Mbps / 1000} Gbps" : $"{Mbps} Mbps";
    public static readonly LinkSnapshot Unknown = new("unknown", 0, "", null, "");
}

public sealed record LocalInterface(IPAddress Ip, IPAddress Mask, IPAddress Broadcast, LinkSnapshot Link, bool HasGateway);

/// <summary>Reads local adapter information (type, negotiated speed, Wi-Fi signal).</summary>
public static class LinkInfo
{
    public static List<LocalInterface> GetInterfaces()
    {
        var list = new List<LocalInterface>();
        NetworkInterface[] nics;
        try { nics = NetworkInterface.GetAllNetworkInterfaces(); }
        catch { return list; }

        foreach (var ni in nics)
        {
            if (ni.OperationalStatus != OperationalStatus.Up) continue;
            if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
            IPInterfaceProperties props;
            try { props = ni.GetIPProperties(); } catch { continue; }

            bool hasGw = props.GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork
                                                          && !g.Address.Equals(IPAddress.Any));
            foreach (var ua in props.UnicastAddresses)
            {
                if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                var ipBytes = ua.Address.GetAddressBytes();
                if (ipBytes[0] == 169 && ipBytes[1] == 254) continue; // APIPA
                var mask = ua.IPv4Mask?.GetAddressBytes() ?? new byte[] { 255, 255, 255, 0 };
                var bc = new byte[4];
                for (int i = 0; i < 4; i++) bc[i] = (byte)(ipBytes[i] | ~mask[i]);
                list.Add(new LocalInterface(ua.Address, new IPAddress(mask), new IPAddress(bc), Describe(ni, ua.Address), hasGw));
            }
        }
        // Real LAN adapters (with a gateway) first, then fastest.
        return list.OrderByDescending(i => i.HasGateway).ThenByDescending(i => i.Link.Mbps).ToList();
    }

    public static LinkSnapshot Primary()
    {
        var ifs = GetInterfaces();
        return ifs.Count > 0 ? ifs[0].Link : LinkSnapshot.Unknown;
    }

    public static LinkSnapshot ForLocalIp(IPAddress? ip)
    {
        if (ip == null) return Primary();
        if (ip.IsIPv4MappedToIPv6) ip = ip.MapToIPv4();
        var match = GetInterfaces().FirstOrDefault(i => i.Ip.Equals(ip));
        return match?.Link ?? Primary();
    }

    private static LinkSnapshot Describe(NetworkInterface ni, IPAddress ip)
    {
        string type = ni.NetworkInterfaceType switch
        {
            NetworkInterfaceType.Wireless80211 => "wifi",
            NetworkInterfaceType.Ethernet or NetworkInterfaceType.GigabitEthernet or NetworkInterfaceType.FastEthernetT
                or NetworkInterfaceType.FastEthernetFx or NetworkInterfaceType.Ethernet3Megabit => "ethernet",
            _ => "other",
        };
        // Hyper-V / VPN virtual adapters report as Ethernet; flag them so results aren't misleading.
        string d = ni.Description ?? "";
        if (type == "ethernet" && Regex.IsMatch(d, "Hyper-V|Virtual|VPN|TAP-|WireGuard|ZeroTier|Tailscale", RegexOptions.IgnoreCase))
            type = "other";

        int mbps = 0;
        try { mbps = ni.Speed > 0 ? (int)Math.Min(int.MaxValue, ni.Speed / 1_000_000) : 0; } catch { }

        string desc = d;
        if (type == "wifi")
        {
            var w = WifiDetails();
            if (!string.IsNullOrEmpty(w)) desc = w;
        }
        return new LinkSnapshot(type, mbps, desc, ip, ni.Name);
    }

    private static string _wifiCache = "";
    private static DateTime _wifiCacheTime = DateTime.MinValue;

    /// <summary>"Wi-Fi 5 GHz · 92% · ch 36 · MyNetwork" from netsh (English Windows; best effort).</summary>
    public static string WifiDetails()
    {
        if ((DateTime.UtcNow - _wifiCacheTime).TotalSeconds < 10) return _wifiCache;
        _wifiCacheTime = DateTime.UtcNow;
        try
        {
            var psi = new ProcessStartInfo("netsh", "wlan show interfaces")
            {
                RedirectStandardOutput = true,
                UseShellExecute = false,
                CreateNoWindow = true,
            };
            using var p = Process.Start(psi);
            if (p == null) return _wifiCache;
            string output = p.StandardOutput.ReadToEnd();
            p.WaitForExit(3000);

            string Get(string key)
            {
                var m = Regex.Match(output, @"^\s*" + key + @"\s*:\s*(.+)$", RegexOptions.Multiline | RegexOptions.IgnoreCase);
                return m.Success ? m.Groups[1].Value.Trim() : "";
            }
            var parts = new List<string>();
            var band = Get("Band");
            var radio = Get("Radio type");
            parts.Add(band.Length > 0 ? band : radio);
            var signal = Get("Signal");
            if (signal.Length > 0) parts.Add("signal " + signal);
            var ch = Get("Channel");
            if (ch.Length > 0) parts.Add("ch " + ch);
            var ssid = Get("SSID");
            if (ssid.Length > 0) parts.Add(ssid);
            _wifiCache = string.Join(" · ", parts.Where(s => s.Length > 0));
        }
        catch { _wifiCache = ""; }
        return _wifiCache;
    }
}
