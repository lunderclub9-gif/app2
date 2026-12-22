using System.Drawing;
using System.IO;
using System.Windows.Forms;

namespace CompanyGuard.Desktop.Services;

/// <summary>
/// Notifications système Windows (icône de zone de notification + bulle avec son système).
/// Solution légère sans dépendance externe, adaptée à un poste 4 Go RAM.
/// </summary>
public sealed class DesktopNotificationService : IDisposable
{
    private NotifyIcon? _notifyIcon;

    private void EnsureIcon()
    {
        if (_notifyIcon is not null) return;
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
        _notifyIcon = new NotifyIcon
        {
            Icon = icon,
            Text = "REVÊTEMENT — Gestion d'entreprise",
            Visible = true
        };
    }

    public void Show(string title, string body)
    {
        try
        {
            EnsureIcon();
            _notifyIcon!.ShowBalloonTip(6000, title, body, ToolTipIcon.Warning);
        }
        catch
        {
            // Une notification ne doit jamais bloquer l'application.
        }
    }

    public void Dispose()
    {
        if (_notifyIcon is null) return;
        _notifyIcon.Visible = false;
        _notifyIcon.Dispose();
        _notifyIcon = null;
    }
}
