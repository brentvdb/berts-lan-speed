using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace BertsLanSpeed.Core;

/// <summary>Constants and message types shared with the Android app and Python agent (see PROTOCOL.md).</summary>
public static class Proto
{
    public const string App = "berts-lan-speed";
    public const int Version = 1;
    public const int UdpPort = 47800;
    public const int TcpPort = 47801;
    public const int ChunkSize = 128 * 1024;
    public static readonly string AppVersion =
        typeof(Proto).Assembly.GetName().Version?.ToString(3) ?? "1.0.0";

    public static readonly JsonSerializerOptions Json = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        PropertyNameCaseInsensitive = true,
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
        NumberHandling = JsonNumberHandling.AllowReadingFromString,
    };

    private static readonly Lazy<byte[]> _payload = new(() =>
    {
        var b = new byte[ChunkSize];
        Random.Shared.NextBytes(b);
        return b;
    });
    public static byte[] Payload => _payload.Value;

    public static byte[] Encode<T>(T msg) => Encoding.UTF8.GetBytes(JsonSerializer.Serialize(msg, Json));

    public static byte[] EncodeLine<T>(T msg) => Encoding.UTF8.GetBytes(JsonSerializer.Serialize(msg, Json) + "\n");

    public static T? Decode<T>(ReadOnlySpan<byte> data)
    {
        try { return JsonSerializer.Deserialize<T>(data, Json); }
        catch { return default; }
    }
}

/// <summary>Discovery message: beacon or probe. Also returned by the TCP "info" command.</summary>
public sealed class Msg
{
    public string? App { get; set; }
    public int V { get; set; } = Proto.Version;
    public string? Type { get; set; }
    public string? Id { get; set; }
    public string? Name { get; set; }
    public string? Platform { get; set; }
    public int Port { get; set; }
    public string? AppVersion { get; set; }
    public string? LinkType { get; set; }
    public int LinkMbps { get; set; }
    public string? LinkDesc { get; set; }
}

public sealed class TestHeader
{
    public string Cmd { get; set; } = "";
    public int Seconds { get; set; }
}

public sealed class UploadReply
{
    public long Bytes { get; set; }
    public long Ms { get; set; }
}
