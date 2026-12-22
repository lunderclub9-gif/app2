using System.Globalization;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Data;
using System.Windows.Media;
using CompanyGuard.Desktop.Models;
using CompanyGuard.Desktop.ViewModels;

namespace CompanyGuard.Desktop.Views;

public partial class MainWindow : Window
{
    private readonly MainViewModel _vm = new();
    private readonly Dictionary<TextBox, DataGrid> _tableFilters = new();
    private bool _allowClose;

    public MainWindow()
    {
        InitializeComponent();
        DataContext = _vm;
        Loaded += (_, _) => AttachTableFilters();
        _vm.OpenRemindersRequested += RestoreFromTrayToReminders;
        _vm.ExitRequested += () => { _allowClose = true; Close(); };
        Closing += OnClosingWindow;
        _vm.SessionAutoLocked += () => Dispatcher.Invoke(() =>
        {
            MainShell.Visibility = Visibility.Collapsed;
            AuthPanel.Visibility = Visibility.Visible;
            _vm.IsRegisterMode = false;
            SyncAuthModeUi();
        });
        PreviewMouseMove += (_, _) => _vm.RecordUserActivity();
        PreviewKeyDown += (_, _) => _vm.RecordUserActivity();
        SyncAuthModeUi();
    }

    protected override void OnClosed(EventArgs e)
    {
        _vm.Dispose();
        base.OnClosed(e);
    }

    // Fermer la fenêtre la masque : l'icône de notification continue les rappels.
    // « Quitter REVÊTEMENT » dans le menu de l'icône termine réellement le processus.
    private void OnClosingWindow(object? sender, System.ComponentModel.CancelEventArgs e)
    {
        if (_allowClose) return;
        e.Cancel = true;
        Hide();
        ShowInTaskbar = false;
        _vm.StatusMessage = "REVÊTEMENT reste actif dans la zone de notification pour les rappels.";
    }

    private void RestoreFromTrayToReminders()
    {
        ShowInTaskbar = true;
        Show();
        if (WindowState == WindowState.Minimized) WindowState = WindowState.Normal;
        Activate();
        ShowModule("REMINDERS");
    }

    private void AttachTableFilters()
    {
        _tableFilters.Clear();
        RegisterFilter(FilterEmployees, GridEmployees);
        RegisterFilter(FilterVehicles, GridVehicles);
        RegisterFilter(FilterEquipment, GridEquipment);
        RegisterFilter(FilterContracts, GridContracts);
        RegisterFilter(FilterDocuments, GridDocuments);
        RegisterFilter(FilterTasks, GridTasks);
        RegisterFilter(FilterAppointments, GridAppointments);
        RegisterFilter(FilterReminders, GridReminders);
        RegisterFilter(FilterStock, GridStock);
        RegisterFilter(FilterStockMovements, GridStockMovements);
        RegisterFilter(FilterInvoices, GridInvoices);
        RegisterFilter(FilterDevices, GridDevices);
        RegisterFilter(FilterConflicts, GridConflicts);
        RegisterFilter(FilterAuditLogs, GridAuditLogs);
        RegisterFilter(FilterTrash, GridTrash);
        RegisterFilter(FilterBackups, GridBackups);
    }

    private void RegisterFilter(TextBox box, DataGrid grid)
    {
        _tableFilters[box] = grid;
        box.TextChanged += TableFilter_TextChanged;
    }

    private void TableFilter_TextChanged(object sender, TextChangedEventArgs e)
    {
        if (sender is not TextBox box || !_tableFilters.TryGetValue(box, out var grid)) return;
        if (grid.ItemsSource is null) return;

        var view = CollectionViewSource.GetDefaultView(grid.ItemsSource);
        var term = box.Text.Trim();
        if (term.Length == 0)
        {
            view.Filter = null;
            return;
        }
        view.Filter = item => MatchesFilter(item, term);
    }

    private static bool MatchesFilter(object item, string term)
    {
        if (item is null) return false;
        foreach (var prop in item.GetType().GetProperties())
        {
            if (prop.GetIndexParameters().Length > 0) continue;
            var type = prop.PropertyType;
            if (type != typeof(string) && !type.IsValueType) continue;
            var value = prop.GetValue(item)?.ToString();
            if (!string.IsNullOrEmpty(value) && value.Contains(term, StringComparison.OrdinalIgnoreCase)) return true;
        }
        return false;
    }

    private IEnumerable<string> EmployeeNames() =>
        _vm.Employees.Select(x => x.FullName).Where(n => !string.IsNullOrWhiteSpace(n)).Distinct().OrderBy(n => n);

    private IEnumerable<string> ContractTitles() =>
        _vm.Contracts.Select(x => x.Title).Where(t => !string.IsNullOrWhiteSpace(t)).Distinct().OrderBy(t => t);

    private void SyncAuthModeUi()
    {
        RegisterExtraFields.Visibility = _vm.IsRegisterMode ? Visibility.Visible : Visibility.Collapsed;
        BtnAuthSubmit.Content = _vm.IsRegisterMode ? "Créer mon espace" : "Se connecter";
        TxtAuthHeading.Text = _vm.IsRegisterMode ? "Créer votre espace" : "Accéder à votre espace";
        BtnToggleAuthMode.Content = _vm.IsRegisterMode ? "J'ai déjà un compte local" : "Créer un nouvel espace entreprise";
    }

    private void OnToggleAuthMode_Click(object sender, RoutedEventArgs e)
    {
        _vm.IsRegisterMode = !_vm.IsRegisterMode;
        TxtAuthError.Text = "";
        SyncAuthModeUi();
    }

    private async void OnAuthSubmit_Click(object sender, RoutedEventArgs e)
    {
        BtnAuthSubmit.IsEnabled = false;
        try
        {
            _vm.AuthCompanyName = TxtCompanyName.Text;
            _vm.AuthOwnerName = TxtOwnerName.Text;
            _vm.AuthEmail = TxtAuthEmail.Text;

            var ok = _vm.IsRegisterMode
                ? _vm.TryRegister(PwdAuth.Password)
                : await _vm.TryLoginAsync(PwdAuth.Password);
            PwdAuth.Clear();
            TxtAuthError.Text = _vm.AuthError;
            if (ok)
            {
                AuthPanel.Visibility = Visibility.Collapsed;
                MainShell.Visibility = Visibility.Visible;
                ShowModule("DASHBOARD");
                if (_vm.CurrentCompany is not null)
                {
                    SetCurrency.Text = _vm.CurrentCompany.Currency;
                    SetVat.Text = _vm.CurrentCompany.DefaultVatRate.ToString("0.##", CultureInfo.InvariantCulture);
                }
            }
        }
        finally
        {
            BtnAuthSubmit.IsEnabled = true;
        }
    }

    private void OnAfterLogout_Click(object sender, RoutedEventArgs e)
    {
        MainShell.Visibility = Visibility.Collapsed;
        AuthPanel.Visibility = Visibility.Visible;
        _vm.IsRegisterMode = false;
        SyncAuthModeUi();
    }

    private void Nav_Click(object sender, RoutedEventArgs e)
    {
        if (sender is Button { Tag: string tag })
            ShowModule(tag);
    }

    private void ShowModule(string tag)
    {
        _vm.ActiveModule = tag;
        FrameworkElement[] views =
        [
            ViewDashboard, ViewEmployees, ViewVehicles, ViewEquipment, ViewContracts,
            ViewDocuments, ViewTasks, ViewAppointments, ViewReminders, ViewInventory,
            ViewInvoices, ViewSearch, ViewTrash, ViewBackups, ViewSettings
        ];
        foreach (var v in views) v.Visibility = Visibility.Collapsed;

        FrameworkElement target = tag switch
        {
            "EMPLOYEES" => ViewEmployees,
            "VEHICLES" => ViewVehicles,
            "EQUIPMENT" => ViewEquipment,
            "CONTRACTS" => ViewContracts,
            "DOCUMENTS" => ViewDocuments,
            "TASKS" => ViewTasks,
            "APPOINTMENTS" => ViewAppointments,
            "REMINDERS" => ViewReminders,
            "INVENTORY" => ViewInventory,
            "INVOICES" => ViewInvoices,
            "SEARCH" => ViewSearch,
            "TRASH" => ViewTrash,
            "BACKUPS" => ViewBackups,
            "SETTINGS" => ViewSettings,
            _ => ViewDashboard
        };
        target.Visibility = Visibility.Visible;

        // Mise en surbrillance de la navigation active (REVÊTEMENT)
        foreach (var child in SidebarNav.Children)
        {
            if (child is Button btn && btn.Tag is string btnTag)
            {
                var active = btnTag == tag;
                btn.SetResourceReference(BackgroundProperty, active ? "SidebarSelected" : "BgSidebar");
                btn.SetResourceReference(ForegroundProperty, active ? "TextPrimary" : "SidebarTextMuted");
                btn.SetResourceReference(BorderBrushProperty, active ? "AccentBlue" : "SidebarBg");
                btn.FontWeight = active ? FontWeights.SemiBold : FontWeights.Normal;
                if (!active) btn.Background = Brushes.Transparent;
            }
        }
    }

    // ====================== EMPLOYÉS ======================

    private void OpenAddEmployee_Click(object sender, RoutedEventArgs e)
    {
        var created = FormDialogs.ShowEmployeeDialog(this, null);
        if (created is not null) _vm.SaveEmployeeRecord(created, isNew: true);
    }

    private void EditEmployee_Click(object sender, RoutedEventArgs e)
    {
        if (GridEmployees.SelectedItem is not EmployeeEntity emp) { _vm.StatusMessage = "Sélectionnez un employé à modifier."; return; }
        var updated = FormDialogs.ShowEmployeeDialog(this, emp);
        if (updated is not null) _vm.SaveEmployeeRecord(updated, isNew: false);
    }

    private void ViewEmployee_Click(object sender, RoutedEventArgs e)
    {
        if (GridEmployees.SelectedItem is EmployeeEntity emp)
            FormDialogs.ShowEmployeeDetail(this, emp, _vm.Tasks);
    }

    private void TrashEmployee_Click(object sender, RoutedEventArgs e)
    {
        if (GridEmployees.SelectedItem is EmployeeEntity x) _vm.MoveToTrash("EMPLOYÉ", x.Id, x.FullName);
    }

    // ====================== VÉHICULES ======================

    private void OpenAddVehicle_Click(object sender, RoutedEventArgs e)
    {
        var created = FormDialogs.ShowVehicleDialog(this, null, EmployeeNames());
        if (created is not null) _vm.SaveVehicleRecord(created, isNew: true);
    }

    private void EditVehicle_Click(object sender, RoutedEventArgs e)
    {
        if (GridVehicles.SelectedItem is not VehicleEntity veh) { _vm.StatusMessage = "Sélectionnez un véhicule à modifier."; return; }
        var updated = FormDialogs.ShowVehicleDialog(this, veh, EmployeeNames());
        if (updated is not null) _vm.SaveVehicleRecord(updated, isNew: false);
    }

    private void ViewVehicle_Click(object sender, RoutedEventArgs e)
    {
        if (GridVehicles.SelectedItem is VehicleEntity v)
            FormDialogs.ShowVehicleDetail(this, v);
    }

    private void TrashVehicle_Click(object sender, RoutedEventArgs e)
    {
        if (GridVehicles.SelectedItem is VehicleEntity x) _vm.MoveToTrash("VÉHICULE", x.Id, $"{x.Brand} {x.Model}");
    }

    // ====================== ÉQUIPEMENTS ======================

    private void OpenAddEquipment_Click(object sender, RoutedEventArgs e)
    {
        var created = FormDialogs.ShowEquipmentDialog(this, null, EmployeeNames());
        if (created is not null) _vm.SaveEquipmentRecord(created, isNew: true);
    }

    private void EditEquipment_Click(object sender, RoutedEventArgs e)
    {
        if (GridEquipment.SelectedItem is not EquipmentEntity eq) { _vm.StatusMessage = "Sélectionnez un équipement à modifier."; return; }
        var updated = FormDialogs.ShowEquipmentDialog(this, eq, EmployeeNames());
        if (updated is not null) _vm.SaveEquipmentRecord(updated, isNew: false);
    }

    private void ViewEquipment_Click(object sender, RoutedEventArgs e)
    {
        if (GridEquipment.SelectedItem is EquipmentEntity eq)
            FormDialogs.ShowEquipmentDetail(this, eq);
    }

    private void TrashEquipment_Click(object sender, RoutedEventArgs e)
    {
        if (GridEquipment.SelectedItem is EquipmentEntity x) _vm.MoveToTrash("ÉQUIPEMENT", x.Id, x.Name);
    }

    // ====================== CONTRATS ======================

    private void OpenAddContract_Click(object sender, RoutedEventArgs e)
    {
        var created = FormDialogs.ShowContractDialog(this, null);
        if (created is not null) _vm.SaveContractRecord(created, isNew: true);
    }

    private void EditContract_Click(object sender, RoutedEventArgs e)
    {
        if (GridContracts.SelectedItem is not ContractEntity c) { _vm.StatusMessage = "Sélectionnez un contrat à modifier."; return; }
        var updated = FormDialogs.ShowContractDialog(this, c);
        if (updated is not null) _vm.SaveContractRecord(updated, isNew: false);
    }

    private void ViewContract_Click(object sender, RoutedEventArgs e)
    {
        if (GridContracts.SelectedItem is ContractEntity c)
            FormDialogs.ShowContractDetail(this, c);
    }

    private void TrashContract_Click(object sender, RoutedEventArgs e)
    {
        if (GridContracts.SelectedItem is ContractEntity x) _vm.MoveToTrash("CONTRAT", x.Id, x.Title);
    }

    // ====================== DOCUMENTS ======================

    private void ImportDoc_Click(object sender, RoutedEventArgs e)
    {
        var meta = FormDialogs.ShowDocumentImportDialog(this);
        if (meta is not null)
            _vm.ImportDocumentWithMetadata(meta.Value.Title, meta.Value.Category, meta.Value.SourcePath);
    }

    private void ViewDoc_Click(object sender, RoutedEventArgs e)
    {
        if (GridDocuments.SelectedItem is DocAttachmentEntity d)
            FormDialogs.ShowDocumentDetail(this, d);
    }

    private void VerifyDoc_Click(object sender, RoutedEventArgs e)
    {
        if (GridDocuments.SelectedItem is DocAttachmentEntity d) _vm.VerifyDocument(d);
    }

    private void OpenDoc_Click(object sender, RoutedEventArgs e)
    {
        if (GridDocuments.SelectedItem is DocAttachmentEntity d) _vm.OpenDocument(d);
    }

    private void TrashDoc_Click(object sender, RoutedEventArgs e)
    {
        if (GridDocuments.SelectedItem is DocAttachmentEntity d) _vm.MoveToTrash("DOCUMENT", d.Id, d.Title);
    }

    // ====================== TÂCHES ======================

    private void OpenAddTask_Click(object sender, RoutedEventArgs e)
    {
        var created = FormDialogs.ShowTaskDialog(this, null, EmployeeNames());
        if (created is not null) _vm.SaveTaskRecord(created, isNew: true);
    }

    private void EditTask_Click(object sender, RoutedEventArgs e)
    {
        if (GridTasks.SelectedItem is not TaskEntity t) { _vm.StatusMessage = "Sélectionnez une tâche à modifier."; return; }
        var updated = FormDialogs.ShowTaskDialog(this, t, EmployeeNames());
        if (updated is not null) _vm.SaveTaskRecord(updated, isNew: false);
    }

    private void ViewTask_Click(object sender, RoutedEventArgs e)
    {
        if (GridTasks.SelectedItem is TaskEntity t)
            FormDialogs.ShowTaskDetail(this, t);
    }

    private void CompleteTask_Click(object sender, RoutedEventArgs e)
    {
        if (GridTasks.SelectedItem is TaskEntity t) _vm.CompleteTask(t);
    }

    private void TrashTask_Click(object sender, RoutedEventArgs e)
    {
        if (GridTasks.SelectedItem is TaskEntity t) _vm.MoveToTrash("TÂCHE", t.Id, t.Title);
    }

    // ====================== RENDEZ-VOUS ======================

    private void OpenAddAppointment_Click(object sender, RoutedEventArgs e)
    {
        var created = FormDialogs.ShowAppointmentDialog(this, null, EmployeeNames(), _vm.CurrentUser?.FullName ?? "");
        if (created is not null) _vm.SaveAppointmentRecord(created, isNew: true);
    }

    private void EditAppointment_Click(object sender, RoutedEventArgs e)
    {
        if (GridAppointments.SelectedItem is not AppointmentEntity a) { _vm.StatusMessage = "Sélectionnez un rendez-vous à modifier."; return; }
        var updated = FormDialogs.ShowAppointmentDialog(this, a, EmployeeNames());
        if (updated is not null) _vm.SaveAppointmentRecord(updated, isNew: false);
    }

    private void ViewAppointment_Click(object sender, RoutedEventArgs e)
    {
        if (GridAppointments.SelectedItem is AppointmentEntity a)
            FormDialogs.ShowAppointmentDetail(this, a);
    }

    private void TrashAppointment_Click(object sender, RoutedEventArgs e)
    {
        if (GridAppointments.SelectedItem is AppointmentEntity a) _vm.MoveToTrash("RENDEZ-VOUS", a.Id, a.Title);
    }

    // ====================== RAPPELS ======================

    private void ReminderRead_Click(object sender, RoutedEventArgs e)
    {
        if (GridReminders.SelectedItem is DerivedReminder r) _vm.MarkReminderRead(r);
    }

    private void ReminderSnooze_Click(object sender, RoutedEventArgs e)
    {
        if (GridReminders.SelectedItem is DerivedReminder r) _vm.SnoozeReminder(r);
    }

    // ====================== STOCK ======================

    private void OpenAddStock_Click(object sender, RoutedEventArgs e)
    {
        var created = FormDialogs.ShowStockItemDialog(this, null);
        if (created is not null) _vm.SaveStockItemRecord(created, isNew: true);
    }

    private void EditStock_Click(object sender, RoutedEventArgs e)
    {
        if (GridStock.SelectedItem is not StockItemEntity item) { _vm.StatusMessage = "Sélectionnez un article à modifier."; return; }
        var updated = FormDialogs.ShowStockItemDialog(this, item);
        if (updated is not null) _vm.SaveStockItemRecord(updated, isNew: false);
    }

    private void ViewStock_Click(object sender, RoutedEventArgs e)
    {
        if (GridStock.SelectedItem is StockItemEntity item)
            FormDialogs.ShowStockDetail(this, item, _vm.StockMovements);
    }

    private void OpenStockMovement_Click(object sender, RoutedEventArgs e)
    {
        if (GridStock.SelectedItem is not StockItemEntity item) { _vm.StatusMessage = "Sélectionnez un article pour le mouvement."; return; }
        var mov = FormDialogs.ShowStockMovementDialog(this, item);
        if (mov is not null) _vm.MoveStock(item, mov.Value.Type, mov.Value.Qty, mov.Value.Reason);
    }

    private void TrashStock_Click(object sender, RoutedEventArgs e)
    {
        if (GridStock.SelectedItem is StockItemEntity s) _vm.MoveToTrash("STOCK", s.Id, s.Name);
    }

    // ====================== FACTURES ======================

    private void OpenAddInvoice_Click(object sender, RoutedEventArgs e)
    {
        var created = FormDialogs.ShowInvoiceDialog(
            this,
            null,
            _vm.CurrentCompany?.DefaultVatRate ?? 19.0,
            _vm.CurrentCompany?.Currency ?? "DZD",
            ContractTitles()
        );
        if (created is not null) _vm.SaveInvoiceRecord(created, isNew: true);
    }

    private void EditInvoice_Click(object sender, RoutedEventArgs e)
    {
        if (GridInvoices.SelectedItem is not InvoiceEntity inv) { _vm.StatusMessage = "Sélectionnez une facture à modifier."; return; }
        var updated = FormDialogs.ShowInvoiceDialog(
            this,
            inv,
            _vm.CurrentCompany?.DefaultVatRate ?? 19.0,
            _vm.CurrentCompany?.Currency ?? "DZD",
            ContractTitles()
        );
        if (updated is not null) _vm.SaveInvoiceRecord(updated, isNew: false);
    }

    private void ViewInvoice_Click(object sender, RoutedEventArgs e)
    {
        if (GridInvoices.SelectedItem is InvoiceEntity inv)
            FormDialogs.ShowInvoiceDetail(this, inv);
    }

    private void PrintInvoice_Click(object sender, RoutedEventArgs e)
    {
        if (GridInvoices.SelectedItem is InvoiceEntity inv) _vm.PrintInvoice(inv);
    }

    private void TrashInvoice_Click(object sender, RoutedEventArgs e)
    {
        if (GridInvoices.SelectedItem is InvoiceEntity inv) _vm.MoveToTrash("FACTURE", inv.Id, inv.InvoiceNumber);
    }

    // ====================== CORBEILLE & SAUVEGARDES ======================

    private void RestoreTrash_Click(object sender, RoutedEventArgs e) { if (GridTrash.SelectedItem is TrashEntry t) _vm.RestoreTrash(t); }
    private void DeleteTrash_Click(object sender, RoutedEventArgs e) { if (GridTrash.SelectedItem is TrashEntry t) _vm.DeleteTrashForever(t); }

    private void CreateBackup_Click(object sender, RoutedEventArgs e) { _vm.CreateBackup(PwdBackup.Password); PwdBackup.Clear(); }
    private void ImportBackup_Click(object sender, RoutedEventArgs e) => _vm.ImportBackupDialog();
    private void ExportBackup_Click(object sender, RoutedEventArgs e) { if (GridBackups.SelectedItem is BackupRecordEntity b) _vm.ExportBackupDialog(b); }
    private void VerifyBackup_Click(object sender, RoutedEventArgs e) { if (GridBackups.SelectedItem is BackupRecordEntity b) _vm.VerifyBackupSha256(b); }
    private void PreviewBackup_Click(object sender, RoutedEventArgs e) { if (GridBackups.SelectedItem is BackupRecordEntity b) { _vm.PreviewBackup(b, PwdBackup.Password); PwdBackup.Clear(); } }
    private void RestoreBackup_Click(object sender, RoutedEventArgs e) { if (GridBackups.SelectedItem is BackupRecordEntity b) { _vm.RestoreBackup(b, PwdBackup.Password); PwdBackup.Clear(); } }

    // ====================== PARAMÈTRES, SERVEUR & SÉCURITÉ ======================

    private async void ToggleDevice_Click(object sender, RoutedEventArgs e) { if (GridDevices.SelectedItem is ConnectedDeviceEntity d) await _vm.ToggleDeviceApproval(d); }
    private async void ResolveConflictLocal_Click(object sender, RoutedEventArgs e)
    {
        if (GridConflicts.SelectedItem is SyncConflictEntity conflict)
            await _vm.ResolveConflictAsync(conflict, keepLocal: true);
    }

    private async void ResolveConflictServer_Click(object sender, RoutedEventArgs e)
    {
        if (GridConflicts.SelectedItem is SyncConflictEntity conflict)
            await _vm.ResolveConflictAsync(conflict, keepLocal: false);
    }

    private void CreateUser_Click(object sender, RoutedEventArgs e)
    {
        var role = (NewUserRole.SelectedItem as ComboBoxItem)?.Content?.ToString() ?? Roles.Viewer;
        _vm.CreateLocalUser(NewUserName.Text, NewUserEmail.Text, role, NewUserPwd.Password);
        NewUserPwd.Clear();
    }

    private void ChangePassword_Click(object sender, RoutedEventArgs e)
    {
        _vm.ChangeOwnPassword(PwdCurrent.Password, PwdNew.Password);
        PwdCurrent.Clear();
        PwdNew.Clear();
    }

    private async void SyncNow_Click(object sender, RoutedEventArgs e)
    {
        if (_vm.IsAuthenticated) await _vm.SyncNowAsync();
    }

    private void SaveSettings_Click(object sender, RoutedEventArgs e)
    {
        if (!double.TryParse(SetVat.Text.Trim().Replace(',', '.'), NumberStyles.Any, CultureInfo.InvariantCulture, out var vat) || vat < 0 || vat > 50)
        {
            _vm.StatusMessage = "Taux TVA invalide (0 à 50 %).";
            return;
        }
        _vm.SaveCompanySettings(SetCurrency.Text.Trim().ToUpperInvariant(), vat);
    }
}
