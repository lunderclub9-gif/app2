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
    private readonly System.Windows.Threading.DispatcherTimer _idleLockTimer;
    private DateTime _lastActivityUtc = DateTime.UtcNow;
    private static readonly TimeSpan InactivityLockTimeout = TimeSpan.FromMinutes(10);

    public event Action? SessionAutoLocked;

    private UserAccountEntity? _currentUser;
    private CompanyEntity? _currentCompany;
    private readonly UiPreferences _uiPrefs;
    private string _themeMode;
    private bool _darkTheme;
    private string _activeModule = "DASHBOARD";
    private string _statusMessage = "Mode hors ligne prêt.";
    private string _authError = "";
    private bool _isRegisterMode;
    private string _searchQuery = "";
    private string _serverHealthMessage = "Mode local hors ligne (aucun serveur requis).";
    private string _serverPort = "";
    private string _serverWorkspaceId = "";
    private bool _isServerConnected;
    private string _lastSyncLabel = "Jamais";
    private string _syncStatusMessage = "Mode local hors ligne.";
    private string _serverAccessToken = "";
    private string _serverDeviceId = "";
    private PairingTokenState? _pairingSession;
    private DatabaseDiagnostics? _diagnostics;

    // Auth inputs
    public string AuthCompanyName { get; set; } = "";
    public string AuthOwnerName { get; set; } = "";
    public string AuthEmail { get; set; } = "";

    public bool IsAuthenticated => _currentUser is not null && _currentCompany is not null;
    public bool IsRegisterMode { get => _isRegisterMode; set => SetProperty(ref _isRegisterMode, value); }
    public string ThemeMode
    {
        get => _themeMode;
        set
        {
            var normalized = value is App.ThemeLight or App.ThemeDark or App.ThemeSystem ? value : App.ThemeDark;
            if (SetProperty(ref _themeMode, normalized))
            {
                _uiPrefs.ThemeMode = normalized;
                App.SaveUiPreferences(_uiPrefs);
                _darkTheme = App.ResolveEffectiveDark(normalized);
                OnPropertyChanged(nameof(DarkTheme));
                OnPropertyChanged(nameof(IsThemeLight));
                OnPropertyChanged(nameof(IsThemeDark));
                OnPropertyChanged(nameof(IsThemeSystem));
                App.ApplyTheme(_darkTheme);
            }
        }
    }
    public bool IsThemeLight { get => _themeMode == App.ThemeLight; set { if (value) ThemeMode = App.ThemeLight; } }
    public bool IsThemeDark { get => _themeMode == App.ThemeDark; set { if (value) ThemeMode = App.ThemeDark; } }
    public bool IsThemeSystem { get => _themeMode == App.ThemeSystem; set { if (value) ThemeMode = App.ThemeSystem; } }
    public bool DarkTheme
    {
        get => _darkTheme;
        set => ThemeMode = value ? App.ThemeDark : App.ThemeLight;
    }
    public string ActiveModule { get => _activeModule; set { SetProperty(ref _activeModule, value); RefreshActiveData(); } }
    public string StatusMessage { get => _statusMessage; set => SetProperty(ref _statusMessage, value); }
    public string AuthError { get => _authError; set => SetProperty(ref _authError, value); }
    public string SearchQuery { get => _searchQuery; set { SetProperty(ref _searchQuery, value); RunSearch(); } }
    public string ServerHealthMessage { get => _serverHealthMessage; set => SetProperty(ref _serverHealthMessage, value); }
    public string ServerPort { get => _serverPort; set => SetProperty(ref _serverPort, value); }
    public string ServerWorkspaceId { get => _serverWorkspaceId; set => SetProperty(ref _serverWorkspaceId, value); }
    public bool IsServerConnected { get => _isServerConnected; private set { SetProperty(ref _isServerConnected, value); OnPropertyChanged(nameof(WorkspaceBadge)); OnPropertyChanged(nameof(ConnectionStatusLabel)); } }
    public string ConnectionStatusLabel => _isServerConnected ? "CONNECTÉ AU SERVEUR" : "HORS LIGNE (LOCAL)";
    public string LastSyncLabel { get => _lastSyncLabel; private set => SetProperty(ref _lastSyncLabel, value); }
    public string SyncStatusMessage { get => _syncStatusMessage; private set => SetProperty(ref _syncStatusMessage, value); }
    public PairingTokenState? PairingSession { get => _pairingSession; set => SetProperty(ref _pairingSession, value); }
    public DatabaseDiagnostics? Diagnostics { get => _diagnostics; set => SetProperty(ref _diagnostics, value); }
    public UserAccountEntity? CurrentUser { get => _currentUser; private set { SetProperty(ref _currentUser, value); OnPropertyChanged(nameof(IsAuthenticated)); } }
    public CompanyEntity? CurrentCompany { get => _currentCompany; private set { SetProperty(ref _currentCompany, value); OnPropertyChanged(nameof(IsAuthenticated)); } }

    public string WorkspaceBadge => _isServerConnected
        ? "SERVEUR CONNECTÉ"
        : string.IsNullOrWhiteSpace(_currentCompany?.ServerUrl)
            ? "LOCAL HORS LIGNE"
            : "SERVEUR DÉCONNECTÉ";

    // KPI summaries
    public int EmployeesCount => Employees.Count;
    public int VehiclesCount => Vehicles.Count;
    public int EquipmentCount => Equipment.Count;
    public int ContractsCount => Contracts.Count;
    public int ActiveContractsCount => Contracts.Count(c => c.Status == "ACTIF");
    public int OpenTasksCount => Tasks.Count(t => t.Status != "TERMINÉE");
    public int UpcomingAppointmentsCount => Appointments.Count(a => a.StartsAt >= Formatters.NowMs() - 3600_000L);
    public int UnreadRemindersCount => Reminders.Count(r => !r.IsRead && !r.IsSnoozed);
    public int LowStockCount => StockItems.Count(s => s.Quantity <= s.MinThreshold);
    public int PendingOutboxCount => Outbox.Count(o => o.Status == "EN_ATTENTE");
    public string TotalInvoicedLabel => Formatters.FormatCurrency(Invoices.Where(i => !i.IsDeleted).Sum(i => (decimal)i.TotalTtc), _currentCompany?.Currency ?? "DZD");
    public string TotalPaidLabel => Formatters.FormatCurrency(Invoices.Where(i => !i.IsDeleted && i.Status == "PAYÉE").Sum(i => (decimal)i.TotalTtc), _currentCompany?.Currency ?? "DZD");
    public double InvoiceCollectionPct
    {
        get
        {
            var total = Invoices.Where(i => !i.IsDeleted).Sum(i => (decimal)i.TotalTtc);
            if (total <= 0m) return 0.0;
            var paid = Invoices.Where(i => !i.IsDeleted && i.Status == "PAYÉE").Sum(i => (decimal)i.TotalTtc);
            return (double)Math.Clamp(paid / total * 100m, 0m, 100m);
        }
    }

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
        _uiPrefs = App.LoadUiPreferences();
        _themeMode = _uiPrefs.ThemeMode;
        _darkTheme = App.ResolveEffectiveDark(_themeMode);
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

        _idleLockTimer = new System.Windows.Threading.DispatcherTimer
        {
            Interval = TimeSpan.FromSeconds(30)
        };
        _idleLockTimer.Tick += (_, _) =>
        {
            if (IsAuthenticated && DateTime.UtcNow - _lastActivityUtc >= InactivityLockTimeout)
            {
                Logout();
                StatusMessage = "Session verrouillée automatiquement après 10 min d'inactivité.";
                SessionAutoLocked?.Invoke();
            }
        };
        _idleLockTimer.Start();
    }

    public void RecordUserActivity() => _lastActivityUtc = DateTime.UtcNow;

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
                "DZD"
            );
            CurrentUser = user;
            CurrentCompany = company;
            _lastActivityUtc = DateTime.UtcNow;
            StatusMessage = $"Espace vierge « {company.Name} » créé en mode hors ligne.";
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
            _lastActivityUtc = DateTime.UtcNow;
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
        OnPropertyChanged(nameof(ActiveContractsCount));
        OnPropertyChanged(nameof(OpenTasksCount));
        OnPropertyChanged(nameof(UpcomingAppointmentsCount));
        OnPropertyChanged(nameof(UnreadRemindersCount));
        OnPropertyChanged(nameof(LowStockCount));
        OnPropertyChanged(nameof(PendingOutboxCount));
        OnPropertyChanged(nameof(TotalInvoicedLabel));
        OnPropertyChanged(nameof(TotalPaidLabel));
        OnPropertyChanged(nameof(InvoiceCollectionPct));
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

    public void SaveEmployeeRecord(EmployeeEntity entity, bool isNew)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(entity.FullName)) return;
        Db.SaveEmployee(entity with { CompanyId = _currentCompany.Id }, _currentUser!.FullName, isNew);
        StatusMessage = isNew ? $"Employé « {entity.FullName} » ajouté." : $"Fiche « {entity.FullName} » mise à jour.";
        RefreshActiveData();
    }

    public void AddEmployee(string fullName, string jobTitle, string department, string phone)
        => SaveEmployeeRecord(new EmployeeEntity(Formatters.NewUuid(), _currentCompany?.Id ?? "", fullName.Trim(), jobTitle.Trim(), department.Trim(), phone.Trim()), true);

    public void SaveVehicleRecord(VehicleEntity entity, bool isNew)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(entity.RegistrationNumber)) return;
        Db.SaveVehicle(entity with { CompanyId = _currentCompany.Id }, _currentUser!.FullName, isNew);
        StatusMessage = isNew ? $"Véhicule « {entity.RegistrationNumber} » enregistré." : $"Véhicule « {entity.RegistrationNumber} » mis à jour.";
        RefreshActiveData();
    }

    public void AddVehicle(string reg, string brand, string model, int mileage)
        => SaveVehicleRecord(new VehicleEntity(Formatters.NewUuid(), _currentCompany?.Id ?? "", reg.Trim(), brand.Trim(), model.Trim(), MileageKm: mileage), true);

    public void SaveEquipmentRecord(EquipmentEntity entity, bool isNew)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(entity.Name)) return;
        Db.SaveEquipment(entity with { CompanyId = _currentCompany.Id }, _currentUser!.FullName, isNew);
        StatusMessage = isNew ? $"Équipement « {entity.Name} » ajouté." : $"Équipement « {entity.Name} » mis à jour.";
        RefreshActiveData();
    }

    public void AddEquipment(string name, string category, string serial, string location)
        => SaveEquipmentRecord(new EquipmentEntity(Formatters.NewUuid(), _currentCompany?.Id ?? "", name.Trim(), category.Trim(), serial.Trim(), location.Trim()), true);

    public void SaveContractRecord(ContractEntity entity, bool isNew)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(entity.Title)) return;
        Db.SaveContract(entity with { CompanyId = _currentCompany.Id }, _currentUser!.FullName, isNew);
        StatusMessage = isNew ? $"Contrat « {entity.Title} » créé." : $"Contrat « {entity.Title} » mis à jour.";
        RefreshActiveData();
    }

    public void AddContract(string title, string party, string type, double value)
        => SaveContractRecord(new ContractEntity(Formatters.NewUuid(), _currentCompany?.Id ?? "", title.Trim(), party.Trim(), type, Formatters.NowMs(), Formatters.NowMs() + 365L * 86_400_000L, ValueAmount: value), true);

    public bool ImportDocumentWithMetadata(string title, string category, string sourcePath)
    {
        if (!RequireWrite() || _currentCompany is null) return false;
        try
        {
            var doc = Db.ImportDocument(_currentCompany.Id, _currentUser!.FullName, title.Trim(), category.Trim(), sourcePath);
            StatusMessage = $"Document « {doc.Title} » importé et vérifié ({doc.FileType}, SHA-256).";
            RefreshActiveData();
            return true;
        }
        catch (Exception ex)
        {
            StatusMessage = $"Import refusé : {ex.Message}";
            return false;
        }
    }

    public void ImportDocumentDialog()
    {
        if (!RequireWrite() || _currentCompany is null) return;
        var dlg = new OpenFileDialog { Title = "Importer un document sécurisé", Filter = "Documents autorisés|*.pdf;*.png;*.jpg;*.jpeg;*.docx;*.xlsx;*.txt;*.csv" };
        if (dlg.ShowDialog() != true) return;
        ImportDocumentWithMetadata(Path.GetFileNameWithoutExtension(dlg.FileName), "Administratif", dlg.FileName);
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

    public void SaveTaskRecord(TaskEntity entity, bool isNew)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(entity.Title)) return;
        Db.SaveTask(entity with { CompanyId = _currentCompany.Id }, _currentUser!.FullName, isNew);
        StatusMessage = isNew ? $"Tâche « {entity.Title} » ajoutée." : $"Tâche « {entity.Title} » mise à jour.";
        RefreshActiveData();
    }

    public void AddTask(string title, string assignee, string priority)
        => SaveTaskRecord(new TaskEntity(Formatters.NewUuid(), _currentCompany?.Id ?? "", title.Trim(), "", assignee.Trim(), priority, "À FAIRE", Formatters.NowMs() + 7L * 86_400_000L), true);

    public void CompleteTask(TaskEntity task)
    {
        if (!RequireWrite() || _currentCompany is null) return;
        Db.SaveTask(task with { Status = "TERMINÉE" }, _currentUser!.FullName, false);
        StatusMessage = $"Tâche « {task.Title} » marquée comme terminée.";
        RefreshActiveData();
    }

    public void SaveAppointmentRecord(AppointmentEntity entity, bool isNew)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(entity.Title)) return;
        Db.SaveAppointment(entity with { CompanyId = _currentCompany.Id }, _currentUser!.FullName, isNew);
        StatusMessage = isNew ? $"Rendez-vous « {entity.Title} » planifié." : $"Rendez-vous « {entity.Title} » mis à jour.";
        RefreshActiveData();
    }

    public void AddAppointment(string title, string location, string dateText)
    {
        var starts = Formatters.ParseFrenchOrIsoDate(dateText) ?? Formatters.NowMs() + 86_400_000L;
        SaveAppointmentRecord(new AppointmentEntity(Formatters.NewUuid(), _currentCompany?.Id ?? "", title.Trim(), location.Trim(), _currentUser?.FullName ?? "", starts), true);
    }

    public void SaveStockItemRecord(StockItemEntity entity, bool isNew)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(entity.Name)) return;
        Db.SaveStockItem(entity with { CompanyId = _currentCompany.Id }, _currentUser!.FullName, isNew);
        StatusMessage = isNew ? $"Article « {entity.Name} » ajouté au stock." : $"Article « {entity.Name} » mis à jour.";
        RefreshActiveData();
    }

    public void AddStockItem(string name, string sku, double qty, double threshold, double unitPrice)
        => SaveStockItemRecord(new StockItemEntity(Formatters.NewUuid(), _currentCompany?.Id ?? "", name.Trim(), sku.Trim(), "Général", "unité", qty, threshold, UnitPrice: unitPrice), true);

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

    public void SaveInvoiceRecord(InvoiceEntity entity, bool isNew)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(entity.CustomerName)) return;
        var num = isNew && string.IsNullOrWhiteSpace(entity.InvoiceNumber)
            ? Db.NextInvoiceNumber(_currentCompany.Id)
            : entity.InvoiceNumber;
        var paidAt = entity.Status == "PAYÉE" ? (entity.PaidAt ?? Formatters.NowMs()) : entity.PaidAt;
        Db.SaveInvoice(entity with { CompanyId = _currentCompany.Id, InvoiceNumber = num, Currency = _currentCompany.Currency, PaidAt = paidAt }, _currentUser!.FullName, isNew);
        StatusMessage = isNew
            ? $"Facture {num} créée ({Formatters.FormatCurrency(entity.TotalTtc, _currentCompany.Currency)} TTC)."
            : $"Facture {num} mise à jour.";
        RefreshActiveData();
    }

    public void AddInvoice(string customer, string summary, decimal subtotalHt, decimal discountPct, decimal vatPct)
    {
        if (!RequireWrite() || _currentCompany is null || string.IsNullOrWhiteSpace(customer)) return;
        var totals = Formatters.CalculateInvoiceTotals([(1m, subtotalHt)], discountPct, vatPct);
        var num = Db.NextInvoiceNumber(_currentCompany.Id);
        SaveInvoiceRecord(new InvoiceEntity(Formatters.NewUuid(), _currentCompany.Id, num, customer.Trim(), summary.Trim(), (double)totals.TaxableHt, (double)discountPct, (double)vatPct, (double)totals.VatAmount, (double)totals.TotalTtc, _currentCompany.Currency, "EN ATTENTE", Formatters.NowMs(), Formatters.NowMs() + 30L * 86_400_000L), true);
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

    public void PreviewBackup(BackupRecordEntity rec, string password)
    {
        try
        {
            var p = Backups.PreviewPortableBackup(rec, password);
            StatusMessage = $"Archive valide ({p.CompanyName}) : {p.EmployeesCount} emp., {p.VehiclesCount} véh., {p.ContractsCount} ctr., {p.DocumentsCount} doc. ({p.AttachmentsIncludedCount} pièce(s)), {p.InvoicesCount} fact., {p.OutboxCount} outbox. [{p.EncryptionSummary}]";
        }
        catch (Exception ex) { StatusMessage = $"Prévisualisation refusée : {ex.Message}"; }
    }

    public void ExportBackupDialog(BackupRecordEntity rec)
    {
        if (!File.Exists(rec.FilePath)) { StatusMessage = "Fichier local introuvable."; return; }
        var dlg = new SaveFileDialog { FileName = rec.FileName, Filter = "Sauvegarde COMPANY GUARD (*.cgbak)|*.cgbak" };
        if (dlg.ShowDialog() != true) return;
        try
        {
            File.Copy(rec.FilePath, dlg.FileName, overwrite: true);
            StatusMessage = $"Sauvegarde exportée vers {Path.GetFileName(dlg.FileName)}.";
        }
        catch (Exception ex) { StatusMessage = $"Échec export : {ex.Message}"; }
    }

    public void ImportBackupDialog()
    {
        if (_currentCompany is null || _currentUser is null || !Roles.CanRestoreBackup(_currentUser.Role))
        {
            StatusMessage = "Permission refusée : rôle administrateur requis.";
            return;
        }
        var dlg = new OpenFileDialog { Title = "Importer une sauvegarde portable (.cgbak)", Filter = "Sauvegarde COMPANY GUARD (*.cgbak)|*.cgbak|Tous fichiers|*.*" };
        if (dlg.ShowDialog() != true) return;
        try
        {
            var raw = File.ReadAllBytes(dlg.FileName);
            var sha = SecurityService.Sha256Hex(raw);
            var destDir = Path.Combine(Db.BackupsDirectory, _currentCompany.Id);
            Directory.CreateDirectory(destDir);
            var fileName = $"import_{Formatters.NowMs()}_{Path.GetFileName(dlg.FileName)}";
            var destPath = Path.Combine(destDir, fileName);
            File.WriteAllBytes(destPath, raw);
            var rec = new BackupRecordEntity(Formatters.NewUuid(), _currentCompany.Id, fileName, destPath, 0, raw.Length, sha, true, true, 3, "PORTABLE_AES256GCM", "Importée (à vérifier avec mot de passe)", Formatters.NowMs());
            Db.InsertBackupRecord(rec);
            StatusMessage = $"Sauvegarde importée ({fileName}). Saisissez son mot de passe puis cliquez sur « Prévisualiser » ou « Restaurer ». ";
            RefreshActiveData();
        }
        catch (Exception ex) { StatusMessage = $"Échec import : {ex.Message}"; }
    }

    public void ToggleDeviceApproval(ConnectedDeviceEntity device)
    {
        if (_currentUser is null || _currentCompany is null || !Roles.CanManageDevices(_currentUser.Role))
        {
            StatusMessage = "Permission refusée : rôle administrateur requis.";
            return;
        }
        if (device.IsCurrentDevice) { StatusMessage = "Impossible de révoquer l'appareil actif."; return; }
        Db.ToggleDeviceApproval(_currentCompany.Id, _currentUser.FullName, device.Id, device.IsRevoked);
        StatusMessage = device.IsRevoked ? $"Appareil « {device.DeviceName} » approuvé." : $"Appareil « {device.DeviceName} » révoqué.";
        RefreshActiveData();
    }

    public void ResolveConflict(SyncConflictEntity conflict, string choice)
    {
        if (_currentUser is null || _currentCompany is null || !RequireWrite()) return;
        Db.ResolveConflict(_currentCompany.Id, _currentUser.FullName, conflict, choice);
        StatusMessage = $"Conflit résolu ({choice}).";
        RefreshActiveData();
    }

    public void CreateLocalUser(string fullName, string email, string role, string password)
    {
        if (_currentUser is null || _currentCompany is null || !Roles.CanManageDevices(_currentUser.Role))
        {
            StatusMessage = "Permission refusée : rôle administrateur requis.";
            return;
        }
        try
        {
            Db.CreateLocalUser(_currentCompany.Id, _currentUser.FullName, fullName, email, role, password);
            StatusMessage = $"Compte local « {email.Trim()} » ({role}) créé.";
            RefreshActiveData();
        }
        catch (Exception ex) { StatusMessage = ex.Message; }
    }

    public void ChangeOwnPassword(string currentPassword, string newPassword)
    {
        if (_currentUser is null || _currentCompany is null) return;
        try
        {
            Db.ChangePassword(_currentCompany.Id, _currentUser.Id, _currentUser.FullName, currentPassword, newPassword);
            StatusMessage = "Mot de passe modifié avec succès.";
        }
        catch (Exception ex) { StatusMessage = ex.Message; }
    }

    public async Task ConnectToServerAsync(string rawUrl, string rawPort, string workspaceId, string email, string password)
    {
        if (_currentUser is null || _currentCompany is null || !Roles.CanEditServerSettings(_currentUser.Role))
        {
            StatusMessage = "Permission refusée : rôle administrateur requis.";
            return;
        }
        SyncStatusMessage = "Connexion au serveur privé…";
        var res = await _syncClient.LoginAsync(rawUrl, rawPort, email, password, Environment.MachineName);
        if (!res.Success)
        {
            IsServerConnected = false;
            ServerHealthMessage = res.Message;
            SyncStatusMessage = "Non connecté (données locales préservées).";
            StatusMessage = res.Message;
            return;
        }
        _serverAccessToken = res.AccessToken;
        _serverDeviceId = string.IsNullOrWhiteSpace(res.RemoteDeviceId) ? "windows-local" : res.RemoteDeviceId;
        ServerPort = (rawPort ?? "").Trim();
        ServerWorkspaceId = string.IsNullOrWhiteSpace(workspaceId) ? res.RemoteCompanyId : workspaceId.Trim();
        var updated = _currentCompany with { ServerUrl = rawUrl.Trim(), WorkspaceMode = "CENTRAL_LINKED" };
        Db.UpdateCompany(updated, _currentUser.FullName);
        CurrentCompany = updated;
        IsServerConnected = true;
        ServerHealthMessage = res.Message;
        SyncStatusMessage = "Connecté au serveur privé — prêt à synchroniser.";
        StatusMessage = res.Message;
        RefreshActiveData();
    }

    public void DisconnectFromServer()
    {
        _serverAccessToken = "";
        IsServerConnected = false;
        if (_currentUser is not null && _currentCompany is not null)
        {
            var updated = _currentCompany with { WorkspaceMode = "LOCAL_ONLY" };
            Db.UpdateCompany(updated, _currentUser.FullName);
            CurrentCompany = updated;
        }
        SyncStatusMessage = "Déconnecté. Toutes les données locales et la file Outbox sont intactes.";
        ServerHealthMessage = "Serveur déconnecté — mode hors ligne actif.";
        StatusMessage = ServerHealthMessage;
        RefreshActiveData();
    }

    public async Task SyncNowAsync()
    {
        if (_currentCompany is null || _currentUser is null) return;
        if (!IsServerConnected || string.IsNullOrWhiteSpace(_serverAccessToken))
        {
            ServerHealthMessage = "Non connecté au serveur. Cliquez d'abord sur « Connecter ».";
            SyncStatusMessage = ServerHealthMessage;
            StatusMessage = ServerHealthMessage;
            return;
        }
        SyncStatusMessage = "Synchronisation en cours…";
        var summary = await _syncClient.PushAndPullAsync(Db, _currentCompany.Id, _currentCompany.ServerUrl, _serverAccessToken, _serverDeviceId, _serverPort, _serverWorkspaceId);
        if (summary.SyncedAtMs.HasValue)
            LastSyncLabel = DateTimeOffset.FromUnixTimeMilliseconds(summary.SyncedAtMs.Value).LocalDateTime.ToString("dd/MM/yyyy HH:mm");
        ServerHealthMessage = summary.Message;
        SyncStatusMessage = summary.Message;
        StatusMessage = summary.Message;
        RefreshActiveData();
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

    public async Task TestServerHealthWithInputAsync(string rawUrl, string rawPort)
    {
        ServerHealthMessage = "Test en cours…";
        var res = await _syncClient.TestHealthAsync(rawUrl, rawPort);
        ServerHealthMessage = res.Message;
    }

    private async Task TestServerHealthAsync()
    {
        if (_currentCompany is null) return;
        await TestServerHealthWithInputAsync(_currentCompany.ServerUrl, _serverPort);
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

    public void Dispose()
    {
        _idleLockTimer.Stop();
        _reminderTimer.Dispose();
    }
}
