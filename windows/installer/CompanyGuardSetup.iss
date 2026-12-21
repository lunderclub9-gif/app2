; COMPANY GUARD V1 — Script d'installation Inno Setup 6 (Windows 11 x64)
; Préserve intégralement %LocalAppData%\CompanyGuard\ lors des mises à jour.
; À compiler sous Windows avec : ISCC.exe windows\installer\CompanyGuardSetup.iss

#define MyAppName "COMPANY GUARD"
#define MyAppVersion "1.0.0"
#define MyAppPublisher "COMPANY GUARD"
#define MyAppExeName "CompanyGuard.Desktop.exe"
#define MyPublishDir "..\..\publish\windows"

[Setup]
AppId={{8F54A3E9-72C4-4D1B-9A3D-C4B761E2F104}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher={#MyAppPublisher}
DefaultDirName={localappdata}\Programs\CompanyGuard
DefaultGroupName={#MyAppName}
AllowNoIcons=yes
OutputDir=..\..\release\windows
OutputBaseFilename=CompanyGuard-Setup-{#MyAppVersion}
SetupIconFile=..\CompanyGuard.Desktop\Assets\CompanyGuard.ico
UninstallDisplayIcon={app}\{#MyAppExeName}
Compression=lzma2/ultra64
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog
CloseApplications=yes
RestartApplications=no
DisableProgramGroupPage=yes
VersionInfoVersion={#MyAppVersion}
VersionInfoDescription=Installateur COMPANY GUARD Desktop (Windows 11 x64)

[Languages]
Name: "french"; MessagesFile: "compiler:Languages\French.isl"

[Tasks]
Name: "desktopicon"; Description: "Créer un raccourci sur le Bureau"; GroupDescription: "Raccourcis supplémentaires :"

[Files]
Source: "{#MyPublishDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; IconFilename: "{app}\{#MyAppExeName}"
Name: "{group}\Désinstaller {#MyAppName}"; Filename: "{uninstallexe}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; Tasks: desktopicon

[Run]
Filename: "{app}\{#MyAppExeName}"; Description: "Lancer {#MyAppName}"; Flags: nowait postinstall skipifsilent

[Code]
procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
var
  DataDir: String;
begin
  if CurUninstallStep = usPostUninstall then
  begin
    DataDir := ExpandConstant('{localappdata}\CompanyGuard');
    if DirExists(DataDir) then
    begin
      if MsgBox(
        'Souhaitez-vous supprimer également les données locales (base SQLite, documents et sauvegardes) situées dans :' + #13#10 +
        DataDir + #13#10 + #13#10 +
        'Choisissez « Non » pour conserver vos données en vue d''une réinstallation ou mise à jour.',
        mbConfirmation, MB_YESNO or MB_DEFBUTTON2) = IDYES then
      begin
        DelTree(DataDir, True, True, True);
      end;
    end;
  end;
end;
