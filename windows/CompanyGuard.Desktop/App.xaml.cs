using System.Globalization;
using System.IO;
using System.Text.Json;
using System.Threading;
using System.Windows;
using CompanyGuard.Desktop.Services;
using Microsoft.Win32;

namespace CompanyGuard.Desktop;

public sealed class UiPreferences
{
    public string ThemeMode { get; set; } = App.ThemeDark;
    public Dictionary<string, string> ViewModes { get; set; } = new();
    public bool NotificationsEnabled { get; set; } = true;
    public bool QuietHoursEnabled { get; set; } = false;
    public int QuietStartHour { get; set; } = 22;
    public int QuietEndHour { get; set; } = 7;
    public bool StartWithWindows { get; set; } = false;
    public Dictionary<string, int> ReminderLeadDays { get; set; } = new();

    public int LeadDaysFor(string category, int fallback) =>
        ReminderLeadDays.TryGetValue(category.ToUpperInvariant(), out var v) && v >= 0 ? v : fallback;
}

public partial class App : Application
{
    public const string ThemeLight = "LIGHT";
    public const string ThemeDark = "DARK";
    public const string ThemeSystem = "SYSTEM";

    private Mutex? _singleInstanceMutex;

    private static string PrefsPath => Path.Combine(AppPaths.DataRoot, "ui_prefs.json");

    private const string StartupRunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";

    /// <summary>Active ou retire le démarrage automatique de l'application (icône de zone de notification).</summary>
    public static void ApplyStartupPreference(bool enabled)
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(StartupRunKey, writable: true)
                ?? Registry.CurrentUser.CreateSubKey(StartupRunKey);
            if (key is null) return;
            if (enabled)
            {
                var exe = Environment.ProcessPath;
                if (!string.IsNullOrWhiteSpace(exe)) key.SetValue("REVETEMENT", $"\"{exe}\"");
            }
            else
            {
                key.DeleteValue("REVETEMENT", throwOnMissingValue: false);
            }
        }
        catch
        {
            // Le registre peut être restreint ; l'application reste utilisable.
        }
    }

    protected override void OnStartup(StartupEventArgs e)
    {
        var fr = new CultureInfo("fr-FR");
        CultureInfo.DefaultThreadCurrentCulture = fr;
        CultureInfo.DefaultThreadCurrentUICulture = fr;

        _singleInstanceMutex = new Mutex(true, "CompanyGuardDesktopV1Mutex", out var isNew);
        if (!isNew)
        {
            MessageBox.Show("REVÊTEMENT est déjà ouvert.", "REVÊTEMENT", MessageBoxButton.OK, MessageBoxImage.Information);
            Shutdown();
            return;
        }

        base.OnStartup(e);
        var prefs = LoadUiPreferences();
        ApplyThemeMode(prefs.ThemeMode);
        if (prefs.StartWithWindows) ApplyStartupPreference(true);
    }

    public static UiPreferences LoadUiPreferences()
    {
        try
        {
            if (File.Exists(PrefsPath))
            {
                var json = File.ReadAllText(PrefsPath);
                var parsed = JsonSerializer.Deserialize<UiPreferences>(json);
                if (parsed is not null)
                {
                    if (parsed.ThemeMode is not (ThemeLight or ThemeDark or ThemeSystem))
                        parsed.ThemeMode = ThemeDark;
                    parsed.ViewModes ??= new Dictionary<string, string>();
                    parsed.ReminderLeadDays ??= new Dictionary<string, int>();
                    parsed.QuietStartHour = Math.Clamp(parsed.QuietStartHour, 0, 23);
                    parsed.QuietEndHour = Math.Clamp(parsed.QuietEndHour, 0, 23);
                    return parsed;
                }
            }
        }
        catch
        {
            // Préférences par défaut si fichier absent ou illisible
        }
        return new UiPreferences { ThemeMode = ThemeDark };
    }

    public static void SaveUiPreferences(UiPreferences prefs)
    {
        try
        {
            var dir = Path.GetDirectoryName(PrefsPath);
            if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
            var json = JsonSerializer.Serialize(prefs, new JsonSerializerOptions { WriteIndented = true });
            File.WriteAllText(PrefsPath, json);
        }
        catch
        {
            // Ne bloque jamais l'interface si l'écriture échoue
        }
    }

    public static bool ResolveEffectiveDark(string mode) => mode switch
    {
        ThemeLight => false,
        ThemeDark => true,
        ThemeSystem => ReadWindowsAppsUseDarkTheme(),
        _ => true
    };

    private static bool ReadWindowsAppsUseDarkTheme()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
            if (key?.GetValue("AppsUseLightTheme") is int value)
                return value == 0;
        }
        catch
        {
            // Fallback clair si le registre est indisponible
        }
        return false;
    }

    public static void ApplyThemeMode(string mode)
    {
        ApplyTheme(ResolveEffectiveDark(mode));
    }

    public static void ApplyTheme(bool darkTheme)
    {
        var dict = Current.Resources.MergedDictionaries;
        dict.Clear();
        dict.Add(new ResourceDictionary
        {
            Source = new Uri("pack://application:,,,/CompanyGuard;component/Themes/Controls.xaml", UriKind.Absolute)
        });
        dict.Add(new ResourceDictionary
        {
            Source = new Uri(darkTheme
                ? "pack://application:,,,/CompanyGuard;component/Themes/BleuGardienDark.xaml"
                : "pack://application:,,,/CompanyGuard;component/Themes/BleuGardienLight.xaml", UriKind.Absolute)
        });
    }

    protected override void OnExit(ExitEventArgs e)
    {
        _singleInstanceMutex?.ReleaseMutex();
        _singleInstanceMutex?.Dispose();
        base.OnExit(e);
    }
}
