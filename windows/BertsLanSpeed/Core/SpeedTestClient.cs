using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json.Serialization;

namespace BertsLanSpeed.Core;

public sealed record TestProgress(string Phase, double Mbps, double Fraction, double Elapsed);

public sealed class TestOptions
{
    public int Seconds { get; set; } = 10;
    public int Streams { get; set; } = 1;
    public int PingCount { get; set; } = 20;
}

public sealed class TestResult
{
    public DateTime When { get; set; } = DateTime.Now;
    public string Location { get; set; } = "";
    public string LocalName { get; set; } = Environment.MachineName;
    public string LocalLinkType { get; set; } = "";
    public int LocalLinkMbps { get; set; }
    public string LocalLinkDesc { get; set; } = "";
    public string PeerName { get; set; } = "";
    public string PeerIp { get; set; } = "";
    public string PeerPlatform { get; set; } = "";
    public string PeerLinkType { get; set; } = "";
    public int PeerLinkMbps { get; set; }
    public string PeerLinkDesc { get; set; } = "";
    public int Seconds { get; set; }
    public int Streams { get; set; }
    public double PingAvg { get; set; }
    public double PingMin { get; set; }
    public double PingMax { get; set; }
    public double Jitter { get; set; }
    public double DownloadMbps { get; set; }
    public double DownloadMin { get; set; }
    public double UploadMbps { get; set; }
    public double UploadMin { get; set; }
    public List<string> Verdict { get; set; } = new();

    // Display helpers (not saved).
    [JsonIgnore] public string WhenText => When.ToString("yyyy-MM-dd HH:mm");
    [JsonIgnore] public string PathText => $"{LocalName} → {PeerName}";
    [JsonIgnore] public string DownText => $"{DownloadMbps:0.0}";
    [JsonIgnore] public string UpText => $"{UploadMbps:0.0}";
    [JsonIgnore] public string PingText => $"{PingAvg:0.00}";
    [JsonIgnore] public string VerdictText => string.Join(" ", Verdict);
}

public static class SpeedTestClient
{
    public static async Task<Msg?> GetInfoAsync(IPAddress ip, int port, CancellationToken ct)
    {
        using var c = await ConnectAsync(ip, port, new TestHeader { Cmd = "info" }, ct);
        using var t = CancellationTokenSource.CreateLinkedTokenSource(ct);
        t.CancelAfter(5000);
        var line = await TestServer.ReadLine(c.GetStream(), t.Token);
        return Proto.Decode<Msg>(Encoding.UTF8.GetBytes(line));
    }

    private static async Task<TcpClient> ConnectAsync(IPAddress ip, int port, TestHeader header, CancellationToken ct)
    {
        var c = new TcpClient(AddressFamily.InterNetwork) { NoDelay = true };
        try
        {
            using var t = CancellationTokenSource.CreateLinkedTokenSource(ct);
            t.CancelAfter(5000);
            try { await c.ConnectAsync(ip, port, t.Token); }
            catch (OperationCanceledException) when (!ct.IsCancellationRequested)
            {
                throw new TimeoutException($"No answer from {ip}:{port}. Is the app open on that device and allowed through its firewall?");
            }
            await c.GetStream().WriteAsync(Proto.EncodeLine(header), ct);
            return c;
        }
        catch
        {
            c.Dispose();
            throw;
        }
    }

    public static async Task<TestResult> RunAsync(string peerIp, int port, TestOptions opt, string location,
        IProgress<TestProgress> progress, CancellationToken ct)
    {
        var ip = IPAddress.Parse(peerIp);
        var result = new TestResult { PeerIp = peerIp, Seconds = opt.Seconds, Streams = opt.Streams, Location = location };

        // 1. Who is it?
        progress.Report(new TestProgress("Connecting", 0, 0, 0));
        var info = await GetInfoAsync(ip, port, ct)
                   ?? throw new InvalidOperationException("The device answered, but not with Bert's LAN Speed.");
        result.PeerName = info.Name ?? peerIp;
        result.PeerPlatform = info.Platform ?? "";
        result.PeerLinkType = info.LinkType ?? "unknown";
        result.PeerLinkMbps = info.LinkMbps;
        result.PeerLinkDesc = info.LinkDesc ?? "";

        // 2. Latency
        var rtts = new List<double>();
        LinkSnapshot local;
        using (var c = await ConnectAsync(ip, port, new TestHeader { Cmd = "echo" }, ct))
        {
            local = LinkInfo.ForLocalIp((c.Client.LocalEndPoint as IPEndPoint)?.Address);
            var s = c.GetStream();
            var ping = new byte[] { (byte)'p' };
            var reply = new byte[1];
            var sw = new Stopwatch();
            for (int i = 0; i < opt.PingCount; i++)
            {
                using var t = CancellationTokenSource.CreateLinkedTokenSource(ct);
                t.CancelAfter(2000);
                sw.Restart();
                await s.WriteAsync(ping, t.Token);
                int n = await s.ReadAsync(reply, t.Token);
                if (n == 0) break;
                rtts.Add(sw.Elapsed.TotalMilliseconds);
                progress.Report(new TestProgress("Latency", 0, (i + 1.0) / opt.PingCount, 0));
                await Task.Delay(50, ct);
            }
        }
        result.LocalLinkType = local.Type;
        result.LocalLinkMbps = local.Mbps;
        result.LocalLinkDesc = local.Desc;
        if (rtts.Count > 0)
        {
            result.PingAvg = rtts.Average();
            result.PingMin = rtts.Min();
            result.PingMax = rtts.Max();
            result.Jitter = rtts.Count > 1 ? rtts.Zip(rtts.Skip(1), (a, b) => Math.Abs(b - a)).Average() : 0;
        }

        // 3. Download (peer -> us)
        (result.DownloadMbps, result.DownloadMin) = await DownloadAsync(ip, port, opt, progress, ct);

        // 4. Upload (us -> peer)
        (result.UploadMbps, result.UploadMin) = await UploadAsync(ip, port, opt, progress, ct);

        result.Verdict = Verdict.Compute(result);
        progress.Report(new TestProgress("Done", 0, 1, 0));
        return result;
    }

    private static async Task<(double avg, double min)> DownloadAsync(IPAddress ip, int port, TestOptions opt,
        IProgress<TestProgress> progress, CancellationToken ct)
    {
        long total = 0;
        int secs = opt.Seconds;
        var sw = Stopwatch.StartNew();
        var tasks = Enumerable.Range(0, opt.Streams).Select(_ => Task.Run(async () =>
        {
            using var c = await ConnectAsync(ip, port, new TestHeader { Cmd = "download", Seconds = secs }, ct);
            using var t = CancellationTokenSource.CreateLinkedTokenSource(ct);
            t.CancelAfter(TimeSpan.FromSeconds(secs + 15));
            var s = c.GetStream();
            var buf = new byte[Proto.ChunkSize];
            int n;
            while ((n = await s.ReadAsync(buf, t.Token)) > 0)
                Interlocked.Add(ref total, n);
        }, ct)).ToArray();

        var all = Task.WhenAll(tasks);
        var (perSecond, elapsed) = await Sample("Download", () => Interlocked.Read(ref total), sw, secs, all, progress);
        await all; // surface errors
        double avg = elapsed > 0 ? Interlocked.Read(ref total) * 8.0 / elapsed / 1e6 : 0;
        return (avg, MinOf(perSecond));
    }

    private static async Task<(double avg, double min)> UploadAsync(IPAddress ip, int port, TestOptions opt,
        IProgress<TestProgress> progress, CancellationToken ct)
    {
        long sent = 0;
        int secs = opt.Seconds;
        var sw = Stopwatch.StartNew();
        var tasks = Enumerable.Range(0, opt.Streams).Select(_ => Task.Run(async () =>
        {
            using var c = await ConnectAsync(ip, port, new TestHeader { Cmd = "upload", Seconds = secs }, ct);
            var s = c.GetStream();
            var payload = Proto.Payload;
            var local = Stopwatch.StartNew();
            while (local.Elapsed.TotalSeconds < secs)
            {
                await s.WriteAsync(payload, ct);
                Interlocked.Add(ref sent, payload.Length);
            }
            c.Client.Shutdown(SocketShutdown.Send);
            using var t = CancellationTokenSource.CreateLinkedTokenSource(ct);
            t.CancelAfter(TimeSpan.FromSeconds(15));
            var line = await TestServer.ReadLine(s, t.Token);
            return Proto.Decode<UploadReply>(Encoding.UTF8.GetBytes(line));
        }, ct)).ToArray();

        var all = Task.WhenAll(tasks);
        var (perSecond, elapsed) = await Sample("Upload", () => Interlocked.Read(ref sent), sw, secs, all, progress);
        var replies = await all;

        double avg;
        if (replies.All(r => r != null && r.Ms > 0))
            avg = replies.Sum(r => r!.Bytes) * 8.0 / replies.Max(r => r!.Ms) / 1000.0; // measured by the receiver
        else
            avg = elapsed > 0 ? Interlocked.Read(ref sent) * 8.0 / elapsed / 1e6 : 0;
        return (avg, MinOf(perSecond));
    }

    /// <summary>Reports live speed every 250 ms and records whole-second speeds.</summary>
    private static async Task<(List<double> perSecond, double elapsed)> Sample(string phase, Func<long> read,
        Stopwatch sw, int secs, Task until, IProgress<TestProgress> progress)
    {
        var perSecond = new List<double>();
        long lastBytes = 0, secBytes = 0;
        double lastT = 0, secT = 0;
        while (!until.IsCompleted)
        {
            await Task.WhenAny(until, Task.Delay(250));
            double now = sw.Elapsed.TotalSeconds;
            long bytes = read();
            double dt = now - lastT;
            double mbps = dt > 0 ? (bytes - lastBytes) * 8.0 / dt / 1e6 : 0;
            lastBytes = bytes;
            lastT = now;
            if (now - secT >= 1.0)
            {
                perSecond.Add((bytes - secBytes) * 8.0 / (now - secT) / 1e6);
                secBytes = bytes;
                secT = now;
            }
            progress.Report(new TestProgress(phase, mbps, Math.Min(1, now / secs), now));
        }
        return (perSecond, sw.Elapsed.TotalSeconds);
    }

    /// <summary>Slowest whole second, ignoring the first (TCP ramp-up) and the last (partial).</summary>
    private static double MinOf(List<double> perSecond)
    {
        if (perSecond.Count == 0) return 0;
        var core = perSecond.Count > 3 ? perSecond.Skip(1).Take(perSecond.Count - 2).ToList() : perSecond;
        return core.Min();
    }
}
