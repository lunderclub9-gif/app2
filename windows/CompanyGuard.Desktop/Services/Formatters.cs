using System.Globalization;
using CompanyGuard.Desktop.Models;

namespace CompanyGuard.Desktop.Services;

public static class Formatters
{
    private static readonly CultureInfo FrenchCulture = new("fr-FR");

    public static string NewUuid() => Guid.NewGuid().ToString();

    public static long NowMs() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    public static string FormatDate(long? epochMs)
    {
        if (epochMs is null or <= 0) return "—";
        return DateTimeOffset.FromUnixTimeMilliseconds(epochMs.Value).ToLocalTime().ToString("dd/MM/yyyy", FrenchCulture);
    }

    public static string FormatDateTime(long? epochMs)
    {
        if (epochMs is null or <= 0) return "—";
        return DateTimeOffset.FromUnixTimeMilliseconds(epochMs.Value).ToLocalTime().ToString("dd/MM/yyyy HH:mm", FrenchCulture);
    }

    public static string FormatCurrency(decimal amount, string currencyCode = "DZD")
    {
        var symbol = currencyCode.ToUpperInvariant() switch
        {
            "DZD" => "DA",
            "EUR" => "€",
            "USD" => "$",
            _ => currencyCode.ToUpperInvariant()
        };
        var rounded = Math.Round(amount, 2, MidpointRounding.AwayFromZero);
        return $"{rounded.ToString("#,##0.00", FrenchCulture)} {symbol}";
    }

    public static string FormatCurrency(double amount, string currencyCode = "DZD")
        => FormatCurrency(Convert.ToDecimal(amount), currencyCode);

    public static InvoiceTotals CalculateInvoiceTotals(
        IEnumerable<(decimal Quantity, decimal UnitPriceHt)> lineItems,
        decimal discountPercent = 0m,
        decimal vatRatePercent = 19.0m)
    {
        var subtotal = 0m;
        foreach (var (qty, price) in lineItems)
            subtotal += qty * price;
        subtotal = Math.Round(subtotal, 2, MidpointRounding.AwayFromZero);

        var safeDiscount = Math.Clamp(discountPercent, 0m, 100m);
        var discountAmount = Math.Round(subtotal * safeDiscount / 100m, 2, MidpointRounding.AwayFromZero);
        var taxableHt = Math.Max(0m, Math.Round(subtotal - discountAmount, 2, MidpointRounding.AwayFromZero));

        var safeVat = Math.Clamp(vatRatePercent, 0m, 50m);
        var vatAmount = Math.Round(taxableHt * safeVat / 100m, 2, MidpointRounding.AwayFromZero);
        var totalTtc = Math.Round(taxableHt + vatAmount, 2, MidpointRounding.AwayFromZero);

        return new InvoiceTotals(subtotal, discountAmount, taxableHt, vatAmount, totalTtc);
    }

    public static long? ParseFrenchOrIsoDate(string? input)
    {
        if (string.IsNullOrWhiteSpace(input)) return null;
        string[] formats = ["dd/MM/yyyy", "yyyy-MM-dd", "dd-MM-yyyy", "dd/MM/yyyy HH:mm"];
        if (DateTimeOffset.TryParseExact(input.Trim(), formats, FrenchCulture, DateTimeStyles.AssumeLocal, out var dto))
            return dto.ToUnixTimeMilliseconds();
        return null;
    }

    public static string FormatFileSize(long bytes)
    {
        if (bytes < 1024) return $"{bytes} o";
        if (bytes < 1024 * 1024) return $"{bytes / 1024} Ko";
        return $"{(bytes / (1024.0 * 1024.0)).ToString("0.0", FrenchCulture)} Mo";
    }
}
