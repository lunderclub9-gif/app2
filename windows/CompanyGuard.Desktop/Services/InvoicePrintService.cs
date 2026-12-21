using System.Windows;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Media;
using CompanyGuard.Desktop.Models;

namespace CompanyGuard.Desktop.Services;

public static class InvoicePrintService
{
    public static bool PrintInvoice(InvoiceEntity invoice, CompanyEntity company)
    {
        var dialog = new PrintDialog();
        if (dialog.ShowDialog() != true) return false;

        var doc = BuildInvoiceFlowDocument(invoice, company);
        doc.PageWidth = dialog.PrintableAreaWidth;
        doc.PageHeight = dialog.PrintableAreaHeight;
        doc.PagePadding = new Thickness(42);
        doc.ColumnWidth = dialog.PrintableAreaWidth;

        dialog.PrintDocument(((IDocumentPaginatorSource)doc).DocumentPaginator, $"Facture {invoice.InvoiceNumber}");
        return true;
    }

    public static FlowDocument BuildInvoiceFlowDocument(InvoiceEntity invoice, CompanyEntity company)
    {
        var doc = new FlowDocument
        {
            FontFamily = new FontFamily("Segoe UI"),
            FontSize = 12,
            Foreground = Brushes.Black,
            Background = Brushes.White
        };

        doc.Blocks.Add(new Paragraph(new Run($"COMPANY GUARD — {company.Name}"))
        {
            FontSize = 20,
            FontWeight = FontWeights.Bold,
            Foreground = new SolidColorBrush(Color.FromRgb(10, 27, 61)),
            Margin = new Thickness(0, 0, 0, 6)
        });

        doc.Blocks.Add(new Paragraph(new Run(
            $"Facture N° {invoice.InvoiceNumber}    |    Date : {Formatters.FormatDate(invoice.IssueDateAt)}    |    Statut : {invoice.Status}"))
        {
            FontWeight = FontWeights.SemiBold,
            Margin = new Thickness(0, 0, 0, 12)
        });

        doc.Blocks.Add(new Paragraph(new Run($"Client : {invoice.CustomerName}")) { Margin = new Thickness(0, 0, 0, 14) });

        doc.Blocks.Add(new Paragraph(new Run("Désignation / Lignes :"))
        {
            FontWeight = FontWeights.Bold,
            Margin = new Thickness(0, 4, 0, 4)
        });
        doc.Blocks.Add(new Paragraph(new Run(invoice.ItemsSummary)) { Margin = new Thickness(0, 0, 0, 16) });

        doc.Blocks.Add(new Paragraph(new Run(
            $"Sous-total HT : {Formatters.FormatCurrency(invoice.SubtotalHt, invoice.Currency)}\n" +
            $"Remise : {invoice.DiscountPercent:0.##} %\n" +
            $"TVA ({invoice.VatRatePercent:0.##} %) : {Formatters.FormatCurrency(invoice.VatAmount, invoice.Currency)}\n" +
            $"TOTAL TTC : {Formatters.FormatCurrency(invoice.TotalTtc, invoice.Currency)}"))
        {
            FontWeight = FontWeights.SemiBold,
            TextAlignment = TextAlignment.Right,
            Margin = new Thickness(0, 10, 0, 24)
        });

        doc.Blocks.Add(new Paragraph(new Run(
            "Document généré localement par COMPANY GUARD Desktop. Ce module ne remplace pas un logiciel comptable certifié."))
        {
            FontSize = 10,
            Foreground = Brushes.Gray
        });

        return doc;
    }
}
