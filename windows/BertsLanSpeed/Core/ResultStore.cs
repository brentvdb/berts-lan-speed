using System.Globalization;
using System.IO;
using System.Text;
using System.Text.Json;

namespace BertsLanSpeed.Core;

public static class ResultStore
{
    private static string FilePath => Path.Combine(AppPaths.DataDir, "history.json");

    public static List<TestResult> Load()
    {
        try
        {
            if (!File.Exists(FilePath)) return new();
            return JsonSerializer.Deserialize<List<TestResult>>(File.ReadAllText(FilePath), Proto.Json) ?? new();
        }
        catch { return new(); }
    }

    public static void Save(IEnumerable<TestResult> results)
    {
        try { File.WriteAllText(FilePath, JsonSerializer.Serialize(results.ToList(), Proto.Json)); }
        catch { /* not fatal */ }
    }

    public static void ExportCsv(IEnumerable<TestResult> results, string path)
    {
        static string Q(string s) => "\"" + (s ?? "").Replace("\"", "\"\"") + "\"";
        var ci = CultureInfo.InvariantCulture;
        var sb = new StringBuilder();
        sb.AppendLine("When,Location,From,FromLink,FromLinkMbps,To,ToIP,ToLink,ToLinkMbps,Seconds,Streams," +
                      "PingAvgMs,PingMinMs,PingMaxMs,JitterMs,DownloadMbps,DownloadSlowest1s,UploadMbps,UploadSlowest1s,Verdict");
        foreach (var r in results)
        {
            sb.AppendLine(string.Join(",",
                Q(r.When.ToString("yyyy-MM-dd HH:mm:ss", ci)), Q(r.Location), Q(r.LocalName), Q(r.LocalLinkType),
                r.LocalLinkMbps.ToString(ci), Q(r.PeerName), Q(r.PeerIp), Q(r.PeerLinkType), r.PeerLinkMbps.ToString(ci),
                r.Seconds.ToString(ci), r.Streams.ToString(ci),
                r.PingAvg.ToString("0.00", ci), r.PingMin.ToString("0.00", ci), r.PingMax.ToString("0.00", ci),
                r.Jitter.ToString("0.00", ci),
                r.DownloadMbps.ToString("0.0", ci), r.DownloadMin.ToString("0.0", ci),
                r.UploadMbps.ToString("0.0", ci), r.UploadMin.ToString("0.0", ci),
                Q(string.Join(" ", r.Verdict))));
        }
        File.WriteAllText(path, sb.ToString(), new UTF8Encoding(true));
    }
}
