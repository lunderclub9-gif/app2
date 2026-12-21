using System.Globalization;
using System.Windows;
using System.Windows.Controls;
using CompanyGuard.Desktop.Models;
using CompanyGuard.Desktop.ViewModels;

namespace CompanyGuard.Desktop.Views;

public partial class MainWindow : Window
{
    private readonly MainViewModel _vm = new();

    public MainWindow()
    {
        InitializeComponent();
        DataContext = _vm;
        ApptDate.Text = DateTime.Now.AddDays(1).ToString("dd/MM/yyyy", CultureInfo.InvariantCulture);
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

    private void SyncAuthModeUi()
    {
        RegisterExtraFields.Visibility = _vm.IsRegisterMode ? Visibility.Visible : Visibility.Collapsed;
        BtnAuthSubmit.Content = _vm.IsRegisterMode ? "Créer mon espace" : "Se connecter";
        BtnToggleAuthMode.Content = _vm.IsRegisterMode ? "J'ai déjà un compte local" : "Créer un nouvel espace entreprise";
    }

    private void OnToggleAuthMode_Click(object sender, RoutedEventArgs e)
    {
        _vm.IsRegisterMode = !_vm.IsRegisterMode;
        TxtAuthError.Text = "";
        SyncAuthModeUi();
    }

    private void OnAuthSubmit_Click(object sender, RoutedEventArgs e)
    {
        _vm.AuthCompanyName = TxtCompanyName.Text;
        _vm.AuthOwnerName = TxtOwnerName.Text;
        _vm.AuthEmail = TxtAuthEmail.Text;

        var ok = _vm.IsRegisterMode ? _vm.TryRegister(PwdAuth.Password) : _vm.TryLogin(PwdAuth.Password);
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
                SetServerUrl.Text = _vm.CurrentCompany.ServerUrl;
            }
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
    }

    private void AddEmployee_Click(object sender, RoutedEventArgs e) => _vm.AddEmployee(EmpName.Text, EmpJob.Text, EmpDept.Text, EmpPhone.Text);
    private void TrashEmployee_Click(object sender, RoutedEventArgs e) { if (GridEmployees.SelectedItem is EmployeeEntity x) _vm.MoveToTrash("EMPLOYÉ", x.Id, x.FullName); }

    private void AddVehicle_Click(object sender, RoutedEventArgs e)
    {
        if (!int.TryParse(VehKm.Text.Trim(), out var km) || km < 0) { _vm.StatusMessage = "Kilométrage invalide."; return; }
        _vm.AddVehicle(VehReg.Text, VehBrand.Text, VehModel.Text, km);
    }
    private void TrashVehicle_Click(object sender, RoutedEventArgs e) { if (GridVehicles.SelectedItem is VehicleEntity x) _vm.MoveToTrash("VÉHICULE", x.Id, $"{x.Brand} {x.Model}"); }

    private void AddEquipment_Click(object sender, RoutedEventArgs e) => _vm.AddEquipment(EqName.Text, EqCat.Text, EqSerial.Text, EqLoc.Text);
    private void TrashEquipment_Click(object sender, RoutedEventArgs e) { if (GridEquipment.SelectedItem is EquipmentEntity x) _vm.MoveToTrash("ÉQUIPEMENT", x.Id, x.Name); }

    private void AddContract_Click(object sender, RoutedEventArgs e)
    {
        if (!double.TryParse(CtrValue.Text.Trim().Replace(',', '.'), NumberStyles.Any, CultureInfo.InvariantCulture, out var v) || v < 0) { _vm.StatusMessage = "Valeur contrat invalide."; return; }
        _vm.AddContract(CtrTitle.Text, CtrParty.Text, "CLIENT", v);
    }
    private void TrashContract_Click(object sender, RoutedEventArgs e) { if (GridContracts.SelectedItem is ContractEntity x) _vm.MoveToTrash("CONTRAT", x.Id, x.Title); }

    private void ImportDoc_Click(object sender, RoutedEventArgs e) => _vm.ImportDocumentDialog();
    private void VerifyDoc_Click(object sender, RoutedEventArgs e) { if (GridDocuments.SelectedItem is DocAttachmentEntity d) _vm.VerifyDocument(d); }
    private void OpenDoc_Click(object sender, RoutedEventArgs e) { if (GridDocuments.SelectedItem is DocAttachmentEntity d) _vm.OpenDocument(d); }
    private void TrashDoc_Click(object sender, RoutedEventArgs e) { if (GridDocuments.SelectedItem is DocAttachmentEntity d) _vm.MoveToTrash("DOCUMENT", d.Id, d.Title); }

    private void AddTask_Click(object sender, RoutedEventArgs e) => _vm.AddTask(TaskTitle.Text, TaskAssignee.Text, (TaskPriority.SelectedItem as ComboBoxItem)?.Content?.ToString() ?? "NORMALE");
    private void CompleteTask_Click(object sender, RoutedEventArgs e) { if (GridTasks.SelectedItem is TaskEntity t) _vm.CompleteTask(t); }
    private void TrashTask_Click(object sender, RoutedEventArgs e) { if (GridTasks.SelectedItem is TaskEntity t) _vm.MoveToTrash("TÂCHE", t.Id, t.Title); }

    private void AddAppointment_Click(object sender, RoutedEventArgs e) => _vm.AddAppointment(ApptTitle.Text, ApptLoc.Text, ApptDate.Text);
    private void TrashAppointment_Click(object sender, RoutedEventArgs e) { if (GridAppointments.SelectedItem is AppointmentEntity a) _vm.MoveToTrash("RENDEZ-VOUS", a.Id, a.Title); }

    private void ReminderRead_Click(object sender, RoutedEventArgs e) { if (GridReminders.SelectedItem is DerivedReminder r) _vm.MarkReminderRead(r); }
    private void ReminderSnooze_Click(object sender, RoutedEventArgs e) { if (GridReminders.SelectedItem is DerivedReminder r) _vm.SnoozeReminder(r); }

    private void AddStock_Click(object sender, RoutedEventArgs e)
    {
        if (!double.TryParse(StkQty.Text.Trim().Replace(',', '.'), NumberStyles.Any, CultureInfo.InvariantCulture, out var q) || q < 0) { _vm.StatusMessage = "Quantité initiale invalide."; return; }
        if (!double.TryParse(StkMin.Text.Trim().Replace(',', '.'), NumberStyles.Any, CultureInfo.InvariantCulture, out var m) || m < 0) { _vm.StatusMessage = "Seuil minimum invalide."; return; }
        _vm.AddStockItem(StkName.Text, StkSku.Text, q, m, 0);
    }
    private void StockIn_Click(object sender, RoutedEventArgs e)
    {
        if (GridStock.SelectedItem is not StockItemEntity s) return;
        if (!double.TryParse(MovQty.Text.Trim().Replace(',', '.'), NumberStyles.Any, CultureInfo.InvariantCulture, out var q) || q <= 0) { _vm.StatusMessage = "Quantité mouvement invalide."; return; }
        _vm.MoveStock(s, "ENTRÉE", q, "Entrée manuelle");
    }
    private void StockOut_Click(object sender, RoutedEventArgs e)
    {
        if (GridStock.SelectedItem is not StockItemEntity s) return;
        if (!double.TryParse(MovQty.Text.Trim().Replace(',', '.'), NumberStyles.Any, CultureInfo.InvariantCulture, out var q) || q <= 0) { _vm.StatusMessage = "Quantité mouvement invalide."; return; }
        _vm.MoveStock(s, "SORTIE", q, "Sortie manuelle");
    }

    private void AddInvoice_Click(object sender, RoutedEventArgs e)
    {
        if (!decimal.TryParse(InvHt.Text.Trim().Replace(',', '.'), NumberStyles.Any, CultureInfo.InvariantCulture, out var ht) || ht < 0) { _vm.StatusMessage = "Montant HT invalide."; return; }
        if (!decimal.TryParse(InvDisc.Text.Trim().Replace(',', '.'), NumberStyles.Any, CultureInfo.InvariantCulture, out var disc) || disc < 0 || disc > 100) { _vm.StatusMessage = "Remise invalide (0 à 100 %)."; return; }
        if (!decimal.TryParse(InvVat.Text.Trim().Replace(',', '.'), NumberStyles.Any, CultureInfo.InvariantCulture, out var vat) || vat < 0 || vat > 50) { _vm.StatusMessage = "TVA invalide (0 à 50 %)."; return; }
        _vm.AddInvoice(InvCustomer.Text, InvSummary.Text, ht, disc, vat);
    }

    private void PrintInvoice_Click(object sender, RoutedEventArgs e) { if (GridInvoices.SelectedItem is InvoiceEntity inv) _vm.PrintInvoice(inv); }

    private void RestoreTrash_Click(object sender, RoutedEventArgs e) { if (GridTrash.SelectedItem is TrashEntry t) _vm.RestoreTrash(t); }
    private void DeleteTrash_Click(object sender, RoutedEventArgs e) { if (GridTrash.SelectedItem is TrashEntry t) _vm.DeleteTrashForever(t); }

    private void CreateBackup_Click(object sender, RoutedEventArgs e) { _vm.CreateBackup(PwdBackup.Password); PwdBackup.Clear(); }
    private void ImportBackup_Click(object sender, RoutedEventArgs e) => _vm.ImportBackupDialog();
    private void ExportBackup_Click(object sender, RoutedEventArgs e) { if (GridBackups.SelectedItem is BackupRecordEntity b) _vm.ExportBackupDialog(b); }
    private void VerifyBackup_Click(object sender, RoutedEventArgs e) { if (GridBackups.SelectedItem is BackupRecordEntity b) _vm.VerifyBackupSha256(b); }
    private void PreviewBackup_Click(object sender, RoutedEventArgs e) { if (GridBackups.SelectedItem is BackupRecordEntity b) { _vm.PreviewBackup(b, PwdBackup.Password); PwdBackup.Clear(); } }
    private void RestoreBackup_Click(object sender, RoutedEventArgs e) { if (GridBackups.SelectedItem is BackupRecordEntity b) { _vm.RestoreBackup(b, PwdBackup.Password); PwdBackup.Clear(); } }

    private void ToggleDevice_Click(object sender, RoutedEventArgs e) { if (GridDevices.SelectedItem is ConnectedDeviceEntity d) _vm.ToggleDeviceApproval(d); }
    private void ResolveConflictLocal_Click(object sender, RoutedEventArgs e) { if (GridConflicts.SelectedItem is SyncConflictEntity c) _vm.ResolveConflict(c, "GARDER_LOCAL"); }
    private void ResolveConflictServer_Click(object sender, RoutedEventArgs e) { if (GridConflicts.SelectedItem is SyncConflictEntity c) _vm.ResolveConflict(c, "GARDER_SERVEUR"); }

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

    private async void TestServer_Click(object sender, RoutedEventArgs e)
    {
        await _vm.TestServerHealthWithInputAsync(SetServerUrl.Text, SetServerPort.Text);
    }

    private async void ConnectServer_Click(object sender, RoutedEventArgs e)
    {
        var pwd = PwdServerPassword.Password;
        PwdServerPassword.Clear();
        await _vm.ConnectToServerAsync(SetServerUrl.Text, SetServerPort.Text, SetWorkspaceId.Text, SetServerEmail.Text, pwd);
    }

    private void DisconnectServer_Click(object sender, RoutedEventArgs e) => _vm.DisconnectFromServer();

    private async void SyncNow_Click(object sender, RoutedEventArgs e) => await _vm.SyncNowAsync();

    private void SaveSettings_Click(object sender, RoutedEventArgs e)
    {
        if (!double.TryParse(SetVat.Text.Trim().Replace(',', '.'), NumberStyles.Any, CultureInfo.InvariantCulture, out var vat) || vat < 0 || vat > 50)
        {
            _vm.StatusMessage = "Taux TVA invalide (0 à 50 %).";
            return;
        }
        _vm.SaveCompanySettings(SetCurrency.Text.Trim().ToUpperInvariant(), vat, SetServerUrl.Text);
    }
}
