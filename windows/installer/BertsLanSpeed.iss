; Inno Setup script for Bert's LAN Speed
; Built by GitHub Actions:  iscc /DMyAppVersion=1.0.0 /DPublishDir=..\publish windows\installer\BertsLanSpeed.iss

#ifndef MyAppVersion
  #define MyAppVersion "1.0.0"
#endif
#ifndef PublishDir
  #define PublishDir "..\publish"
#endif

#define MyAppName "Bert's LAN Speed"
#define MyAppExe "BertsLanSpeed.exe"

[Setup]
AppId={{6B1D3E5A-4C7F-4F7E-9B3A-B3E7A1C9D2F0}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher=Brent van der Berg
AppPublisherURL=https://github.com/brentvdb/berts-lan-speed
DefaultDirName={autopf}\Berts LAN Speed
DefaultGroupName={#MyAppName}
DisableProgramGroupPage=yes
OutputDir=..\..\dist
OutputBaseFilename=BertsLanSpeed-Setup-{#MyAppVersion}
SetupIconFile=..\..\art\app.ico
UninstallDisplayIcon={app}\{#MyAppExe}
Compression=lzma2/ultra
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64
ArchitecturesInstallIn64BitMode=x64
PrivilegesRequired=admin

[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Shortcuts:"
Name: "firewall"; Description: "Allow Bert's LAN Speed through Windows Firewall (needed so other devices can find and test this PC)"; GroupDescription: "Network:"

[Files]
Source: "{#PublishDir}\{#MyAppExe}"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{group}\{#MyAppName}"; Filename: "{app}\{#MyAppExe}"
Name: "{group}\Uninstall {#MyAppName}"; Filename: "{uninstallexe}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExe}"; Tasks: desktopicon

[Run]
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall delete rule name=""Bert's LAN Speed"""; Flags: runhidden; Tasks: firewall
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall add rule name=""Bert's LAN Speed"" dir=in action=allow program=""{app}\{#MyAppExe}"" enable=yes profile=any"; Flags: runhidden; Tasks: firewall
Filename: "{app}\{#MyAppExe}"; Description: "Launch {#MyAppName}"; Flags: nowait postinstall skipifsilent

[UninstallRun]
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall delete rule name=""Bert's LAN Speed"""; Flags: runhidden; RunOnceId: "RemoveFirewallRule"
