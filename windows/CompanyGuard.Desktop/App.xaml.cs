using System.Globalization;
using System.Threading;
using System.Windows;

namespace CompanyGuard.Desktop;

public partial class App : Application
{
    private Mutex? _singleInstanceMutex;

    protected override void OnStartup(StartupEventArgs e)
    {
        var fr = new CultureInfo("fr-FR");
        CultureInfo.DefaultThreadCurrentCulture = fr;
        CultureInfo.DefaultThreadCurrentUICulture = fr;

        _singleInstanceMutex = new Mutex(true, "CompanyGuardDesktopV1Mutex", out var isNew);
        if (!isNew)
        {
            MessageBox.Show("COMPANY GUARD est déjà ouvert.", "COMPANY GUARD", MessageBoxButton.OK, MessageBoxImage.Information);
            Shutdown();
            return;
        }

        base.OnStartup(e);
    }

    public static void ApplyTheme(bool darkTheme)
    {
        var dict = Current.Resources.MergedDictionaries;
        dict.Clear();
        dict.Add(new ResourceDictionary
        {
            Source = new Uri(darkTheme ? "Themes/BleuGardienDark.xaml" : "Themes/BleuGardienLight.xaml", UriKind.Relative)
        });
    }

    protected override void OnExit(ExitEventArgs e)
    {
        _singleInstanceMutex?.ReleaseMutex();
        _singleInstanceMutex?.Dispose();
        base.OnExit(e);
    }
}
