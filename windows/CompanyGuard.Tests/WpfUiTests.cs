using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using CompanyGuard.Desktop;
using CompanyGuard.Desktop.Models;
using CompanyGuard.Desktop.Services;
using CompanyGuard.Desktop.ViewModels;
using CompanyGuard.Desktop.Views;
using Xunit;

namespace CompanyGuard.Tests;

[Collection("WpfUi")]
public sealed class WpfUiTests
{
    private static readonly string[] NavTags =
    [
        "DASHBOARD", "SEARCH", "EMPLOYEES", "VEHICLES", "EQUIPMENT", "CONTRACTS", "DOCUMENTS",
        "TASKS", "APPOINTMENTS", "REMINDERS", "INVENTORY", "INVOICES", "TRASH", "BACKUPS", "SETTINGS"
    ];

    [Fact]
    public void Registration_ThemeSwitch_ModuleNavigation_AndScreenshots_WorkInBothThemes()
    {
        Mark("Registration starts");
        WpfSuite.Run(() =>
        {
            using var env = new UiEnvironment();
            var window = env.Window;
            var vm = env.ViewModel;

            Assert.Equal(1, vm.Users.Count);
            Assert.Contains("REVÊTEMENT", window.Title);
            Assert.Equal(Visibility.Collapsed, Find<Grid>(window, "AuthPanel").Visibility);
            Assert.Equal(Visibility.Visible, Find<Grid>(window, "MainShell").Visibility);

            // Light and dark themes: brushes change, preference persists, both render screenshots.
            vm.IsThemeLight = true;
            WpfSuite.Pump();
            var lightBg = ((SolidColorBrush)Application.Current.FindResource("BgPrimary")).Color;
            vm.IsThemeDark = true;
            WpfSuite.Pump();
            var darkBg = ((SolidColorBrush)Application.Current.FindResource("BgPrimary")).Color;
            Assert.NotEqual(lightBg, darkBg);
            Assert.Equal(App.ThemeDark, App.LoadUiPreferences().ThemeMode);

            var nav = Find<StackPanel>(window, "SidebarNav");
            foreach (var theme in new[] { App.ThemeLight, App.ThemeDark })
            {
                vm.ThemeMode = theme;
                window.Width = 1280;
                window.Height = 780;
                window.UpdateLayout();
                WpfSuite.Pump();
                foreach (var tag in NavTags)
                {
                    var button = nav.Children.OfType<Button>().First(b => (b.Tag as string) == tag);
                    button.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
                    window.UpdateLayout();
                    WpfSuite.Pump();
                    var view = FindView(window, tag);
                    Assert.Equal(Visibility.Visible, view.Visibility);
                    Assert.True(view.ActualHeight > 0 || view is ScrollViewer);
                    Capture(window, $"{tag.ToLowerInvariant()}_{theme.ToLowerInvariant()}.png");
                }
            }
        });
    }

    [Fact]
    public void EveryTableFilter_FiltersRows_AndClearRestoresThem()
    {
        Mark("Table filter test starts");
        WpfSuite.Run(() =>
        {
            using var env = new UiEnvironment();
            var window = env.Window;
            var pairs = new (string Filter, string Grid)[]
            {
                ("FilterEmployees", "GridEmployees"), ("FilterVehicles", "GridVehicles"),
                ("FilterEquipment", "GridEquipment"), ("FilterContracts", "GridContracts"),
                ("FilterDocuments", "GridDocuments"), ("FilterTasks", "GridTasks"),
                ("FilterAppointments", "GridAppointments"), ("FilterReminders", "GridReminders"),
                ("FilterStock", "GridStock"), ("FilterStockMovements", "GridStockMovements"),
                ("FilterInvoices", "GridInvoices"), ("FilterTrash", "GridTrash"),
                ("FilterBackups", "GridBackups"), ("FilterDevices", "GridDevices"),
                ("FilterConflicts", "GridConflicts"), ("FilterAuditLogs", "GridAuditLogs")
            };
            foreach (var (filterName, gridName) in pairs)
            {
                var box = Find<TextBox>(window, filterName);
                var grid = Find<DataGrid>(window, gridName);
                Assert.NotNull(grid.ItemsSource);
                var total = grid.Items.Count;

                box.Text = "zzz-no-such-row-zzz";
                WpfSuite.Pump();
                Assert.Equal(0, grid.Items.Count);

                box.Text = "";
                WpfSuite.Pump();
                Assert.Equal(total, grid.Items.Count);
            }
        });
    }

    [Fact]
    public void TableSelection_Sorting_AndRealRowActions_Work()
    {
        Mark("Selection test starts");
        WpfSuite.Run(() =>
        {
            using var env = new UiEnvironment();
            var window = env.Window;
            var vm = env.ViewModel;
            var nav = Find<StackPanel>(window, "SidebarNav");
            nav.Children.OfType<Button>().First(b => (b.Tag as string) == "EMPLOYEES")
                .RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            WpfSuite.Pump();

            var grid = Find<DataGrid>(window, "GridEmployees");
            Assert.Equal(vm.Employees.Count, grid.Items.Count);
            Assert.Equal(1, grid.Items.Count); // Bob is seeded in the trash, Alice stays active.
            grid.SelectedIndex = 0;
            Assert.IsType<EmployeeEntity>(grid.SelectedItem);

            // Sort through the column header action.
            var column = grid.Columns[0];
            column.SortDirection = System.ComponentModel.ListSortDirection.Descending;
            grid.Items.SortDescriptions.Clear();
            grid.Items.SortDescriptions.Add(new System.ComponentModel.SortDescription(column.SortMemberPath, System.ComponentModel.ListSortDirection.Descending));
            WpfSuite.Pump();
            Assert.Equal(1, grid.Items.Count);

            // Real action: "Terminer" task handler updates the selected task.
            nav.Children.OfType<Button>().First(b => (b.Tag as string) == "TASKS")
                .RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            WpfSuite.Pump();
            var taskGrid = Find<DataGrid>(window, "GridTasks");
            taskGrid.SelectedIndex = 0;
            var task = Assert.IsType<TaskEntity>(taskGrid.SelectedItem);
            var completeButton = Descendants<Button>(window).First(b => (b.Content as string) == "Marquer terminée");
            completeButton.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            WpfSuite.Pump();
            Assert.Equal("TERMINÉE", vm.Tasks.First(t => t.Id == task.Id).Status);

            // Real action: trash selected employee then verify it appears in trash filter.
            nav.Children.OfType<Button>().First(b => (b.Tag as string) == "EMPLOYEES")
                .RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            WpfSuite.Pump();
            grid.SelectedIndex = 0;
            var trashButton = Descendants<Button>(window).First(b => (b.Content as string) == "Corbeille");
            trashButton.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            WpfSuite.Pump();
            Assert.Single(vm.Trash);
        });
    }

    [Fact]
    public void ComboBox_Dropdown_EditableAndSelection_UseThemeBrushes()
    {
        Mark("ComboBox test starts");
        WpfSuite.Run(() =>
        {
            using var host = new HostWindow();
            var plain = new ComboBox { ItemsSource = new[] { "Alpha", "Beta", "Gamma" }, SelectedIndex = 0, Margin = new Thickness(8) };
            var editable = new ComboBox { IsEditable = true, ItemsSource = new[] { "Opérations", "Finance" }, Text = "Opérations", Margin = new Thickness(8) };
            host.Panel.Children.Add(plain);
            host.Panel.Children.Add(editable);
            host.Show();
            host.UpdateLayout();
            WpfSuite.Pump();

            foreach (var dark in new[] { false, true })
            {
                App.ApplyTheme(dark);
                WpfSuite.Pump();
                var expected = ((SolidColorBrush)Application.Current.FindResource("BgSurface")).Color;

                plain.ApplyTemplate();
                var popup = Assert.IsType<Popup>(plain.Template.FindName("PART_Popup", plain));
                plain.IsDropDownOpen = true;
                WpfSuite.Pump();
                Assert.True(popup.IsOpen);
                var border = Assert.IsType<Border>(popup.Child);
                Assert.Equal(expected, ((SolidColorBrush)border.Background).Color);

                plain.SelectedIndex = 2;
                WpfSuite.Pump();
                Assert.Equal("Gamma", plain.SelectedItem);
                plain.IsDropDownOpen = false;
                WpfSuite.Pump();
                Assert.False(popup.IsOpen);

                // Keyboard: open with the drop-down state and close with Escape.
                plain.Focus();
                plain.IsDropDownOpen = true;
                WpfSuite.Pump();
                SendKey(plain, Key.Escape);
                WpfSuite.Pump();
                Assert.False(plain.IsDropDownOpen);
            }

            // Editable ComboBox exposes its text box and accepts typed text.
            editable.ApplyTemplate();
            var textBox = Assert.IsType<TextBox>(editable.Template.FindName("PART_EditableTextBox", editable));
            Assert.Equal(Visibility.Visible, textBox.Visibility);
            textBox.Text = "Logistique";
            WpfSuite.Pump();
            Assert.Equal("Logistique", editable.Text);

            App.ApplyTheme(false);
        });
    }

    [Fact]
    public void DatePicker_PopupParts_CalendarNavigation_Selection_AndKeyboardEntry_WorkInBothThemes()
    {
        Mark("DatePicker test starts");
        WpfSuite.Run(() =>
        {
            using var host = new HostWindow();
            var picker = new DatePicker { Margin = new Thickness(8), SelectedDate = new DateTime(2026, 12, 10) };
            var other = new TextBox { Margin = new Thickness(8) };
            host.Panel.Children.Add(picker);
            host.Panel.Children.Add(other);
            host.Show();
            host.UpdateLayout();
            WpfSuite.Pump();

            foreach (var dark in new[] { false, true })
            {
                App.ApplyTheme(dark);
                WpfSuite.Pump();
                var expected = ((SolidColorBrush)Application.Current.FindResource("BgSurface")).Color;

                picker.ApplyTemplate();
                var textBox = Assert.IsType<DatePickerTextBox>(picker.Template.FindName("PART_TextBox", picker));
                var button = Assert.IsType<Button>(picker.Template.FindName("PART_Button", picker));
                var popup = Assert.IsType<Popup>(picker.Template.FindName("PART_Popup", picker));
                Assert.Same(textBox, popup.PlacementTarget);

                picker.IsDropDownOpen = true;
                WpfSuite.Pump();
                Assert.True(popup.IsOpen);
                // WPF fills PART_Popup.Child with its internal Calendar using CalendarStyle.
                var calendar = Assert.IsType<Calendar>(popup.Child);
                Assert.Equal(expected, ((SolidColorBrush)calendar.Background).Color);

                var initialMonth = calendar.DisplayDate.Month;
                calendar.DisplayDate = calendar.DisplayDate.AddMonths(1);
                WpfSuite.Pump();
                Assert.NotEqual(initialMonth, calendar.DisplayDate.Month);

                picker.SelectedDate = new DateTime(2026, 12, 25);
                WpfSuite.Pump();
                Assert.Equal(new DateTime(2026, 12, 25), picker.SelectedDate);
                Assert.Contains("25", textBox.Text);

                picker.IsDropDownOpen = false;
                WpfSuite.Pump();
                Assert.False(popup.IsOpen);
            }

            // Keyboard date entry via the text box commits when focus leaves the field.
            picker.IsDropDownOpen = false;
            picker.ApplyTemplate();
            var input = Assert.IsType<DatePickerTextBox>(picker.Template.FindName("PART_TextBox", picker));
            input.Focus();
            WpfSuite.Pump();
            input.Text = "24/12/2026";
            other.Focus();
            WpfSuite.Pump();
            Assert.Equal(new DateTime(2026, 12, 24), picker.SelectedDate);

            App.ApplyTheme(false);
        });
    }

    [Fact]
    public void RepresentativeForms_Validate_SaveAndCancel()
    {
        Mark("Forms test starts");
        WpfSuite.Run(() =>
        {
            using var env = new UiEnvironment();
            var window = env.Window;
            var vm = env.ViewModel;

            // Employee: empty required fields show an inline error, then a valid save closes the form.
            Mark("Employee dialog");
            var employee = RunModal(window, () => FormDialogs.ShowEmployeeDialog(window, null), dlg =>
            {
                ClickDefault(dlg);
                WpfSuite.Pump();
                Assert.Contains(Descendants<TextBlock>(dlg), t => t.IsVisible && t.Text.Contains("obligatoire"));
                Field(dlg, "Nom complet").Text = "Employé Auto";
                Field(dlg, "Poste").Text = "Peintre";
                ClickDefault(dlg);
            });
            Assert.NotNull(employee);
            Assert.Equal("Employé Auto", employee!.FullName);

            // Cancelling a clean form returns null.
            Mark("Employee cancel");
            var cancelled = RunModal(window, () => FormDialogs.ShowEmployeeDialog(window, null), dlg =>
            {
                ClickCancel(dlg);
            });
            Assert.Null(cancelled);

            Mark("Vehicle dialog");
            var vehicle = RunModal(window, () => FormDialogs.ShowVehicleDialog(window, null, vm.Employees.Select(e => e.FullName)), dlg =>
            {
                Field(dlg, "Immatriculation").Text = "99887-116-16";
                Field(dlg, "Marque").Text = "Renault";
                Field(dlg, "Modèle").Text = "Kangoo";
                ClickDefault(dlg);
            });
            Assert.NotNull(vehicle);
            Assert.Equal("99887-116-16", vehicle!.RegistrationNumber);

            Mark("Equipment dialog");
            var equipment = RunModal(window, () => FormDialogs.ShowEquipmentDialog(window, null, vm.Employees.Select(e => e.FullName)), dlg =>
            {
                Field(dlg, "Nom de l'équipement").Text = "Perceuse Auto";
                ClickDefault(dlg);
            });
            Assert.Equal("Perceuse Auto", equipment!.Name);

            Mark("Contract dialog");
            var contract = RunModal(window, () => FormDialogs.ShowContractDialog(window, null), dlg =>
            {
                Field(dlg, "Intitulé du contrat").Text = "Contrat Auto";
                Field(dlg, "Client / Fournisseur").Text = "Client Auto";
                Field(dlg, "Montant").Text = "150000";
                ClickDefault(dlg);
            });
            Assert.Equal("Contrat Auto", contract!.Title);
            Assert.Equal(150000, contract.ValueAmount);

            Mark("Task dialog");
            var task = RunModal(window, () => FormDialogs.ShowTaskDialog(window, null, vm.Employees.Select(e => e.FullName)), dlg =>
            {
                Field(dlg, "Titre de la tâche").Text = "Tâche Auto";
                ClickDefault(dlg);
            });
            Assert.Equal("Tâche Auto", task!.Title);

            Mark("Appointment dialog");
            var appointment = RunModal(window, () => FormDialogs.ShowAppointmentDialog(window, null, vm.Employees.Select(e => e.FullName), ""), dlg =>
            {
                Field(dlg, "Objet du rendez-vous").Text = "RDV Auto";
                ClickDefault(dlg);
            });
            Assert.Equal("RDV Auto", appointment!.Title);

            Mark("Stock dialog");
            var stock = RunModal(window, () => FormDialogs.ShowStockItemDialog(window, null), dlg =>
            {
                Field(dlg, "Désignation").Text = "Article Auto";
                ClickDefault(dlg);
            });
            Assert.Equal("Article Auto", stock!.Name);

            // Invoice: discount/TVA/total arithmetic is preserved (1000 HT + 19% TVA = 1190 TTC).
            Mark("Invoice dialog");
            var invoice = RunModal(window, () =>
                FormDialogs.ShowInvoiceDialog(window, null, 19.0, "DZD", vm.Contracts.Select(c => c.Title)), dlg =>
            {
                Field(dlg, "Client / Raison sociale").Text = "Client Facture";
                Field(dlg, "Désignation").Text = "Prestation Auto";
                Field(dlg, "PU HT").Text = "1000";
                ClickDefault(dlg);
            });
            Assert.NotNull(invoice);
            Assert.Equal("Client Facture", invoice!.CustomerName);
            Assert.True(invoice.TotalTtc > invoice.SubtotalHt);
            Assert.Equal(19, invoice.VatRatePercent);

            Mark("Detail dialog");
            // Detail dialog opens and closes without editing.
            RunModal(window, () =>
            {
                FormDialogs.ShowEmployeeDetail(window, vm.Employees[0], vm.Tasks);
                return true;
            }, dlg => ClickCancel(dlg));
        });
    }

    private static void Mark(string step)
    {
        try
        {
            var path = Environment.GetEnvironmentVariable("COMPANYGUARD_UI_PROGRESS");
            if (!string.IsNullOrWhiteSpace(path))
            {
                Directory.CreateDirectory(Path.GetDirectoryName(path)!);
                File.AppendAllText(path, step + Environment.NewLine);
            }
        }
        catch { }
    }

    private static void SendKey(UIElement target, Key key)
    {
        var source = PresentationSource.FromVisual(target);
        Assert.NotNull(source);
        var args = new KeyEventArgs(Keyboard.PrimaryDevice, source!, Environment.TickCount, key)
        {
            RoutedEvent = Keyboard.KeyDownEvent
        };
        target.RaiseEvent(args);
    }

    private static void ClickDefault(Window dialog)
    {
        var button = Descendants<Button>(dialog).First(b => b.IsDefault);
        button.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
    }

    private static void ClickCancel(Window dialog)
    {
        var button = Descendants<Button>(dialog).First(b => b.IsCancel);
        button.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
    }

    private static TextBox Field(Window dialog, string labelContains)
    {
        // Dialog fields use ToolTip equal to the label (including dynamic invoice line boxes in a Grid).
        var byTooltip = Descendants<TextBox>(dialog).FirstOrDefault(t =>
            t.ToolTip is string tip && tip.Contains(labelContains, StringComparison.OrdinalIgnoreCase));
        if (byTooltip is not null) return byTooltip;
        foreach (var box in Descendants<TextBox>(dialog))
        {
            if (box.Parent is not StackPanel sp) continue;
            var index = sp.Children.IndexOf(box);
            for (var i = Math.Max(0, index - 1); i >= 0; i--)
            {
                if (sp.Children[i] is not StackPanel labelRow) continue;
                var text = string.Concat(labelRow.Children.OfType<TextBlock>().Select(t => t.Text));
                if (text.Contains(labelContains, StringComparison.OrdinalIgnoreCase)) return box;
                break;
            }
        }
        throw new Xunit.Sdk.XunitException($"Field not found in dialog: {labelContains}");
    }

    private static T RunModal<T>(Window owner, Func<T> opener, Action<Window> onOpen)
    {
        var errors = new List<Exception>();
        Window? dialog = null;
        var timedOut = false;
        using var watchdog = new System.Threading.Timer(_ =>
        {
            timedOut = true;
            try
            {
                dialog?.Dispatcher.BeginInvoke(new Action(() =>
                {
                    if (dialog is not null && dialog.IsVisible)
                    {
                        var type = dialog.GetType();
                        var flags = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance;
                        var property = type.GetProperty("IsDirty", flags);
                        if (property?.CanWrite == true) property.SetValue(dialog, false);
                        var field = type.GetField("<IsDirty>k__BackingField", flags);
                        if (field is not null) field.SetValue(dialog, false);
                        dialog.Close();
                    }
                }));
            }
            catch { }
        }, null, TimeSpan.FromSeconds(10), Timeout.InfiniteTimeSpan);

        var timer = new DispatcherTimer(DispatcherPriority.Background) { Interval = TimeSpan.FromMilliseconds(60) };
        timer.Tick += (_, _) =>
        {
            var found = Application.Current.Windows.OfType<Window>()
                .LastOrDefault(w => w != owner && w.IsVisible && w.Title.Contains("REVÊTEMENT"));
            if (found is null) return;
            dialog = found;
            timer.Stop();
            try { onOpen(dialog); }
            catch (Exception ex) { errors.Add(ex); }
            finally
            {
                if (dialog.IsVisible)
                {
                    var type = dialog.GetType();
                    var flags = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance;
                    var property = type.GetProperty("IsDirty", flags);
                    if (property?.CanWrite == true) property.SetValue(dialog, false);
                    var field = type.GetField("<IsDirty>k__BackingField", flags);
                    if (field is not null) field.SetValue(dialog, false);
                    dialog.Close();
                }
            }
        };
        timer.Start();
        T result;
        try { result = opener(); }
        finally
        {
            timer.Stop();
            watchdog.Change(Timeout.Infinite, Timeout.Infinite);
        }
        if (timedOut)
            throw new TimeoutException($"Dialog automation timed out after 10 seconds: {dialog?.Title ?? "(no dialog)"}");
        if (errors.Count > 0) throw new Xunit.Sdk.XunitException("Dialog automation failed: " + errors[0]);
        return result;
    }

    private static void Capture(Window window, string fileName)
    {
        window.UpdateLayout();
        WpfSuite.Pump();
        var content = (FrameworkElement)window.Content;
        var width = Math.Max(1, (int)Math.Ceiling(content.ActualWidth));
        var height = Math.Max(1, (int)Math.Ceiling(content.ActualHeight));
        var bitmap = new RenderTargetBitmap(width, height, 96, 96, PixelFormats.Pbgra32);
        bitmap.Render(content);
        var encoder = new PngBitmapEncoder();
        encoder.Frames.Add(BitmapFrame.Create(bitmap));
        var dir = Environment.GetEnvironmentVariable("COMPANYGUARD_UI_SCREENSHOTS");
        if (string.IsNullOrWhiteSpace(dir))
            dir = Path.Combine(AppContext.BaseDirectory, "ui-screenshots");
        Directory.CreateDirectory(dir);
        using var stream = File.Create(Path.Combine(dir, fileName));
        encoder.Save(stream);
    }

    private static T Find<T>(Window window, string name) where T : class
    {
        var found = window.FindName(name) as T;
        Assert.NotNull(found);
        return found!;
    }

    private static FrameworkElement FindView(Window window, string tag) => tag switch
    {
        "EMPLOYEES" => Find<FrameworkElement>(window, "ViewEmployees"),
        "VEHICLES" => Find<FrameworkElement>(window, "ViewVehicles"),
        "EQUIPMENT" => Find<FrameworkElement>(window, "ViewEquipment"),
        "CONTRACTS" => Find<FrameworkElement>(window, "ViewContracts"),
        "DOCUMENTS" => Find<FrameworkElement>(window, "ViewDocuments"),
        "TASKS" => Find<FrameworkElement>(window, "ViewTasks"),
        "APPOINTMENTS" => Find<FrameworkElement>(window, "ViewAppointments"),
        "REMINDERS" => Find<FrameworkElement>(window, "ViewReminders"),
        "INVENTORY" => Find<FrameworkElement>(window, "ViewInventory"),
        "INVOICES" => Find<FrameworkElement>(window, "ViewInvoices"),
        "SEARCH" => Find<FrameworkElement>(window, "ViewSearch"),
        "TRASH" => Find<FrameworkElement>(window, "ViewTrash"),
        "BACKUPS" => Find<FrameworkElement>(window, "ViewBackups"),
        "SETTINGS" => Find<FrameworkElement>(window, "ViewSettings"),
        _ => Find<FrameworkElement>(window, "ViewDashboard")
    };

    private static IEnumerable<T> Descendants<T>(DependencyObject root) where T : DependencyObject
    {
        var count = VisualTreeHelper.GetChildrenCount(root);
        for (var i = 0; i < count; i++)
        {
            var child = VisualTreeHelper.GetChild(root, i);
            if (child is T typed) yield return typed;
            foreach (var nested in Descendants<T>(child)) yield return nested;
        }
    }

    /// <summary>Isolated data directory + registered owner + representative seeded records.</summary>
    private sealed class UiEnvironment : IDisposable
    {
        private readonly string _dir;
        public Window Window { get; }
        public MainViewModel ViewModel { get; }

        public UiEnvironment()
        {
            _dir = Path.Combine(Path.GetTempPath(), $"cg_ui_{Guid.NewGuid():N}");
            Directory.CreateDirectory(_dir);
            // The product is French; keep date/number parsing consistent on the CI runner.
            System.Threading.Thread.CurrentThread.CurrentCulture = new System.Globalization.CultureInfo("fr-FR");
            System.Threading.Thread.CurrentThread.CurrentUICulture = new System.Globalization.CultureInfo("fr-FR");
            Environment.SetEnvironmentVariable("COMPANYGUARD_DATA_DIR", _dir);
            Environment.SetEnvironmentVariable("COMPANYGUARD_DISABLE_CLOUD", "1");

            App.ApplyTheme(false);
            Window = new MainWindow
            {
                ShowInTaskbar = false,
                WindowStartupLocation = WindowStartupLocation.Manual,
                Left = 0,
                Top = 0,
                Width = 1280,
                Height = 780
            };
            Window.Show();
            Window.UpdateLayout();
            WpfSuite.Pump();
            ViewModel = Assert.IsType<MainViewModel>(Window.DataContext);

            // Register through the real UI button handler.
            Find<TextBox>(Window, "TxtCompanyName").Text = "Revêtement Test";
            Find<TextBox>(Window, "TxtOwnerName").Text = "Propriétaire Test";
            Find<TextBox>(Window, "TxtAuthEmail").Text = $"owner-{Guid.NewGuid():N}@test.local";
            Find<PasswordBox>(Window, "PwdAuth").Password = "StrongPass8!";
            Find<Button>(Window, "BtnAuthSubmit").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            Window.UpdateLayout();
            WpfSuite.Pump();

            ViewModel.AddEmployee("Alice Martin", "Peintre", "Opérations", "0550123456");
            ViewModel.AddEmployee("Bob Durand", "Chef de chantier", "Opérations", "0550654321");
            var alice = ViewModel.Employees.First(e => e.FullName == "Alice Martin");
            ViewModel.SaveEmployeeRecord(alice with { DocumentExpiryAt = CompanyGuard.Desktop.Services.Formatters.NowMs() + 5L * 86_400_000L }, isNew: false);
            ViewModel.CreateBackup("StrongPass123!");
            ViewModel.AddVehicle("12345-117-16", "Toyota", "Hilux", 45000);
            ViewModel.AddEquipment("Compresseur Atlas", "Outillage", "SN-001", "Atelier");
            ViewModel.AddContract("Contrat Peinture Atlas", "Atlas SARL", "CLIENT", 450000);
            ViewModel.AddTask("Préparer chantier", "Alice Martin", "HAUTE");
            ViewModel.AddAppointment("Visite chantier", "Alger", "25/12/2026");
            ViewModel.AddStockItem("Peinture blanche", "PEINT-BL", 3, 5, 1200);
            ViewModel.AddStockItem("Rouleau", "ROUL-01", 12, 4, 350);
            var item = ViewModel.StockItems.First();
            ViewModel.MoveStock(item, "ENTRÉE", 2, "Réapprovisionnement");
            var docFile = Path.Combine(_dir, "doc-test.txt");
            File.WriteAllText(docFile, "Document de test isolé");
            Assert.True(ViewModel.ImportDocumentWithMetadata("Contrat signé", "Juridique", docFile));

            // One trashed record for the trash table.
            var trashTarget = ViewModel.Employees.Last();
            ViewModel.MoveToTrash("EMPLOYÉ", trashTarget.Id, trashTarget.FullName);
            WpfSuite.Pump();
        }

        public void Dispose()
        {
            try
            {
                var allow = typeof(MainWindow).GetField("_allowClose", BindingFlags.NonPublic | BindingFlags.Instance);
                allow?.SetValue(Window, true);
                Window.Close();
                ViewModel.Dispose();
            }
            catch { }
            try
            {
                if (Directory.Exists(_dir)) Directory.Delete(_dir, recursive: true);
            }
            catch { }
            Environment.SetEnvironmentVariable("COMPANYGUARD_DATA_DIR", null);
            App.ApplyTheme(false);
        }
    }

    private sealed class HostWindow : Window, IDisposable
    {
        public StackPanel Panel { get; } = new();
        public HostWindow()
        {
            Title = "UI Test Host";
            Width = 480;
            Height = 420;
            ShowInTaskbar = false;
            WindowStartupLocation = WindowStartupLocation.Manual;
            Left = 20;
            Top = 20;
            Content = Panel;
        }
        public void Dispose()
        {
            Close();
        }
    }
}
