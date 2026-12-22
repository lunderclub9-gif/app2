using System.Runtime.ExceptionServices;
using System.Windows;
using System.Windows.Threading;

namespace CompanyGuard.Tests;

/// <summary>
/// Runs all WPF UI tests on one dedicated STA thread with a single Application instance.
/// Tests use an isolated data directory (COMPANYGUARD_DATA_DIR) and no cloud access.
/// </summary>
internal static class WpfSuite
{
    private static readonly object Gate = new();
    private static Dispatcher? _dispatcher;
    private static Exception? _startError;
    private static bool _started;

    static WpfSuite()
    {
        Environment.SetEnvironmentVariable("COMPANYGUARD_DISABLE_CLOUD", "1");
    }

    public static void Run(Action action)
    {
        EnsureStarted();
        Exception? error = null;
        _dispatcher!.Invoke(() =>
        {
            try { action(); }
            catch (Exception ex) { error = ex; }
        });
        if (error is not null) ExceptionDispatchInfo.Capture(error).Throw();
    }

    public static T Run<T>(Func<T> func)
    {
        T result = default!;
        Run(() => { result = func(); });
        return result;
    }

    public static void Pump()
    {
        var frame = new DispatcherFrame();
        Dispatcher.CurrentDispatcher.BeginInvoke(DispatcherPriority.ApplicationIdle, new Action(() => frame.Continue = false));
        Dispatcher.PushFrame(frame);
    }

    private static void EnsureStarted()
    {
        lock (Gate)
        {
            if (_started)
            {
                if (_startError is not null) ExceptionDispatchInfo.Capture(_startError).Throw();
                return;
            }
            _started = true;
            using var ready = new ManualResetEventSlim(false);
            var thread = new Thread(() =>
            {
                try
                {
                    var app = new Application { ShutdownMode = ShutdownMode.OnExplicitShutdown };
                    app.Resources.MergedDictionaries.Add(new ResourceDictionary
                    {
                        Source = new Uri("pack://application:,,,/CompanyGuard;component/Themes/Controls.xaml", UriKind.Absolute)
                    });
                    app.Resources.MergedDictionaries.Add(new ResourceDictionary
                    {
                        Source = new Uri("pack://application:,,,/CompanyGuard;component/Themes/BleuGardienLight.xaml", UriKind.Absolute)
                    });
                    _dispatcher = Dispatcher.CurrentDispatcher;
                }
                catch (Exception ex)
                {
                    _startError = ex;
                }
                ready.Set();
                if (_startError is null) Dispatcher.Run();
            });
            thread.SetApartmentState(ApartmentState.STA);
            thread.IsBackground = true;
            thread.Start();
            ready.Wait();
        }
    }
}
