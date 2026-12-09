using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text;

namespace BertsLanSpeed.Core;

/// <summary>Answers info / echo / download / upload requests from other devices (TCP 47801).</summary>
public sealed class TestServer : IDisposable
{
    public event Action<string>? Activity;
    public string Status { get; private set; } = "";
    public bool Running { get; private set; }

    private TcpListener? _listener;
    private readonly CancellationTokenSource _cts = new();

    public void Start()
    {
        try
        {
            _listener = new TcpListener(IPAddress.Any, Proto.TcpPort);
            _listener.Start(16);
            Running = true;
            Status = $"Test server listening on TCP {Proto.TcpPort}";
            _ = Task.Run(AcceptLoop);
        }
        catch (SocketException ex)
        {
            Running = false;
            Status = $"Test server could not start on TCP {Proto.TcpPort}: {ex.Message}";
        }
    }

    private async Task AcceptLoop()
    {
        while (!_cts.IsCancellationRequested && _listener != null)
        {
            TcpClient c;
            try { c = await _listener.AcceptTcpClientAsync(_cts.Token); }
            catch { break; }
            _ = Task.Run(() => Handle(c));
        }
    }

    private async Task Handle(TcpClient client)
    {
        using var _ = client;
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(_cts.Token);
        cts.CancelAfter(TimeSpan.FromSeconds(120));
        var ct = cts.Token;
        string who = (client.Client.RemoteEndPoint as IPEndPoint)?.Address.MapToIPv4().ToString() ?? "?";
        try
        {
            client.NoDelay = true;
            var s = client.GetStream();
            var header = await ReadHeader(s, ct);
            if (header == null) return;
            int secs = Math.Clamp(header.Seconds, 1, 60);

            switch (header.Cmd)
            {
                case "info":
                {
                    var localIp = (client.Client.LocalEndPoint as IPEndPoint)?.Address;
                    var beacon = DiscoveryService.BuildBeacon(LinkInfo.ForLocalIp(localIp));
                    await s.WriteAsync(Proto.EncodeLine(beacon), ct);
                    break;
                }
                case "echo":
                {
                    Activity?.Invoke($"Latency test from {who}");
                    var buf = new byte[4096];
                    int n;
                    while ((n = await s.ReadAsync(buf, ct)) > 0)
                        await s.WriteAsync(buf.AsMemory(0, n), ct);
                    break;
                }
                case "download":
                {
                    Activity?.Invoke($"Sending data to {who} ({secs}s)");
                    var payload = Proto.Payload;
                    var sw = Stopwatch.StartNew();
                    while (sw.Elapsed.TotalSeconds < secs)
                        await s.WriteAsync(payload, ct);
                    client.Client.Shutdown(SocketShutdown.Send);
                    break;
                }
                case "upload":
                {
                    Activity?.Invoke($"Receiving data from {who} ({secs}s)");
                    var buf = new byte[Proto.ChunkSize];
                    long total = 0;
                    var sw = Stopwatch.StartNew();
                    int n;
                    while ((n = await s.ReadAsync(buf, ct)) > 0)
                        total += n;
                    var reply = new UploadReply { Bytes = total, Ms = Math.Max(1, sw.ElapsedMilliseconds) };
                    await s.WriteAsync(Proto.EncodeLine(reply), ct);
                    break;
                }
            }
        }
        catch { /* client went away or timed out */ }
        finally
        {
            Activity?.Invoke("");
        }
    }

    /// <summary>Reads one JSON line byte-by-byte so no payload bytes are consumed.</summary>
    public static async Task<TestHeader?> ReadHeader(Stream s, CancellationToken ct)
    {
        var bytes = new List<byte>(128);
        var one = new byte[1];
        while (bytes.Count < 1024)
        {
            int n = await s.ReadAsync(one, ct);
            if (n == 0) break;
            if (one[0] == (byte)'\n') break;
            bytes.Add(one[0]);
        }
        return Proto.Decode<TestHeader>(bytes.ToArray());
    }

    /// <summary>Reads a single "\n"-terminated line (used by the client for replies).</summary>
    public static async Task<string> ReadLine(Stream s, CancellationToken ct)
    {
        var bytes = new List<byte>(256);
        var one = new byte[1];
        while (bytes.Count < 8192)
        {
            int n = await s.ReadAsync(one, ct);
            if (n == 0 || one[0] == (byte)'\n') break;
            bytes.Add(one[0]);
        }
        return Encoding.UTF8.GetString(bytes.ToArray());
    }

    public void Dispose()
    {
        _cts.Cancel();
        try { _listener?.Stop(); } catch { }
    }
}
