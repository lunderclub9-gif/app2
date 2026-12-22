using System.IO;
using CompanyGuard.Desktop.Services;
using Xunit;

namespace CompanyGuard.Tests;

public sealed class ReminderLifecycleTests
{
    private const long Now = 1_800_000_000_000L;

    private static ReminderScheduleItem Item(string id, long? dueAt, string category = "VÉHICULE", long? snoozedUntil = null) =>
        new() { Id = id, Title = "Rappel " + id, Subtitle = "Détail", Category = category, DueAt = dueAt, SnoozedUntil = snoozedUntil };

    [Fact]
    public void Severity_UsesThreeLevels_ByDaysLeft()
    {
        Assert.Equal("URGENT", ReminderLifecycleRules.SeverityFor(Now + 1 * ReminderLifecycleRules.DayMs, Now));
        Assert.Equal("URGENT", ReminderLifecycleRules.SeverityFor(Now - 2 * ReminderLifecycleRules.DayMs, Now));
        Assert.Equal("ATTENTION", ReminderLifecycleRules.SeverityFor(Now + 5 * ReminderLifecycleRules.DayMs, Now));
        Assert.Equal("INFO", ReminderLifecycleRules.SeverityFor(Now + 20 * ReminderLifecycleRules.DayMs, Now));
    }

    [Fact]
    public void LeadWindow_IsCategorySpecific()
    {
        var due = Now + 20 * ReminderLifecycleRules.DayMs;
        Assert.True(ReminderLifecycleRules.IsInLeadWindow(due, Now, 30)); // véhicule / contrat
        Assert.False(ReminderLifecycleRules.IsInLeadWindow(due, Now, 7)); // tâche / facture
        var farPast = Now - 10 * ReminderLifecycleRules.DayMs;
        Assert.False(ReminderLifecycleRules.IsInLeadWindow(farPast, Now, 30));
    }

    [Fact]
    public void SelectPending_NotifiesInsideLeadWindow_OncePerSeverity()
    {
        var items = new[]
        {
            Item("veh-1", Now + 20 * ReminderLifecycleRules.DayMs, "VÉHICULE"),
            Item("task-1", Now + 20 * ReminderLifecycleRules.DayMs, "TÂCHE"),
        };
        var first = ReminderLifecycleRules.SelectPending(items, Array.Empty<string>(), true, false, Now);
        Assert.Single(first);
        Assert.Equal("veh-1", first[0].Item.Id);
        Assert.Equal("INFO", first[0].Severity);

        var second = ReminderLifecycleRules.SelectPending(items, first.Select(p => p.Key), true, false, Now);
        Assert.Empty(second);
    }

    [Fact]
    public void SelectPending_RespectsDisabledQuietHoursAndSnooze()
    {
        var dueSoon = Item("a", Now + ReminderLifecycleRules.DayMs, "TÂCHE");
        var snoozed = Item("b", Now + ReminderLifecycleRules.DayMs, "TÂCHE", snoozedUntil: Now + 3600_000L);
        Assert.Empty(ReminderLifecycleRules.SelectPending(new[] { dueSoon }, Array.Empty<string>(), false, false, Now));
        Assert.Empty(ReminderLifecycleRules.SelectPending(new[] { dueSoon }, Array.Empty<string>(), true, true, Now));
        var pending = ReminderLifecycleRules.SelectPending(new[] { dueSoon, snoozed }, Array.Empty<string>(), true, false, Now);
        Assert.Single(pending);
        Assert.Equal("a", pending[0].Item.Id);
    }

    [Fact]
    public void SnoozeExpires_AndReminderNotifiesAgain()
    {
        var item = Item("s", Now + ReminderLifecycleRules.DayMs, "TÂCHE", snoozedUntil: Now - 1000);
        var pending = ReminderLifecycleRules.SelectPending(new[] { item }, Array.Empty<string>(), true, false, Now);
        Assert.Single(pending);
        Assert.Equal("URGENT", pending[0].Severity);
        Assert.Equal("URGENT — ", ReminderLifecycleRules.PrefixFor("URGENT"));
        Assert.Equal("IMPORTANT — ", ReminderLifecycleRules.PrefixFor("ATTENTION"));
        Assert.Equal("", ReminderLifecycleRules.PrefixFor("INFO"));
    }

    [Fact]
    public void ScheduleStore_PersistsItemsAndNotifiedKeys_AcrossRestart()
    {
        var dir = Path.Combine(Path.GetTempPath(), $"cg_schedule_{Guid.NewGuid():N}");
        var path = Path.Combine(dir, "reminder_schedule.json");
        try
        {
            var store = new ReminderScheduleStore(path);
            var state = new ReminderScheduleState
            {
                Items = { Item("persist-1", Now + ReminderLifecycleRules.DayMs, "CONTRAT") },
                NotifiedKeys = { "persist-1|URGENT|0" }
            };
            store.Save(state);

            var reloaded = new ReminderScheduleStore(path).Load();
            Assert.Single(reloaded.Items);
            Assert.Equal("persist-1", reloaded.Items[0].Id);
            Assert.Equal("CONTRAT", reloaded.Items[0].Category);
            Assert.Contains("persist-1|URGENT|0", reloaded.NotifiedKeys);
        }
        finally
        {
            if (Directory.Exists(dir)) Directory.Delete(dir, recursive: true);
        }
    }
}
