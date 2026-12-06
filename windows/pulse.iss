#ifndef AppVersion
  #define AppVersion "0.1.5"
#endif

[Setup]
AppId={{6D6A1B3C-5C0F-4B1E-9C63-7F3E2A9D4A10}
AppName=Pulse
AppVersion={#AppVersion}
AppPublisher=Pulse
DefaultDirName={autopf}\Pulse
DefaultGroupName=Pulse
PrivilegesRequired=lowest
OutputDir=..\installer
OutputBaseFilename=Pulse-Setup
SetupIconFile=pulse.ico
UninstallDisplayIcon={app}\Pulse.exe
LicenseFile=..\LICENSE
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
CloseApplications=yes

[Languages]
Name: "french"; MessagesFile: "compiler:Languages\French.isl"

[Files]
Source: "..\dist\Pulse\*"; DestDir: "{app}"; Flags: recursesubdirs createallsubdirs ignoreversion

[Icons]
Name: "{group}\Pulse"; Filename: "{app}\Pulse.exe"
Name: "{autodesktop}\Pulse"; Filename: "{app}\Pulse.exe"; Tasks: desktopicon

[Tasks]
Name: "desktopicon"; Description: "Créer un raccourci sur le Bureau"; Flags: unchecked

[Run]
Filename: "{app}\Pulse.exe"; Description: "Lancer Pulse"; Flags: nowait postinstall skipifsilent
