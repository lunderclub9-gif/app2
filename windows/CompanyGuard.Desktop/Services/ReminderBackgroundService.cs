using System.Windows.Threading;

namespace CompanyGuard.Desktop.Services;

/// <summary>
/// Service d'arrière-plan ultra-léger (DispatcherTimer toutes les 5 min)
/// adapté au matériel Intel N100 / 4 Go RAM.
/// </summary>
public sealed class ReminderBackgroundService : IDisposable
{
    private readonly DispatcherTimer _timer;

    public ReminderBackgroundService(Action onTick)
    {
        _timer = new DispatcherTimer(DispatcherPriority.Background)
        {
            Interval = TimeSpan.FromMinutes(5)
        };
        _timer.Tick += (_, _) => onTick();
    }

    public void Start() => _timer.Start();
    public void Stop() => _timer.Stop();
    public void Dispose() => _timer.Stop();
}
