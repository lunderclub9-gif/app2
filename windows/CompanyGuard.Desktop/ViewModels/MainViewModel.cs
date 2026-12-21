using System.Collections.ObjectModel;
using System.Diagnostics;
using System.IO;
using System.Windows.Input;
using CompanyGuard.Desktop.Models;
using CompanyGuard.Desktop.Services;
using Microsoft.Win32;

namespace CompanyGuard.Desktop.ViewModels;

public sealed class MainViewModel : ObservableObject, IDisposable
{
    public DatabaseService Db { get; }
    public BackupService Backups { get; }
    private readonly SyncClientService _syncClient = new();
    private readonly ReminderBackgroundService _reminderTimer;

    private UserAccountEntity? _currentUser;
    private CompanyEntity? _currentCompany;
    private bool _darkTheme = true;
    private string _activeModule = "DASHBOARD";
    private string _statusMessage = "Mode hors ligne prêt.";
    private string _authError = "";
    private bool _isRegisterMode;
    private string _searchQuery = "";
    private string _serverHealthMessage = "Serveur distant non configuré (mode local).";
    private PairingTokenState? _pairingSession;
    private DatabaseDiagnostics? _diagnostics;

    // Auth inputs
    public string AuthCompanyName { get; set; } = "";
    public string AuthOwnerName { get; set; } = "";
    public string AuthEmail { get; set; } = "";
    public bool AuthLoadStarterData { get; set; } = false;

    public bool IsAuthenticated => _currentUser is not null && _currentCompany is not null;
    public bool IsRegisterMode { get => _isRegisterMode; set => SetProperty(ref _isRegisterMode, value); }
    public bool DarkTheme { get => _darkTheme; set { if (SetProperty(ref _darkTheme, value)) App.ApplyTheme(value); } }
    public string ActiveModule { get => _activeModule; set { SetProperty(ref _activeModule, value); RefreshActiveData(); } }
    public string StatusMessage { get => _statusMessage; set => SetProperty(ref _statusMessage, value); }
    public string AuthError { get => _authError; set => SetProperty(ref _authError, value); }
    public string SearchQuery { get => _searchQuery; set { SetProperty(ref _searchQuery, value); RunSearch(); } }
    public string ServerHealthMessage { get => _serverHealthMessage; set => SetProperty(ref _serverHealthMessage, value); }
    public PairingTokenState? PairingSession { get => _pairingSession; set => SetProperty(ref _pairingSession, value); }
    public DatabaseDiagnostics? Diagnostics { get => _diagnostics; set => SetProperty(ref _diagnostics, value); }
    public UserAccountEntity? CurrentUser { get => _currentUser; private set { SetProperty(ref _currentUser, value); OnPropertyChanged(nameof(IsAuthenticated)); } }
    public CompanyEntity? CurrentCompany { get => _currentCompany; private set { SetProperty(ref _currentCompany, value); OnPropertyChanged(nameof(IsAuthenticated)); } }

    public string WorkspaceBadge => string.IsNullOrWhiteSpace(_currentCompany?.ServerUrl)
        ? "LOCAL HORS LIGNE"
        : "SERVEUR CONFIGURÉ (NON SYNC)";

    // KPI summaries
    public int EmployeesCount => Employees.Count;
    public int VehiclesCount => Vehicles.Count;
    public int EquipmentCount => Equipment.Count;
    public int ContractsCount => Contracts.Count;
    public int OpenTasksCount => Tasks.Count(t => t.Status != "TERMINÉE");
    public int LowStockCount => StockItems.Count(s => s.Quantity <= s.MinThreshold);
    public int PendingOutboxCount => Outbox.Count(o => o.Status == "EN_ATTENTE");
    public string TotalInvoicedLabel => Formatters.FormatCurrency(Invoices.Where(i => !i.IsDeleted).Sum(i => (decimal)i.TotalTtc), _currentCompany?.Currency ?? "DZD");

    // Collections
    public ObservableCollection<EmployeeEntity> Employees { get; } = [];
    public ObservableCollection<VehicleEntity> Vehicles { get; } = [];
    public ObservableCollection<EquipmentEntity> Equipment { get; } = [];
    public ObservableCollection<ContractEntity> Contracts { get; } = [];
    public ObservableCollection<DocAttachmentEntity> Documents { get; } = [];
    public ObservableCollection<TaskEntity> Tasks { get; } = [];
    public ObservableCollection<AppointmentEntity> Appointments { get; } = [];
    public ObservableCollection<StockItemEntity> StockItems { get; } = [];
    public ObservableCollection<StockMovementEntity> StockMovements { get; } = [];
    public ObservableCollection<InvoiceEntity> Invoices { get; } = [];
    public ObservableCollection<DerivedReminder> Reminders { get; } = [];
    public ObservableCollection<TrashEntry> Trash { get; } = [];
    public ObservableCollection<SearchResultItem> SearchResults { get; } = [];
    public ObservableCollection<ConnectedDeviceEntity> Devices { get; } = [];
    public ObservableCollection<UserAccountEntity> Users { get; } = [];
    public ObservableCollection<SyncOutboxEntity> Outbox { get; } = [];
    public ObservableCollection<SyncConflictEntity> Conflicts { get; } = [];
    public ObservableCollection<AuditLogEntity> AuditLogs { get; } = [];
    public ObservableCollection<BackupRecordEntity> BackupRecords { get; } = [];

    // Commands
    public ICommand NavigateCommand { get; }
    public ICommand LogoutCommand { get; }
    public ICommand RefreshCommand { get; }
    public ICommand GeneratePairingCommand { get; }
    public ICommand RevokePairingCommand { get; }
    public ICommand TestServerCommand { get; }

    public MainViewModel()
    {
        Db = new DatabaseService();
        Backups = new BackupService(Db);
        _isRegisterMode = !Db.HasAnyLocalAccount();

        NavigateCommand = new RelayCommand(p => { if (p is string mod) ActiveModule = mod; });
        LogoutCommand = new RelayCommand(Logout);
        RefreshCommand = new RelayCommand(RefreshActiveData);
        GeneratePairingCommand = new RelayCommand(GeneratePairingToken);
        RevokePairingCommand = new RelayCommand(RevokePairingToken);
        TestServerCommand = new AsyncRelayCommand(TestServerHealthAsync);

        _reminderTimer = new ReminderBackgroundService(() =>
        {
            if (IsAuthenticated) RecomputeReminders();
        });
        _reminderTimer.Start();
    }

    public bool TryRegister(string password)
    {
        try
        {
            AuthError = "";
            var (user, company) = Db.RegisterOwnerWorkspace(
                string.IsNullOrWhiteSpace(AuthCompanyName) ? "Mon Entreprise" : AuthCompanyName,
                "Services",
                string.IsNullOrWhiteSpace(AuthOwnerName) ? "Propriétaire" : AuthOwnerName,
                AuthEmail,
                password,
                "DZD",
                AuthLoadStarterData
            );
            CurrentUser = user;
            CurrentCompany = company;
            StatusMessage = $"Espace « {company.Name} » créé en mode hors ligne.";
            RefreshActiveData();
            return true;
        }
        catch (Exception ex)
        {
            AuthError = ex.Message;
            return false;
        }
    }

    public bool TryLogin(string password)
    {
        try
        {
            AuthError = "";
            var (user, company) = Db.Login(AuthEmail, password);
            CurrentUser = user;
            CurrentCompany = company;
            StatusMessage = $"Bienvenue, {user.FullName}.";
            RefreshActiveData();
            return true;
        }
        catch (Exception ex)
        {
            AuthError = ex.Message;
            return false;
        }
    }

    public void Logout()
    {
        CurrentUser = null;
        CurrentCompany = null;
        ActiveModule = "DASHBOARD";
        AuthError = "";
        StatusMessage = "Session verrouillée.";
    }

    private bool RequireWrite()
    {
        if (_currentUser is null || !Roles.CanWriteBusinessRecords(_currentUser.Role))
        {
            StatusMessage = "Permission refusée : compte en lecture seule.";
            return false;
        }
        return true;
    }

    public void RefreshActiveData()
    {
        if (_currentCompany is null) return;
        var cid = _currentCompany.Id;

        Replace(Employees, Db.GetEmployees(cid));
        Replace(Vehicles, Db.GetVehicles(cid));
        Replace(Equipment, Db.GetEquipment(cid));
        Replace(Contracts, Db.GetContracts(cid));
        Replace(Documents, Db.GetDocuments(cid));
        Replace(Tasks, Db.GetTasks(cid));
        Replace(Appointments, Db.GetAppointments(cid));
        Replace(StockItems, Db.GetStockItems(cid));
        Replace(StockMovements, Db.GetStockMovements(cid));
        Replace(Invoices, Db.GetInvoices(cid));
        Replace(Devices, Db.GetDevices(cid));
        Replace(Users, Db.GetUsers(cid));
        Replace(Outbox, Db.GetOutbox(cid));
        Replace(Conflicts, Db.GetConflicts(cid));
        Replace(AuditLogs, Db.GetAuditLogs(cid));
        Replace(BackupRecords, Db.GetBackups(cid));
        RebuildTrash(cid);
        RecomputeReminders();
        Diagnostics = Db.GetDiagnostics(cid);

        OnPropertyChanged(nameof(EmployeesCount));
        OnPropertyChanged(nameof(VehiclesCount));
        OnPropertyChanged(nameof(EquipmentCount));
        OnPropertyChanged(nameof(ContractsCount));
        OnPropertyChanged(nameof(OpenTasksCount));
        OnPropertyChanged(nameof(LowStockCount));
        OnPropertyChanged(nameof(PendingOutboxCount));
        OnPropertyChanged(nameof(TotalInvoicedLabel));
        OnPropertyChanged(nameof(WorkspaceBadge));
    }

    private void RebuildTrash(string cid)
    {
        var items = new List<TrashEntry>();
        items.AddRange(Db.GetEmployees(cid, onlyDeleted: true).Select(e => new TrashEntry(e.Id, "EMPLOYÉ", e.FullName, e.JobTitle, e.DeletedAt ?? 0)));
        items.AddRange(Db.GetVehicles(cid, onlyDeleted: true).Select(v => new TrashEntry(v.Id, "VÉHICULE", $"{v.Brand} {v.Model}", v.RegistrationNumber, v.DeletedAt ?? 0)));
        items.AddRange(Db.GetEquipment(cid, onlyDeleted: true).Select(q => new TrashEntry(q.Id, "ÉQUIPEMENT", q.Name, q.SerialNumber, q.DeletedAt ?? 0)));
        items.AddRange(Db.GetContracts(cid, onlyDeleted: true).Select(c => new TrashEntry(c.Id, "CONTRAT", c.Title, c.PartyName, c.DeletedAt ?? 0)));
        items.AddRange(Db.GetDocuments(cid, onlyDeleted: true).Select(d => new TrashEntry(d.Id, "DOCUMENT", d.Title, d.FileName, d.DeletedAt ?? 0)));
        items.AddRange(Db.GetTasks(cid, onlyDeleted: true).Select(t => new TrashEntry(t.Id, "TÂCHE", t.Title, t.Status, t.DeletedAt ?? 0)));
        items.AddRange(Db.GetAppointments(cid, onlyDeleted: true).Select(a => new TrashEntry(a.Id, "RENDEZ-VOUS", a.Title, a.Location, a.DeletedAt ?? 0)));
        items.AddRange(Db.GetStockItems(cid, onlyDeleted: true).Select(s => new TrashEntry(s.Id, "STOCK", s.Name, $"{s.Quantity} {s.Unit}", s.DeletedAt ?? 0)));
        items.AddRange(Db.GetInvoices(cid, onlyDeleted: true).Select(i => new TrashEntry(i.Id, "FACTURE", i.InvoiceNumber, i.CustomerName, i.DeletedAt ?? 0)));
        Replace(Trash, items.OrderByDescending(i => i.DeletedAt));
    }

    private void RecomputeReminders()
    {
        if (_currentCompany is null) return;
        var now = Formatters.NowMs();
        var states = Db.GetReminderStates(_currentCompany.Id).ToDictionary(s => s.Id);
        var list = new List<DerivedReminder>();

        void AddSoon(string id, string title, string sub, string cat, long? dueAt, long warnDays = 30, long urgentDays = 7)
        {
            if (dueAt is null or <= 0) return;
            var days = (dueAt.Value - now) / 86_400_000L;
            if (days > warnDays) return;
            states.TryGetValue(id, out var st);
            list.Add(new DerivedReminder(id, title, sub, cat, dueAt, days <= urgentDays ? "URGENT" : "ATTENTION", st?.IsRead == true, st?.SnoozedUntilAt > now));
        }

        foreach (var c in Contracts) AddSoon($"contract:{c.Id}", $"Contrat : {c.Title}", c.PartyName, "CONTRAT", c.EndDateAt);
        foreach (var v in Vehicles)
        {
            AddSoon($"veh_ins:{v.Id}", $"Assurance : {v.Brand} {v.Model}", v.RegistrationNumber, "VÉHICULE", v.InsuranceExpiryAt);
            AddSoon($"veh_ct:{v.Id}", $"Contrôle tech. : {v.Brand} {v.Model}", v.RegistrationNumber, "VÉHICULE", v.InspectionExpiryAt);
        }
        foreach (var q in Equipment) AddSoon($"eq_mnt:{q.Id}", $"Révision : {q.Name}", q.Location, "ÉQUIPEMENT", q.NextMaintenanceAt);
        foreach (var e in Employees) AddSoon($"emp_doc:{e.Id}", $"Document : {e.FullName}", e.JobTitle, "EMPLOYÉ", e.DocumentExpiryAt);
        foreach (var t in Tasks.Where(x => x.Status != "TERMINÉE")) AddSoon($"task:{t.Id}", $"Tâche : {t.Title}", t.AssigneeName, "TÂCHE", t.DueDateAt, 10, 2);
        foreach (var s in StockItems.Where(x => x.Quantity <= x.MinThreshold))
        {
            var id = $"stock:{s.Id}";
            states.TryGetValue(id, out var st);
            list.Add(new DerivedReminder(id, $"Stock bas : {s.Name}", $"{s.Quantity} {s.Unit} (seuil {s.MinThreshold})", "STOCK", null, s.Quantity <= 0 ? "URGENT" : "ATTENTION", st?.IsRead == true, st?.SnoozedUntilAt > now));
        }
        Replace(Reminders, list.OrderBy(r => r.IsSnoozed).ThenBy(r => r.IsRead).ThenBy(r => r.Severity == "URGENT" ? 0 : 1));
    }

    public void AddEmployee(string fullName, string jobTitle, string department, string phone)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(fullName)) return;
        Db.SaveEmployee(new EmployeeEntity(Formatters.NewUuid(), _currentCompany.Id, fullName.Trim(), jobTitle.Trim(), department.Trim(), phone.Trim()), _currentUser!.FullName, true);
        StatusMessage = "Employé ajouté.";
        RefreshActiveData();
    }

    public void AddVehicle(string reg, string brand, string model, int mileage)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(reg)) return;
        Db.SaveVehicle(new VehicleEntity(Formatters.NewUuid(), _currentCompany.Id, reg.Trim(), brand.Trim(), model.Trim(), MileageKm: mileage), _currentUser!.FullName, true);
        StatusMessage = "Véhicule enregistré.";
        RefreshActiveData();
    }

    public void AddEquipment(string name, string category, string serial, string location)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(name)) return;
        Db.SaveEquipment(new EquipmentEntity(Formatters.NewUuid(), _currentCompany.Id, name.Trim(), category.Trim(), serial.Trim(), location.Trim()), _currentUser!.FullName, true);
        StatusMessage = "Équipement ajouté.";
        RefreshActiveData();
    }

    public void AddContract(string title, string party, string type, double value)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(title)) return;
        Db.SaveContract(new ContractEntity(Formatters.NewUuid(), _currentCompany.Id, title.Trim(), party.Trim(), type, Formatters.NowMs(), Formatters.NowMs() + 365L * 86_400_000L, ValueAmount: value), _currentUser!.FullName, true);
        StatusMessage = "Contrat créé.";
        RefreshActiveData();
    }

    public void ImportDocumentDialog()
    {
        if (!RequireWrite() || _currentCompany is null) return;
        var dlg = new OpenFileDialog { Title = "Importer un document sécurisé", Filter = "Documents autorisés|*.pdf;*.png;*.jpg;*.jpeg;*.docx;*.xlsx;*.txt;*.csv" };
        if (dlg.ShowDialog() != true) return;
        try
        {
            var doc = Db.ImportDocument(_currentCompany.Id, _currentUser!.FullName, Path.GetFileNameWithoutExtension(dlg.FileName), "Administratif", dlg.FileName);
            StatusMessage = $"Document importé et vérifié ({doc.FileType}, SHA-256).";
            RefreshActiveData();
        }
        catch (Exception ex) { StatusMessage = $"Import refusé : {ex.Message}"; }
    }

    public void VerifyDocument(DocAttachmentEntity doc)
    {
        try
        {
            var ok = Db.VerifyDocumentIntegrity(doc);
            StatusMessage = ok ? $"Intégrité SHA-256 confirmée pour « {doc.Title} »." : "ALERTE : fichier altéré !";
        }
        catch (Exception ex) { StatusMessage = ex.Message; }
    }

    public void OpenDocument(DocAttachmentEntity doc)
    {
        try
        {
            if (!File.Exists(doc.LocalPath)) { StatusMessage = "Fichier local introuvable."; return; }
            Process.Start(new ProcessStartInfo(doc.LocalPath) { UseShellExecute = true });
        }
        catch (Exception ex) { StatusMessage = ex.Message; }
    }

    public void AddTask(string title, string assignee, string priority)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(title)) return;
        Db.SaveTask(new TaskEntity(Formatters.NewUuid(), _currentCompany.Id, title.Trim(), "", assignee.Trim(), priority, "À FAIRE", Formatters.NowMs() + 7L * 86_400_000L), _currentUser!.FullName, true);
        StatusMessage = "Tâche ajoutée.";
        RefreshActiveData();
    }

    public void AddAppointment(string title, string location, string dateText)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(title)) return;
        var starts = Formatters.ParseFrenchOrIsoDate(dateText) ?? Formatters.NowMs() + 86_400_000L;
        Db.SaveAppointment(new AppointmentEntity(Formatters.NewUuid(), _currentCompany.Id, title.Trim(), location.Trim(), _currentUser!.FullName, starts), _currentUser.FullName, true);
        StatusMessage = "Rendez-vous planifié.";
        RefreshActiveData();
    }

    public void AddStockItem(string name, string sku, double qty, double threshold, double unitPrice)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(name)) return;
        Db.SaveStockItem(new StockItemEntity(Formatters.NewUuid(), _currentCompany.Id, name.Trim(), sku.Trim(), "Général", "unité", qty, threshold, UnitPrice: unitPrice), _currentUser!.FullName, true);
        StatusMessage = "Article ajouté au stock.";
        RefreshActiveData();
    }

    public void MoveStock(StockItemEntity item, string moveType, double qty, string reason)
    {
        if (!RequireWrite() || _currentCompany is null) return;
        try
        {
            var updated = Db.RecordStockMovement(_currentCompany.Id, _currentUser!.FullName, item.Id, moveType, qty, reason);
            StatusMessage = $"Mouvement {moveType} enregistré (nouveau stock : {updated.Quantity} {updated.Unit}).";
            RefreshActiveData();
        }
        catch (Exception ex) { StatusMessage = ex.Message; }
    }

    public void AddInvoice(string customer, string summary, decimal subtotalHt, decimal discountPct, decimal vatPct)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(customer)) return;
        var totals = Formatters.CalculateInvoiceTotals([(1m, subtotalHt)], discountPct, vatPct);
        var num = Db.NextInvoiceNumber(_currentCompany.Id);
        Db.SaveInvoice(new InvoiceEntity(Formatters.NewUuid(), _currentCompany.Id, num, customer.Trim(), summary.Trim(), (double)totals.TaxableHt, (double)discountPct, (double)vatPct, (double)totals.VatAmount, (double)totals.TotalTtc, _currentCompany.Currency, "EN ATTENTE", Formatters.NowMs(), Formatters.NowMs() + 30L * 86_400_000L), _currentUser!.FullName, true);
        StatusMessage = $"Facture {num} créée ({Formatters.FormatCurrency(totals.TotalTtc, _currentCompany.Currency)} TTC).";
        RefreshActiveData();
    }

    public void PrintInvoice(InvoiceEntity inv)
    {
        if (_currentCompany is null) return;
        try
        {
            if (InvoicePrintService.PrintInvoice(inv, _currentCompany))
                StatusMessage = $"Facture {inv.InvoiceNumber} envoyée à l'impression.";
        }
        catch (Exception ex) { StatusMessage = $"Erreur impression : {ex.Message}"; }
    }

    public void MoveToTrash(string entityType, string id, string label)
    {
        if (!RequireWrite() || _currentCompany is null) return;
        Db.MoveToTrash(_currentCompany.Id, _currentUser!.FullName, entityType, id, label);
        StatusMessage = "Déplacé vers la corbeille.";
        RefreshActiveData();
    }

    public void RestoreTrash(TrashEntry entry)
    {
        if (!RequireWrite() || _currentCompany is null) return;
        Db.RestoreFromTrash(_currentCompany.Id, _currentUser!.FullName, entry.EntityType, entry.Id, entry.Title);
        StatusMessage = $"« {entry.Title} » restauré.";
        RefreshActiveData();
    }

    public void DeleteTrashForever(TrashEntry entry)
    {
        if (_currentUser is null || !Roles.CanPermanentlyDelete(_currentUser.Role))
        {
            StatusMessage = "Permission refusée : rôle administrateur requis.";
            return;
        }
        Db.PermanentlyDelete(_currentCompany!.Id, _currentUser.FullName, entry.EntityType, entry.Id, entry.Title);
        StatusMessage = "Suppression définitive effectuée.";
        RefreshActiveData();
    }

    public void MarkReminderRead(DerivedReminder rem)
    {
        if (_currentCompany is null) return;
        Db.SetReminderState(new ReminderStateEntity(rem.Id, _currentCompany.Id, true, null, Formatters.NowMs()));
        RecomputeReminders();
    }

    public void SnoozeReminder(DerivedReminder rem)
    {
        if (_currentCompany is null) return;
        Db.SetReminderState(new ReminderStateEntity(rem.Id, _currentCompany.Id, false, Formatters.NowMs() + 24L * 3600_000L, Formatters.NowMs()));
        StatusMessage = "Rappel reporté de 24 h.";
        RecomputeReminders();
    }

    public void CreateBackup(string password)
    {
        if (_currentCompany is null || _currentUser is null) return;
        try
        {
            var rec = Backups.CreatePortableBackup(_currentCompany.Id, _currentUser.FullName, password);
            StatusMessage = $"Sauvegarde portable V3 créée : {rec.FileName} ({rec.RecordCount} élém., AES-256-GCM + SHA-256).";
            RefreshActiveData();
        }
        catch (Exception ex) { StatusMessage = $"Erreur sauvegarde : {ex.Message}"; }
    }

    public void VerifyBackupSha256(BackupRecordEntity rec)
    {
        var ok = Backups.VerifyFileSha256(rec);
        StatusMessage = ok
            ? "Intégrité SHA-256 confirmée (fichier non tronqué). Confidentialité/authenticité assurées par AES-256-GCM."
            : "ALERTE : empreinte SHA-256 invalide !";
    }

    public void RestoreBackup(BackupRecordEntity rec, string password)
    {
        if (_currentUser is null || !Roles.CanRestoreBackup(_currentUser.Role))
        {
            StatusMessage = "Permission refusée : rôle administrateur requis.";
            return;
        }
        try
        {
            var count = Backups.RestorePortableBackup(rec, password, _currentUser.FullName);
            StatusMessage = $"Restauration atomique réussie : {count} enregistrement(s).";
            RefreshActiveData();
        }
        catch (Exception ex) { StatusMessage = $"Échec restauration : {ex.Message}"; }
    }

    public void SaveCompanySettings(string currency, double vatRate, string serverUrl)
    {
        if (_currentUser is null || _currentCompany is null) return;
        if (!Roles.CanEditServerSettings(_currentUser.Role))
        {
            StatusMessage = "Permission refusée : rôle administrateur requis.";
            return;
        }
        var updated = _currentCompany with { Currency = currency, DefaultVatRate = vatRate, ServerUrl = serverUrl.Trim() };
        Db.UpdateCompany(updated, _currentUser.FullName);
        CurrentCompany = updated;
        StatusMessage = "Paramètres enregistrés.";
        RefreshActiveData();
    }

    private async Task TestServerHealthAsync()
    {
        if (_currentCompany is null) return;
        ServerHealthMessage = "Test en cours…";
        var res = await _syncClient.TestHealthAsync(_currentCompany.ServerUrl);
        ServerHealthMessage = res.Message;
    }

    private void GeneratePairingToken()
    {
        if (_currentUser is null || _currentCompany is null) return;
        if (!Roles.CanManageDevices(_currentUser.Role))
        {
            StatusMessage = "Permission refusée : rôle administrateur requis.";
            return;
        }
        var (token, exp) = SecurityService.GenerateOneTimePairingToken();
        PairingSession = new PairingTokenState(token, exp, _currentCompany.Id);
        StatusMessage = "Jeton QR unique généré (expire dans 5 minutes).";
    }

    private void RevokePairingToken()
    {
        if (PairingSession is null) return;
        PairingSession = PairingSession with { Revoked = true };
        StatusMessage = "Jeton d'appairage révoqué.";
    }

    private void RunSearch()
    {
        var q = (_searchQuery ?? "").Trim().ToLowerInvariant();
        if (string.IsNullOrEmpty(q)) { SearchResults.Clear(); return; }
        var res = new List<SearchResultItem>();
        res.AddRange(Employees.Where(x => x.FullName.ToLowerInvariant().Contains(q) || x.JobTitle.ToLowerInvariant().Contains(q)).Select(x => new SearchResultItem(x.Id, "Employés", x.FullName, x.JobTitle, "EMPLOYEES")));
        res.AddRange(Vehicles.Where(x => x.RegistrationNumber.ToLowerInvariant().Contains(q) || x.Brand.ToLowerInvariant().Contains(q) || x.Model.ToLowerInvariant().Contains(q)).Select(x => new SearchResultItem(x.Id, "Flotte", $"{x.Brand} {x.Model}", x.RegistrationNumber, "VEHICLES")));
        res.AddRange(Equipment.Where(x => x.Name.ToLowerInvariant().Contains(q) || x.SerialNumber.ToLowerInvariant().Contains(q)).Select(x => new SearchResultItem(x.Id, "Équipements", x.Name, x.SerialNumber, "EQUIPMENT")));
        res.AddRange(Contracts.Where(x => x.Title.ToLowerInvariant().Contains(q) || x.PartyName.ToLowerInvariant().Contains(q)).Select(x => new SearchResultItem(x.Id, "Contrats", x.Title, x.PartyName, "CONTRACTS")));
        res.AddRange(Documents.Where(x => x.Title.ToLowerInvariant().Contains(q) || x.FileName.ToLowerInvariant().Contains(q)).Select(x => new SearchResultItem(x.Id, "Documents", x.Title, x.FileName, "DOCUMENTS")));
        res.AddRange(Tasks.Where(x => x.Title.ToLowerInvariant().Contains(q)).Select(x => new SearchResultItem(x.Id, "Tâches", x.Title, x.Status, "TASKS")));
        res.AddRange(StockItems.Where(x => x.Name.ToLowerInvariant().Contains(q) || x.Sku.ToLowerInvariant().Contains(q)).Select(x => new SearchResultItem(x.Id, "Stock", x.Name, $"{x.Quantity} {x.Unit}", "INVENTORY")));
        res.AddRange(Invoices.Where(x => x.InvoiceNumber.ToLowerInvariant().Contains(q) || x.CustomerName.ToLowerInvariant().Contains(q)).Select(x => new SearchResultItem(x.Id, "Factures", x.InvoiceNumber, x.CustomerName, "INVOICES")));
        Replace(SearchResults, res);
    }

    private static void Replace<T>(ObservableCollection<T> target, IEnumerable<T> items)
    {
        target.Clear();
        foreach (var i in items) target.Add(i);
    }

    public void Dispose() => _reminderTimer.Dispose();
}
