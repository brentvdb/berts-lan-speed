using System.IO;

namespace BertsLanSpeed.Core;

public static class AppPaths
{
    /// <summary>%LOCALAPPDATA%\BertsLanSpeed – used by both the installed and portable builds.
    /// If a file named "portable.txt" sits next to the exe, data is kept next to the exe instead.</summary>
    public static string DataDir
    {
        get
        {
            string exeDir = AppContext.BaseDirectory;
            string dir = File.Exists(Path.Combine(exeDir, "portable.txt"))
                ? Path.Combine(exeDir, "BertsLanSpeedData")
                : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "BertsLanSpeed");
            Directory.CreateDirectory(dir);
            return dir;
        }
    }

    private static string? _deviceId;
    public static string DeviceId
    {
        get
        {
            if (_deviceId != null) return _deviceId;
            string f = Path.Combine(DataDir, "device-id.txt");
            try
            {
                if (File.Exists(f))
                {
                    var s = File.ReadAllText(f).Trim();
                    if (s.Length >= 8) return _deviceId = s;
                }
                _deviceId = Guid.NewGuid().ToString("N");
                File.WriteAllText(f, _deviceId);
            }
            catch { _deviceId ??= Guid.NewGuid().ToString("N"); }
            return _deviceId;
        }
    }
}
