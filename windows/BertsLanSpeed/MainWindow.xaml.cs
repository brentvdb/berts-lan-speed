using System.Collections.ObjectModel;
using System.Diagnostics;
using System.Net;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Shapes;
using System.Windows.Threading;
using BertsLanSpeed.Core;
using BertsLanSpeed.Models;
using Microsoft.Win32;

namespace BertsLanSpeed;

public partial class MainWindow : Window
{
    private readonly ObservableCollection<Peer> _peers = new();
    private readonly ObservableCollection<TestResult> _history;
    private readonly DiscoveryService _discovery = new();
    private readonly TestServer _server = new();
    private readonly DispatcherTimer _timer = new() { Interval = TimeSpan.FromSeconds(1) };
    private CancellationTokenSource? _testCts;
    private int _tick;
    private string _serverActivity = "";

    // Chart state
    private readonly List<Point> _downPts = new();
    private readonly List<Point> _upPts = new();
    private double _chartSeconds = 10;
    private double _scaleMax = 100;

    public MainWindow()
    {
        InitializeComponent();
        PeerList.ItemsSource = _peers;
        _history = new ObservableCollection<TestResult>(ResultStore.Load().OrderByDescending(r => r.When));
        HistoryGrid.ItemsSource = _history;

        _server.Activity += a => Dispatcher.InvokeAsync(() => { _serverActivity = a; UpdateStatus(); });
        _discovery.PeerSeen += (m, ip) => Dispatcher.InvokeAsync(() => OnPeerSeen(m, ip));
        _server.Start();
        _discovery.Start();

        _timer.Tick += (_, _) => OnTick();
        _timer.Start();
        RefreshLocalInfo();
        UpdateStatus();
        UpdateEmptyHint();
        Closed += (_, _) =>
        {
            _testCts?.Cancel();
            _discovery.Dispose();
            _server.Dispose();
        };
    }

    // ------------------------------------------------------------------ devices

    private void OnPeerSeen(Msg m, IPAddress address)
    {
        string ip = address.IsIPv4MappedToIPv6 ? address.MapToIPv4().ToString() : address.ToString();
        string key = $"{m.Id}|{ip}";
        var existing = _peers.FirstOrDefault(p => p.Key == key)
                       ?? _peers.FirstOrDefault(p => p.IsManual && p.Ip == ip);
        if (existing != null)
        {
            existing.Update(m, ip);
            return;
        }
        var peer = Peer.From(m, ip);
        int idx = 0;
        while (idx < _peers.Count && string.Compare(_peers[idx].Name, peer.Name, StringComparison.OrdinalIgnoreCase) < 0) idx++;
        _peers.Insert(idx, peer);
        UpdateEmptyHint();
    }

    private void OnTick()
    {
        _tick++;
        // Forget devices that stopped announcing (manual ones stay).
        foreach (var p in _peers.Where(p => !p.IsManual && (DateTime.Now - p.LastSeen).TotalSeconds > 8).ToList())
        {
            if (_testCts == null || PeerList.SelectedItem != p) _peers.Remove(p);
        }
        UpdateEmptyHint();
        if (_tick % 5 == 0) RefreshLocalInfo();
    }

    private void UpdateEmptyHint() => EmptyHint.Visibility = _peers.Count == 0 ? Visibility.Visible : Visibility.Collapsed;

    private async void RefreshLocalInfo()
    {
        var ifs = await Task.Run(() => LinkInfo.GetInterfaces());
        LocalNameText.Text = $"This PC: {Environment.MachineName}";
        if (ifs.Count == 0)
        {
            LocalLinkText.Text = "No active network adapter";
            return;
        }
        LocalLinkText.Text = string.Join("\n", ifs.Where(i => i.Link.Type != "other").DefaultIfEmpty(ifs[0]).Take(3)
            .Select(i => $"{i.Ip} · {i.Link.Text}{(i.Link.Type == "ethernet" && i.Link.Mbps == 100 ? "  ⚠" : "")}"));
    }

    private void UpdateStatus()
    {
        var parts = new List<string> { _server.Status, _discovery.Status };
        if (!string.IsNullOrEmpty(_serverActivity)) parts.Add("● " + _serverActivity);
        StatusText.Text = string.Join("   |   ", parts.Where(s => !string.IsNullOrEmpty(s)));
    }

    private void Refresh_Click(object sender, RoutedEventArgs e) => _discovery.Probe();

    private void AddIpBox_KeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.Enter) AddIp_Click(sender, e);
    }

    private async void AddIp_Click(object sender, RoutedEventArgs e)
    {
        var text = AddIpBox.Text.Trim();
        if (!IPAddress.TryParse(text, out var ip))
        {
            MessageBox.Show(this, "Type an IPv4 address, e.g. 192.168.1.20", "Add device");
            return;
        }
        try
        {
            Cursor = Cursors.Wait;
            var info = await SpeedTestClient.GetInfoAsync(ip, Proto.TcpPort, CancellationToken.None);
            if (info == null) throw new InvalidOperationException("That device didn't answer like Bert's LAN Speed.");
            var ipText = ip.ToString();
            var existing = _peers.FirstOrDefault(p => p.Ip == ipText);
            if (existing != null) existing.Update(info, ipText);
            else _peers.Insert(0, Peer.From(info, ipText, manual: true));
            AddIpBox.Clear();
            UpdateEmptyHint();
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, $"Couldn't reach {text}:\n{ex.Message}", "Add device", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        finally { Cursor = null; }
    }

    private void PeerList_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_testCts != null) return;
        if (PeerList.SelectedItem is Peer p)
            TargetText.Text = $"{Environment.MachineName}  ⇄  {p.Name} ({p.Ip})";
    }

    private void PeerList_MouseDoubleClick(object sender, MouseButtonEventArgs e)
    {
        if (PeerList.SelectedItem is Peer && _testCts == null) Run_Click(sender, e);
    }

    // ------------------------------------------------------------------ testing

    private static int TagOf(ComboBox box, int fallback) =>
        box.SelectedItem is ComboBoxItem { Tag: string t } && int.TryParse(t, out var v) ? v : fallback;

    private async void Run_Click(object sender, RoutedEventArgs e)
    {
        if (PeerList.SelectedItem is not Peer peer)
        {
            MessageBox.Show(this, "Select a device on the left first.", "Bert's LAN Speed");
            return;
        }
        var opt = new TestOptions { Seconds = TagOf(DurationBox, 10), Streams = TagOf(StreamsBox, 1) };
        _testCts = new CancellationTokenSource();
        RunButton.IsEnabled = false;
        StopButton.IsEnabled = true;
        ResetResults(opt.Seconds);
        TargetText.Text = $"{Environment.MachineName}  ⇄  {peer.Name} ({peer.Ip})";

        var progress = new Progress<TestProgress>(OnProgress);
        try
        {
            var result = await SpeedTestClient.RunAsync(peer.Ip, peer.Port, opt, LocationBox.Text.Trim(), progress, _testCts.Token);
            ShowResult(result);
            _history.Insert(0, result);
            ResultStore.Save(_history);
        }
        catch (OperationCanceledException)
        {
            PhaseText.Text = "Stopped.";
        }
        catch (Exception ex)
        {
            PhaseText.Text = "Test failed.";
            VerdictText.Text = ex is AggregateException ag ? ag.InnerException?.Message ?? ex.Message : ex.Message;
        }
        finally
        {
            _testCts?.Dispose();
            _testCts = null;
            RunButton.IsEnabled = true;
            StopButton.IsEnabled = false;
            LiveMbps.Text = "–";
        }
    }

    private void Stop_Click(object sender, RoutedEventArgs e) => _testCts?.Cancel();

    private void ResetResults(int seconds)
    {
        _chartSeconds = seconds;
        _scaleMax = 100;
        _downPts.Clear();
        _upPts.Clear();
        DownText.Text = UpText.Text = PingText.Text = JitterText.Text = "–";
        DownMinText.Text = UpMinText.Text = "Mbps";
        PingSubText.Text = "ms average";
        VerdictText.Text = "Testing…";
        LinksText.Text = "";
        Redraw();
    }

    private void OnProgress(TestProgress p)
    {
        switch (p.Phase)
        {
            case "Connecting":
                PhaseText.Text = "Connecting…";
                break;
            case "Latency":
                PhaseText.Text = $"Measuring latency… {p.Fraction:P0}";
                break;
            case "Download":
            case "Upload":
                PhaseText.Text = $"{p.Phase} {(p.Phase == "Download" ? "(other device → this PC)" : "(this PC → other device)")} · {p.Elapsed:0.0}s";
                LiveMbps.Text = p.Mbps.ToString("0");
                LiveMbps.Foreground = (Brush)FindResource(p.Phase == "Download" ? "Cyan" : "Pink");
                (p.Phase == "Download" ? _downPts : _upPts).Add(new Point(p.Elapsed, p.Mbps));
                Redraw();
                break;
            case "Done":
                PhaseText.Text = "Finished.";
                break;
        }
    }

    private void ShowResult(TestResult r)
    {
        DownText.Text = r.DownloadMbps.ToString("0.0");
        UpText.Text = r.UploadMbps.ToString("0.0");
        DownMinText.Text = $"Mbps · slowest second {r.DownloadMin:0}";
        UpMinText.Text = $"Mbps · slowest second {r.UploadMin:0}";
        PingText.Text = r.PingAvg.ToString("0.00");
        PingSubText.Text = $"ms avg · min {r.PingMin:0.00} / max {r.PingMax:0.00}";
        JitterText.Text = r.Jitter.ToString("0.00");
        LinksText.Text = $"This PC: {Describe(r.LocalLinkType, r.LocalLinkMbps, r.LocalLinkDesc)}     " +
                         $"{r.PeerName}: {Describe(r.PeerLinkType, r.PeerLinkMbps, r.PeerLinkDesc)}";
        VerdictText.Text = string.Join("\n", r.Verdict.Select(v => "• " + v));
    }

    private static string Describe(string type, int mbps, string desc)
    {
        var t = type switch { "ethernet" => "Ethernet", "wifi" => "Wi-Fi", "other" => "Virtual/other", _ => "Unknown" };
        var s = mbps > 0 ? $"{mbps} Mbps link" : "link speed unknown";
        return string.IsNullOrEmpty(desc) ? $"{t}, {s}" : $"{t}, {s} ({desc})";
    }

    // ------------------------------------------------------------------ chart

    private void Chart_SizeChanged(object sender, SizeChangedEventArgs e) => Redraw();

    private void Redraw()
    {
        Chart.Children.Clear();
        double w = Chart.ActualWidth, h = Chart.ActualHeight;
        if (w < 10 || h < 10) return;

        double peak = _downPts.Concat(_upPts).Select(p => p.Y).DefaultIfEmpty(0).Max();
        foreach (var step in new double[] { 100, 250, 500, 1000, 1500, 2500, 5000, 10000, 25000, 100000 })
        {
            _scaleMax = step;
            if (peak <= step * 0.95) break;
        }
        ScaleText.Text = $"{_scaleMax:0} Mbps";

        // Grid lines at 25/50/75%, plus a dashed reference at 100 and 1000 Mbps when on scale.
        var gridBrush = new SolidColorBrush(Color.FromRgb(0x2E, 0x27, 0x60));
        for (int i = 1; i <= 3; i++)
            Chart.Children.Add(new Line { X1 = 0, X2 = w, Y1 = h * i / 4, Y2 = h * i / 4, Stroke = gridBrush, StrokeThickness = 1 });
        foreach (var refMbps in new[] { 100.0, 1000.0 })
        {
            if (refMbps >= _scaleMax) continue;
            double y = h - refMbps / _scaleMax * h;
            Chart.Children.Add(new Line
            {
                X1 = 0, X2 = w, Y1 = y, Y2 = y, StrokeThickness = 1,
                Stroke = (Brush)FindResource("Amber"), StrokeDashArray = new DoubleCollection { 4, 4 }, Opacity = 0.6,
            });
            var label = new TextBlock { Text = $"{refMbps:0}", Foreground = (Brush)FindResource("Amber"), FontSize = 11, Opacity = 0.8 };
            Canvas.SetRight(label, 4);
            Canvas.SetTop(label, y - 15);
            Chart.Children.Add(label);
        }

        AddLine(_downPts, "Cyan", w, h);
        AddLine(_upPts, "Pink", w, h);
    }

    private void AddLine(List<Point> pts, string brushKey, double w, double h)
    {
        if (pts.Count < 1) return;
        var line = new Polyline
        {
            Stroke = (Brush)FindResource(brushKey),
            StrokeThickness = 2.5,
            StrokeLineJoin = PenLineJoin.Round,
            Effect = new System.Windows.Media.Effects.DropShadowEffect
            {
                Color = ((SolidColorBrush)FindResource(brushKey)).Color, BlurRadius = 12, ShadowDepth = 0, Opacity = 0.8,
            },
        };
        double maxX = Math.Max(_chartSeconds, pts[^1].X);
        line.Points.Add(new Point(0, h));
        foreach (var p in pts)
            line.Points.Add(new Point(p.X / maxX * w, h - Math.Min(p.Y, _scaleMax) / _scaleMax * h));
        Chart.Children.Add(line);
    }

    // ------------------------------------------------------------------ history

    private void ExportCsv_Click(object sender, RoutedEventArgs e)
    {
        if (_history.Count == 0)
        {
            MessageBox.Show(this, "No results yet.", "Export CSV");
            return;
        }
        var dlg = new SaveFileDialog
        {
            Filter = "CSV file (*.csv)|*.csv",
            FileName = $"lan-speed-results-{DateTime.Now:yyyyMMdd-HHmm}.csv",
        };
        if (dlg.ShowDialog(this) == true)
        {
            ResultStore.ExportCsv(_history, dlg.FileName);
            Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{dlg.FileName}\"") { UseShellExecute = true });
        }
    }

    private void ClearHistory_Click(object sender, RoutedEventArgs e)
    {
        if (MessageBox.Show(this, "Delete all saved results?", "Clear history", MessageBoxButton.YesNo, MessageBoxImage.Question)
            != MessageBoxResult.Yes) return;
        _history.Clear();
        ResultStore.Save(_history);
    }

    // ------------------------------------------------------------------ firewall

    private void Firewall_Click(object sender, RoutedEventArgs e)
    {
        string exe = Environment.ProcessPath ?? System.IO.Path.Combine(AppContext.BaseDirectory, "BertsLanSpeed.exe");
        string args = "/c netsh advfirewall firewall delete rule name=\"Bert's LAN Speed\" >nul 2>&1 & " +
                      $"netsh advfirewall firewall add rule name=\"Bert's LAN Speed\" dir=in action=allow program=\"{exe}\" enable=yes profile=any";
        try
        {
            var p = Process.Start(new ProcessStartInfo("cmd.exe", args)
            {
                Verb = "runas",
                UseShellExecute = true,
                WindowStyle = ProcessWindowStyle.Hidden,
            });
            p?.WaitForExit(15000);
            if (p?.ExitCode == 0)
                MessageBox.Show(this, "Firewall rule added. Other devices can now find and test this PC.", "Firewall");
            else
                MessageBox.Show(this, "The firewall rule could not be added.", "Firewall", MessageBoxButton.OK, MessageBoxImage.Warning);
            _discovery.Probe();
        }
        catch (System.ComponentModel.Win32Exception)
        {
            // User clicked "No" on the admin prompt.
        }
    }
}
