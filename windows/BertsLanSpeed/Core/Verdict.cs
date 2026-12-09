namespace BertsLanSpeed.Core;

/// <summary>Plain-English diagnosis. Same rules as PROTOCOL.md §3 and the Android app.</summary>
public static class Verdict
{
    public static List<string> Compute(TestResult r)
    {
        var o = new List<string>();
        double d = r.DownloadMbps, u = r.UploadMbps;
        double mx = Math.Max(d, u), mn = Math.Min(d, u);
        bool wired = r.LocalLinkType == "ethernet" && r.PeerLinkType == "ethernet";
        bool wifi = r.LocalLinkType == "wifi" || r.PeerLinkType == "wifi";

        if (mx >= 80 && mx <= 100)
        {
            if (r.LocalLinkMbps >= 1000 && r.PeerLinkMbps >= 1000)
                o.Add("Capped at ~100 Mbps even though both devices link at 1 Gbps or faster: something BETWEEN them " +
                      "(a switch uplink, patch lead or wall cable) is running at 100 Mbps.");
            else if (r.LocalLinkMbps == 100 || r.PeerLinkMbps == 100)
                o.Add("Capped at ~100 Mbps: one of the devices has negotiated a 100 Mbps link. Check its cable " +
                      "(all 4 pairs), the port, and that Speed & Duplex is set to Auto.");
            else
                o.Add("Capped at ~100 Mbps: a link in the path is running at Fast Ethernet (100 Mbps).");
        }
        else if (wired && mx >= 2000) o.Add("Multi-gig path – healthy.");
        else if (wired && mx >= 850) o.Add("Full gigabit path – healthy.");
        else if (wifi) o.Add("Wi-Fi is in the path: results depend on signal strength, band (5/6 GHz is faster than 2.4 GHz) and channel congestion.");
        else if (wired && mx < 80) o.Add("Slow wired path: check for a damaged cable, a duplex mismatch, or a faulty or overloaded switch.");
        else if (wired) o.Add("Below gigabit on a wired path: check cables and switch ports along the way, or a busy device.");

        if (mx > 0 && mn < 0.5 * mx)
            o.Add($"{(d < u ? "Download" : "Upload")} is much slower than {(d < u ? "upload" : "download")}: possible duplex mismatch, or a one-sided Wi-Fi problem.");
        if (wired && r.PingAvg > 5)
            o.Add($"Latency is high for a wired LAN ({r.PingAvg:0.0} ms).");

        if (o.Count == 0) o.Add("No obvious problems.");
        return o;
    }
}
