using System.Globalization;
using System.Windows.Data;

namespace CompanyGuard.Desktop.Views;

/// <summary>Compact Segoe MDL2 glyphs for existing REVÊTEMENT navigation destinations.</summary>
public sealed class NavigationGlyphConverter : IValueConverter
{
    public object Convert(object value, Type targetType, object parameter, CultureInfo culture) =>
        value?.ToString() switch
        {
            "DASHBOARD" => "\uE80F",
            "SEARCH" => "\uE721",
            "EMPLOYEES" => "\uE716",
            "VEHICLES" => "\uE804",
            "EQUIPMENT" => "\uE7F4",
            "CONTRACTS" => "\uE8A5",
            "DOCUMENTS" => "\uE8A5",
            "TASKS" => "\uE73A",
            "APPOINTMENTS" => "\uE787",
            "REMINDERS" => "\uE7F4",
            "INVENTORY" => "\uE7B8",
            "INVOICES" => "\uE8C7",
            "TRASH" => "\uE74D",
            "BACKUPS" => "\uE8C8",
            "SETTINGS" => "\uE713",
            _ => "\uE10F"
        };

    public object ConvertBack(object value, Type targetType, object parameter, CultureInfo culture) =>
        Binding.DoNothing;
}
