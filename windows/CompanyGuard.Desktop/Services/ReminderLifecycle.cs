using System.IO;
using System.Text.Json;

namespace CompanyGuard.Desktop.Services;

/// <summary>État d'un rappel persisté sur disque pour survivre à un redémarrage.</summary>
public sealed class ReminderScheduleItem
{
    public string Id { get; set; } = "";
    public string Title { get; set; } = "";
    public string Subtitle { get; set; } = "";
    public string Category { get; set; } = "";
    public string Severity { get; set; } = "ATTENTION";
    public long? DueAt { get; set; }
    public long? SnoozedUntil { get; set; }
}

public sealed class ReminderScheduleState
{
    public List<ReminderScheduleItem> Items { get; set; } = new();
    public List<string> NotifiedKeys { get; set; } = new();
    public long SavedAt { get; set; }
}

public sealed record PendingReminderAlert(string Key, ReminderScheduleItem Item, string Severity);

/// <summary>
/// Règles pures du cycle de vie des rappels Windows (testables sans interface).
/// </summary>
public static class ReminderLifecycleRules
{
    public const long DayMs = 86_400_000L;
    public const int OverdueWindowDays = 7;

    public static readonly IReadOnlyDictionary<string, int> DefaultLeadDays = new Dictionary<string, int>
    {
        ["VÉHICULE"] = 30,
        ["ÉQUIPEMENT"] = 30,
        ["CONTRAT"] = 30,
        ["EMPLOYÉ"] = 30,
        ["TÂCHE"] = 7,
        ["RENDEZ-VOUS"] = 7,
        ["FACTURE"] = 7,
        ["STOCK"] = 1
    };

    public static string SeverityFor(long dueAt, long now)
    {
        var days = (dueAt - now) / (double)DayMs;
        if (days <= 2) return "URGENT";
        if (days <= 7) return "ATTENTION";
        return "INFO";
    }

    public static bool IsInLeadWindow(long dueAt, long now, int leadDays)
    {
        var window = Math.Max(0, leadDays) * DayMs;
        var overdueLimit = OverdueWindowDays * DayMs;
        return dueAt - now <= window && now - dueAt <= overdueLimit;
    }

    public static string KeyFor(ReminderScheduleItem item, string severity) =>
        $"{item.Id}|{severity}|{item.DueAt ?? 0}";

    /// <summary>
    /// Sélectionne les alertes à afficher : non lues (absentes de la liste), non reportées,
    /// dans la fenêtre de pré-alerte de leur catégorie, non déjà notifiées.
    /// </summary>
    public static List<PendingReminderAlert> SelectPending(
        IEnumerable<ReminderScheduleItem> items,
        IEnumerable<string> alreadyNotifiedKeys,
        bool notificationsEnabled,
        bool quietHoursNow,
        long now,
        int defaultLeadDays = 30)
    {
        if (!notificationsEnabled || quietHoursNow) return new List<PendingReminderAlert>();
        var notified = alreadyNotifiedKeys as ISet<string> ?? alreadyNotifiedKeys.ToHashSet(StringComparer.Ordinal);
        var pending = new List<PendingReminderAlert>();
        foreach (var item in items)
        {
            if (item.SnoozedUntil is > 0 && item.SnoozedUntil > now) continue;
            if (item.DueAt is not > 0)
            {
                // Rappels sans échéance (stock bas) : toujours actifs.
                var sev = string.IsNullOrWhiteSpace(item.Severity) ? "ATTENTION" : item.Severity;
                var key = KeyFor(item, sev);
                if (!notified.Contains(key)) pending.Add(new PendingReminderAlert(key, item, sev));
                continue;
            }
            var lead = DefaultLeadDays.TryGetValue(item.Category.ToUpperInvariant(), out var d) ? d : defaultLeadDays;
            if (!IsInLeadWindow(item.DueAt.Value, now, lead)) continue;
            var severity = SeverityFor(item.DueAt.Value, now);
            var itemKey = KeyFor(item, severity);
            if (notified.Contains(itemKey)) continue;
            pending.Add(new PendingReminderAlert(itemKey, item, severity));
        }
        return pending;
    }

    public static string PrefixFor(string severity) => severity switch
    {
        "URGENT" => "URGENT — ",
        "ATTENTION" => "IMPORTANT — ",
        _ => ""
    };
}

/// <summary>Stockage JSON local du plan de rappels (léger, un seul petit fichier).</summary>
public sealed class ReminderScheduleStore
{
    private readonly string _path;

    public ReminderScheduleStore(string? path = null)
    {
        _path = path ?? Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "CompanyGuard",
            "reminder_schedule.json");
    }

    public ReminderScheduleState Load()
    {
        try
        {
            if (!File.Exists(_path)) return new ReminderScheduleState();
            var json = File.ReadAllText(_path);
            return JsonSerializer.Deserialize<ReminderScheduleState>(json) ?? new ReminderScheduleState();
        }
        catch
        {
            return new ReminderScheduleState();
        }
    }

    public void Save(ReminderScheduleState state)
    {
        try
        {
            state.SavedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            if (state.NotifiedKeys.Count > 300)
                state.NotifiedKeys = state.NotifiedKeys.Skip(state.NotifiedKeys.Count - 300).ToList();
            var dir = Path.GetDirectoryName(_path);
            if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
            var tmp = _path + ".tmp";
            File.WriteAllText(tmp, JsonSerializer.Serialize(state, new JsonSerializerOptions { WriteIndented = false }));
            File.Move(tmp, _path, overwrite: true);
        }
        catch
        {
            // Un échec d'écriture ne doit jamais bloquer l'application.
        }
    }
}
