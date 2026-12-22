using System.Drawing;
using System.IO;
using System.Windows.Forms;

namespace CompanyGuard.Desktop.Services;

/// <summary>
/// Notifications système Windows (icône de zone de notification + bulle avec son système).
/// L'icône reste active quand la fenêtre est masquée ou réduite ; le menu permet d'ouvrir
/// les rappels, de tout reporter de 24 h ou de quitter réellement l'application.
/// Solution légère sans dépendance externe, adaptée à un poste 4 Go RAM.
/// </summary>
public sealed class DesktopNotificationService : IDisposable
{
    private readonly NotifyIcon _notifyIcon;
    private readonly Action _onOpenReminders;
    private readonly Action _onSnoozeAll;
    private readonly Action _onExit;
    private bool _disposed;

    public DesktopNotificationService(Action onOpenReminders, Action onSnoozeAll, Action onExit)
    {
        _onOpenReminders = onOpenReminders;
        _onSnoozeAll = onSnoozeAll;
        _onExit = onExit;

        Icon icon = SystemIcons.Application;
        try
        {
            var icoPath = Path.Combine(AppContext.BaseDirectory, "Assets", "CompanyGuard.ico");
            if (File.Exists(icoPath)) icon = new Icon(icoPath);
        }
        catch
        {
            // Icône système par défaut si le fichier n'est pas disponible.
        }

        var menu = new ContextMenuStrip();
        menu.Items.Add("Ouvrir REVÊTEMENT", null, (_, _) => _onOpenReminders());
        menu.Items.Add("Ouvrir les rappels", null, (_, _) => _onOpenReminders());
        menu.Items.Add("Reporter tous les rappels actifs (24 h)", null, (_, _) => _onSnoozeAll());
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Quitter REVÊTEMENT", null, (_, _) => _onExit());

        _notifyIcon = new NotifyIcon
        {
            Icon = icon,
            Text = "REVÊTEMENT — Gestion d'entreprise",
            Visible = true,
            ContextMenuStrip = menu
        };
        _notifyIcon.BalloonTipClicked += (_, _) => _onOpenReminders();
        _notifyIcon.DoubleClick += (_, _) => _onOpenReminders();
    }

    public void Show(string title, string body, bool urgent = false)
    {
        if (_disposed) return;
        try
        {
            _notifyIcon.ShowBalloonTip(8000, title, body, urgent ? ToolTipIcon.Warning : ToolTipIcon.Info);
        }
        catch
        {
            // Une notification ne doit jamais bloquer l'application.
        }
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        _notifyIcon.Visible = false;
        _notifyIcon.ContextMenuStrip?.Dispose();
        _notifyIcon.Dispose();
    }
}
