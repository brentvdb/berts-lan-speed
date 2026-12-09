using System.ComponentModel;
using BertsLanSpeed.Core;

namespace BertsLanSpeed.Models;

/// <summary>A device running Bert's LAN Speed, as seen from this PC.</summary>
public sealed class Peer : INotifyPropertyChanged
{
    public event PropertyChangedEventHandler? PropertyChanged;

    public string Id { get; private set; } = "";
    public string Ip { get; private set; } = "";
    public string Name { get; private set; } = "";
    public string Platform { get; private set; } = "";
    public int Port { get; private set; } = Proto.TcpPort;
    public string LinkType { get; private set; } = "unknown";
    public int LinkMbps { get; private set; }
    public string LinkDesc { get; private set; } = "";
    public DateTime LastSeen { get; private set; } = DateTime.Now;
    public bool IsManual { get; init; }

    public string Key => $"{Id}|{Ip}";

    public string Glyph => Platform switch
    {
        "windows" => "🖥",
        "android" => "📱",
        "linux" => "🐧",
        _ => "❔",
    };

    public string Subtitle => $"{Ip} · {Platform}{(IsManual ? " · added by IP" : "")}";

    public string LinkText
    {
        get
        {
            string speed = LinkMbps <= 0 ? "speed unknown"
                : LinkMbps >= 1000 && LinkMbps % 1000 == 0 ? $"{LinkMbps / 1000} Gbps" : $"{LinkMbps} Mbps";
            string type = LinkType switch { "ethernet" => "Ethernet", "wifi" => "Wi-Fi", "other" => "Virtual/other", _ => "Link" };
            return $"{type} · {speed}";
        }
    }

    public string LinkWarning =>
        LinkType == "ethernet" && LinkMbps > 0 && LinkMbps <= 100 ? "⚠ 100 Mbps link" : "";

    public static Peer From(Msg m, string ip, bool manual = false)
    {
        var p = new Peer { IsManual = manual };
        p.Update(m, ip);
        return p;
    }

    public void Update(Msg m, string ip)
    {
        Id = m.Id ?? ip;
        Ip = ip;
        Name = string.IsNullOrWhiteSpace(m.Name) ? ip : m.Name!;
        Platform = m.Platform ?? "";
        Port = m.Port > 0 ? m.Port : Proto.TcpPort;
        LinkType = m.LinkType ?? "unknown";
        LinkMbps = m.LinkMbps;
        LinkDesc = m.LinkDesc ?? "";
        LastSeen = DateTime.Now;
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(null));
    }
}
