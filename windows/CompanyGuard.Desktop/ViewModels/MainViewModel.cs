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
    private readonly CloudSyncService _cloud = new();
    private readonly System.Windows.Threading.DispatcherTimer _cloudSyncTimer;
    private bool _syncInFlight;
    private bool _cloudBusy;
    private readonly ReminderBackgroundService _reminderTimer;
    private readonly DesktopNotificationService _notifications;
    private readonly ReminderScheduleStore _scheduleStore = new();
    private readonly HashSet<string> _notifiedReminderKeys = new(StringComparer.Ordinal);
    private readonly System.Windows.Threading.DispatcherTimer _idleLockTimer;
    private DateTime _lastActivityUtc = DateTime.UtcNow;
    private static readonly TimeSpan InactivityLockTimeout = TimeSpan.FromMinutes(10);

    public event Action? SessionAutoLocked;
    public event Action? OpenRemindersRequested;
    public event Action? ExitRequested;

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
    private string _serverHealthMessage = "Synchronisation automatique sécurisée.";
    private string _serverPort = "";
    private string _serverWorkspaceId = "";
    private bool _isServerConnected;
    private string _lastSyncLabel = "Jamais";
    private string _syncStatusMessage = "Mode hors ligne. Vos données restent disponibles localement.";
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
            var normalized = value is App.ThemeLight or App.ThemeDark or App.ThemeSystem ? value : App.ThemeLight;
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
    public string ConnectionStatusLabel => _cloudBusy ? "SYNCHRONISATION EN COURS" : _isServerConnected ? "SYNCHRONISÉ" : "MODE HORS LIGNE";
    public string LastSyncLabel { get => _lastSyncLabel; private set => SetProperty(ref _lastSyncLabel, value); }
    public string SyncStatusMessage { get => _syncStatusMessage; private set => SetProperty(ref _syncStatusMessage, value); }
    public PairingTokenState? PairingSession { get => _pairingSession; set => SetProperty(ref _pairingSession, value); }
    public DatabaseDiagnostics? Diagnostics { get => _diagnostics; set => SetProperty(ref _diagnostics, value); }
    public UserAccountEntity? CurrentUser { get => _currentUser; private set { SetProperty(ref _currentUser, value); OnPropertyChanged(nameof(IsAuthenticated)); } }
    public CompanyEntity? CurrentCompany { get => _currentCompany; private set { SetProperty(ref _currentCompany, value); OnPropertyChanged(nameof(IsAuthenticated)); } }

    public string WorkspaceBadge => _cloudBusy
        ? "SYNCHRONISATION EN COURS"
        : _isServerConnected
            ? "ESPACE CLOUD CONNECTÉ"
            : "LOCAL HORS LIGNE";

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
    public ICommand RecoverPasswordCommand { get; }

    public MainViewModel()
    {
        _uiPrefs = App.LoadUiPreferences();
        _themeMode = _uiPrefs.ThemeMode;
        _darkTheme = App.ResolveEffectiveDark(_themeMode);
        Db = new DatabaseService();
        Backups = new BackupService(Db);
        _isRegisterMode = !Db.HasAnyLocalAccount() && !_cloud.IsConfigured;

        NavigateCommand = new RelayCommand(p => { if (p is string mod) ActiveModule = mod; });
        LogoutCommand = new RelayCommand(Logout);
        RefreshCommand = new RelayCommand(RefreshActiveData);
        GeneratePairingCommand = new AsyncRelayCommand(GeneratePairingTokenAsync);
        RevokePairingCommand = new AsyncRelayCommand(RevokePairingTokenAsync);
        TestServerCommand = new AsyncRelayCommand(SyncNowAsync);
        RecoverPasswordCommand = new AsyncRelayCommand(RecoverPasswordAsync);

        _notifications = new DesktopNotificationService(
            () => OpenRemindersRequested?.Invoke(),
            SnoozeAllActiveReminders,
            () => ExitRequested?.Invoke());
        RestorePersistedReminders();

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

        // Synchronisation automatique sobre : toutes les 2 minutes si connecté, et au retour du réseau.
        _cloudSyncTimer = new System.Windows.Threading.DispatcherTimer
        {
            Interval = TimeSpan.FromMinutes(2)
        };
        _cloudSyncTimer.Tick += async (_, _) => await AutoSyncTickAsync();
        _cloudSyncTimer.Start();
        System.Net.NetworkInformation.NetworkChange.NetworkAvailabilityChanged += OnNetworkAvailabilityChanged;
    }

    private void OnNetworkAvailabilityChanged(object? sender, System.Net.NetworkInformation.NetworkAvailabilityEventArgs e)
    {
        if (!e.IsAvailable) return;
        System.Windows.Application.Current?.Dispatcher.BeginInvoke(new Action(() =>
        {
            if (IsAuthenticated && !_syncInFlight) _ = SyncNowAsync();
        }));
    }

    private async Task AutoSyncTickAsync()
    {
        if (!IsAuthenticated || _syncInFlight || _currentUser is null || _currentCompany is null) return;
        if (!_cloud.IsConfigured) return;
        if (_cloud.GetLink(_currentCompany.Id, _currentUser.Id) is null)
        {
            // Session locale restaurée : tentative de reconnexion silencieuse via le jeton conservé (DPAPI).
            if (_cloud.HasStoredSession) await ConnectCloudAfterAuthAsync(_currentUser.Email, null, allowSignUp: false);
            return;
        }
        await SyncNowAsync();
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
            StatusMessage = $"Espace « {company.Name} » créé.";
            RefreshActiveData();
            _ = ConnectCloudAfterAuthAsync(AuthEmail, password, allowSignUp: true);
            return true;
        }
        catch (Exception ex)
        {
            AuthError = ex.Message;
            return false;
        }
    }

    public async Task<bool> TryLoginAsync(string password)
    {
        AuthError = "";
        var email = (AuthEmail ?? "").Trim().ToLowerInvariant();
        if (string.IsNullOrWhiteSpace(email))
        {
            AuthError = "Adresse e-mail requise.";
            return false;
        }

        // Existing local credentials remain authoritative. A wrong local password must
        // never fall through to cloud authentication.
        if (Db.HasLocalAccount(email))
            return TryLogin(password);

        try
        {
            var bootstrap = await _cloud.BootstrapSingleWorkspaceAsync(
                Db,
                email,
                password,
                string.IsNullOrWhiteSpace(AuthOwnerName) ? email.Split('@')[0] : AuthOwnerName.Trim());

            if (!bootstrap.Success || bootstrap.User is null || bootstrap.Company is null)
            {
                AuthError = bootstrap.Message;
                return false;
            }

            CurrentUser = bootstrap.User;
            CurrentCompany = bootstrap.Company;
            _lastActivityUtc = DateTime.UtcNow;
            IsServerConnected = bootstrap.CloudConnected;
            var link = _cloud.GetLink(bootstrap.Company.Id, bootstrap.User.Id);
            _serverWorkspaceId = link?.CloudCompanyId ?? "";
            _serverDeviceId = link?.CloudDeviceId ?? "";
            StatusMessage = bootstrap.Message;
            SyncStatusMessage = bootstrap.Message;
            ServerHealthMessage = bootstrap.CloudConnected
                ? "Connexion cloud active."
                : bootstrap.PendingApproval ? "Appareil en attente d'approbation." : "Données locales prêtes ; synchronisation différée.";
            RefreshActiveData();
            return true;
        }
        catch (Exception ex)
        {
            AuthError = "Connexion cloud impossible : " + ex.Message;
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
            _ = ConnectCloudAfterAuthAsync(AuthEmail, password, allowSignUp: false);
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
        // Remove the local cloud credential immediately; server revocation is best-effort.
        _ = _cloud.SignOutAsync();

        CurrentUser = null;
        CurrentCompany = null;
        ActiveModule = "DASHBOARD";
        AuthError = "";
        PairingSession = null;
        _serverDeviceId = "";
        _serverWorkspaceId = "";
        IsServerConnected = false;
        SyncStatusMessage = "Mode hors ligne. Vos données restent disponibles localement.";
        StatusMessage = "Session verrouillée.";

        Employees.Clear();
        Vehicles.Clear();
        Equipment.Clear();
        Contracts.Clear();
        Documents.Clear();
        Tasks.Clear();
        Appointments.Clear();
        StockItems.Clear();
        StockMovements.Clear();
        Invoices.Clear();
        Reminders.Clear();
        Trash.Clear();
        SearchResults.Clear();
        Devices.Clear();
        Users.Clear();
        Outbox.Clear();
        Conflicts.Clear();
        AuditLogs.Clear();
        BackupRecords.Clear();
        Diagnostics = null;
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

        void AddSoon(string id, string title, string sub, string cat, long? dueAt, int? warnOverride = null)
        {
            if (dueAt is null or <= 0) return;
            var defaultLead = ReminderLifecycleRules.DefaultLeadDays.TryGetValue(cat, out var d) ? d : 30;
            var warnDays = warnOverride ?? _uiPrefs.LeadDaysFor(cat, defaultLead);
            if (!ReminderLifecycleRules.IsInLeadWindow(dueAt.Value, now, warnDays)) return;
            states.TryGetValue(id, out var st);
            var severity = ReminderLifecycleRules.SeverityFor(dueAt.Value, now);
            list.Add(new DerivedReminder(id, title, sub, cat, dueAt, severity, st?.IsRead == true, st?.SnoozedUntilAt > now));
        }

        foreach (var c in Contracts) AddSoon($"contract:{c.Id}", $"Contrat : {c.Title}", c.PartyName, "CONTRAT", c.EndDateAt);
        foreach (var v in Vehicles)
        {
            AddSoon($"veh_ins:{v.Id}", $"Assurance : {v.Brand} {v.Model}", v.RegistrationNumber, "VÉHICULE", v.InsuranceExpiryAt);
            AddSoon($"veh_ct:{v.Id}", $"Contrôle tech. : {v.Brand} {v.Model}", v.RegistrationNumber, "VÉHICULE", v.InspectionExpiryAt);
        }
        foreach (var q in Equipment) AddSoon($"eq_mnt:{q.Id}", $"Révision : {q.Name}", q.Location, "ÉQUIPEMENT", q.NextMaintenanceAt);
        foreach (var e in Employees) AddSoon($"emp_doc:{e.Id}", $"Document : {e.FullName}", e.JobTitle, "EMPLOYÉ", e.DocumentExpiryAt);
        foreach (var t in Tasks.Where(x => x.Status != "TERMINÉE")) AddSoon($"task:{t.Id}", $"Tâche : {t.Title}", t.AssigneeName, "TÂCHE", t.DueDateAt, 10);
        foreach (var s in StockItems.Where(x => x.Quantity <= x.MinThreshold))
        {
            var id = $"stock:{s.Id}";
            states.TryGetValue(id, out var st);
            list.Add(new DerivedReminder(id, $"Stock bas : {s.Name}", $"{s.Quantity} {s.Unit} (seuil {s.MinThreshold})", "STOCK", null, s.Quantity <= 0 ? "URGENT" : "ATTENTION", st?.IsRead == true, st?.SnoozedUntilAt > now));
        }
        var ordered = list.OrderBy(r => r.IsSnoozed).ThenBy(r => r.IsRead).ThenBy(r => r.Severity == "URGENT" ? 0 : r.Severity == "ATTENTION" ? 1 : 2).ToList();
        Replace(Reminders, ordered);
        PersistAndNotifyReminders(ordered, states);
    }

    public bool NotificationsEnabled
    {
        get => _uiPrefs.NotificationsEnabled;
        set
        {
            if (_uiPrefs.NotificationsEnabled == value) return;
            _uiPrefs.NotificationsEnabled = value;
            App.SaveUiPreferences(_uiPrefs);
            OnPropertyChanged();
        }
    }

    public bool QuietHoursEnabled
    {
        get => _uiPrefs.QuietHoursEnabled;
        set
        {
            if (_uiPrefs.QuietHoursEnabled == value) return;
            _uiPrefs.QuietHoursEnabled = value;
            App.SaveUiPreferences(_uiPrefs);
            OnPropertyChanged();
        }
    }

    private bool IsQuietHoursNow()
    {
        var hour = DateTime.Now.Hour;
        var start = Math.Clamp(_uiPrefs.QuietStartHour, 0, 23);
        var end = Math.Clamp(_uiPrefs.QuietEndHour, 0, 23);
        return start <= end ? hour >= start && hour < end : hour >= start || hour < end;
    }

    public bool StartWithWindows
    {
        get => _uiPrefs.StartWithWindows;
        set
        {
            if (_uiPrefs.StartWithWindows == value) return;
            _uiPrefs.StartWithWindows = value;
            App.SaveUiPreferences(_uiPrefs);
            App.ApplyStartupPreference(value);
            OnPropertyChanged();
            StatusMessage = value ? "Démarrage avec Windows activé (icône de notification)." : "Démarrage avec Windows désactivé.";
        }
    }

    private void RestorePersistedReminders()
    {
        // Après redémarrage : reprend le plan enregistré et alerte les échéances non encore notifiées.
        var state = _scheduleStore.Load();
        if (state.Items.Count == 0) return;
        foreach (var key in state.NotifiedKeys) _notifiedReminderKeys.Add(key);
        var now = Formatters.NowMs();
        var pending = ReminderLifecycleRules.SelectPending(
            state.Items, _notifiedReminderKeys,
            _uiPrefs.NotificationsEnabled,
            _uiPrefs.QuietHoursEnabled && IsQuietHoursNow(),
            now);
        foreach (var alert in pending)
        {
            _notifiedReminderKeys.Add(alert.Key);
            state.NotifiedKeys.Add(alert.Key);
            _notifications.Show(
                ReminderLifecycleRules.PrefixFor(alert.Severity) + alert.Item.Title,
                alert.Item.Subtitle,
                urgent: alert.Severity == "URGENT");
        }
        _scheduleStore.Save(state);
    }

    private void PersistAndNotifyReminders(List<DerivedReminder> reminders, Dictionary<string, ReminderStateEntity> states)
    {
        var now = Formatters.NowMs();
        var items = reminders.Where(r => !r.IsRead).Select(r => new ReminderScheduleItem
        {
            Id = r.Id,
            Title = r.Title,
            Subtitle = r.Subtitle,
            Category = r.Category,
            Severity = r.Severity,
            DueAt = r.DueAt,
            SnoozedUntil = states.TryGetValue(r.Id, out var st) ? st.SnoozedUntilAt : null
        }).ToList();

        var state = _scheduleStore.Load();
        foreach (var key in state.NotifiedKeys) _notifiedReminderKeys.Add(key);
        var pending = ReminderLifecycleRules.SelectPending(
            items, _notifiedReminderKeys,
            _uiPrefs.NotificationsEnabled,
            _uiPrefs.QuietHoursEnabled && IsQuietHoursNow(),
            now);
        foreach (var alert in pending)
        {
            _notifiedReminderKeys.Add(alert.Key);
            state.NotifiedKeys.Add(alert.Key);
            _notifications.Show(
                ReminderLifecycleRules.PrefixFor(alert.Severity) + alert.Item.Title,
                alert.Item.Subtitle,
                urgent: alert.Severity == "URGENT");
        }
        state.Items = items;
        _scheduleStore.Save(state);
    }

    /** Reporte tous les rappels actifs de 24 h (menu de l'icône de notification). */
    public void SnoozeAllActiveReminders()
    {
        if (_currentCompany is null) return;
        var until = Formatters.NowMs() + 24L * 3600_000L;
        foreach (var rem in Reminders.Where(r => !r.IsRead && !r.IsSnoozed))
            Db.SetReminderState(new ReminderStateEntity(rem.Id, _currentCompany.Id, false, until, Formatters.NowMs()));
        StatusMessage = "Tous les rappels actifs ont été reportés de 24 h.";
        RecomputeReminders();
    }

    public async Task RecoverPasswordAsync()
    {
        var email = (AuthEmail ?? "").Trim();
        if (string.IsNullOrWhiteSpace(email))
        {
            AuthError = "Saisissez d'abord votre adresse e-mail.";
            return;
        }
        try
        {
            var (success, message) = await _cloud.RecoverPasswordAsync(email);
            AuthError = message;
        }
        catch (Exception ex)
        {
            AuthError = "Envoi impossible : " + ex.Message;
        }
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
        var dlg = new SaveFileDialog { FileName = rec.FileName, Filter = "Sauvegarde REVÊTEMENT (*.cgbak)|*.cgbak" };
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
        var dlg = new OpenFileDialog { Title = "Importer une sauvegarde portable (.cgbak)", Filter = "Sauvegarde REVÊTEMENT (*.cgbak)|*.cgbak|Tous fichiers|*.*" };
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

    public async Task ToggleDeviceApproval(ConnectedDeviceEntity device)
    {
        if (_currentUser is null || _currentCompany is null || !Roles.CanManageDevices(_currentUser.Role))
        {
            StatusMessage = "Permission refusée : rôle administrateur requis.";
            return;
        }
        if (device.IsCurrentDevice) { StatusMessage = "Impossible de révoquer l'appareil actif."; return; }
        var company = _currentCompany;
        var user = _currentUser;
        if (_cloud.IsConfigured && _cloud.GetLink(company.Id, user.Id) is not null)
        {
            // Quand l'appareil est lié au cloud, la décision est prise côté serveur
            // avant toute modification locale (aucun faux succès hors ligne).
            try
            {
                var remote = await _cloud.SetDeviceApprovalAsync(company.Id, user.Id, device.Id, device.IsRevoked);
                if (!remote.Success)
                {
                    StatusMessage = remote.Message;
                    return;
                }
            }
            catch (Exception ex)
            {
                StatusMessage = "Approbation serveur impossible : " + ex.Message;
                return;
            }
        }
        Db.ToggleDeviceApproval(company.Id, user.FullName, device.Id, device.IsRevoked);
        StatusMessage = device.IsRevoked ? $"Appareil « {device.DeviceName} » approuvé." : $"Appareil « {device.DeviceName} » révoqué.";
        RefreshActiveData();
    }

    public async Task ResolveConflictAsync(SyncConflictEntity conflict, bool keepLocal)
    {
        if (_currentUser is null || _currentCompany is null || !RequireWrite()) return;
        var user = _currentUser;
        var company = _currentCompany;
        try
        {
            var result = await _cloud.ResolveConflictAsync(
                Db, company.Id, user.Id, user.FullName, conflict, keepLocal);
            if (CurrentUser?.Id != user.Id || CurrentCompany?.Id != company.Id) return;
            StatusMessage = result.Message;
            SyncStatusMessage = result.Message;
            if (result.Success) await SyncNowAsync();
            RefreshActiveData();
        }
        catch (Exception ex)
        {
            StatusMessage = "Résolution interrompue. Les données locales sont conservées : " + ex.Message;
        }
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

    /// <summary>
    /// Connexion automatique et silencieuse à l'espace cloud REVÊTEMENT.
    /// Aucune URL, clé ou port n'est demandé à l'utilisateur.
    /// </summary>
    public async Task ConnectCloudAfterAuthAsync(string email, string? password, bool allowSignUp)
    {
        if (_currentUser is null || _currentCompany is null) return;
        if (!_cloud.IsConfigured)
        {
            SyncStatusMessage = "Synchronisation indisponible sur cette version.";
            return;
        }
        if (_syncInFlight) return;
        var user = _currentUser;
        var company = _currentCompany;
        if (string.IsNullOrWhiteSpace(user.Email))
        {
            ServerHealthMessage = "Compte sans adresse e-mail : synchronisation désactivée.";
            SyncStatusMessage = "Mode hors ligne.";
            return;
        }

        _syncInFlight = true;
        _cloudBusy = true;
        SyncStatusMessage = "Synchronisation en cours…";
        OnPropertyChanged(nameof(ConnectionStatusLabel));
        OnPropertyChanged(nameof(WorkspaceBadge));
        try
        {
            var link = _cloud.GetLink(company.Id, user.Id);
            CloudConnectionResult res;
            if (link is not null && string.IsNullOrEmpty(password))
            {
                // Déjà associé : la synchro régulière gère le renouvellement de session.
                res = new CloudConnectionResult(true, "Connecté.", link.CloudCompanyId, link.Role);
            }
            else
            {
                res = await _cloud.ConnectAsync(Db, company, user, password, allowSignUp);
            }

            if (CurrentUser?.Id != user.Id) return; // session changée entre-temps

            ServerHealthMessage = res.Message;
            if (!res.Connected)
            {
                IsServerConnected = false;
                SyncStatusMessage = res.Message;
                StatusMessage = res.Message;
                return;
            }

            IsServerConnected = true;
            _serverWorkspaceId = res.CloudCompanyId;
            _serverDeviceId = _cloud.GetLink(company.Id, user.Id)?.CloudDeviceId ?? "";
            if (_currentCompany is not null && _currentCompany.WorkspaceMode != "CLOUD")
            {
                var updated = _currentCompany with { WorkspaceMode = "CLOUD" };
                Db.UpdateCompany(updated, user.FullName);
                CurrentCompany = updated;
            }
        }
        catch (Exception ex)
        {
            IsServerConnected = false;
            ServerHealthMessage = "Connexion perdue. Mode hors ligne actif.";
            SyncStatusMessage = "Mode hors ligne : " + ex.Message;
            StatusMessage = SyncStatusMessage;
        }
        finally
        {
            _syncInFlight = false;
            _cloudBusy = false;
            OnPropertyChanged(nameof(ConnectionStatusLabel));
            OnPropertyChanged(nameof(WorkspaceBadge));
        }

        if (IsServerConnected && CurrentUser?.Id == user.Id)
            await SyncNowAsync();
    }

    public async Task SyncNowAsync()
    {
        if (_currentUser is null || _currentCompany is null) return;
        if (!_cloud.IsConfigured)
        {
            SyncStatusMessage = "Synchronisation indisponible sur cette version.";
            return;
        }
        if (_syncInFlight) return;

        var user = _currentUser;
        var company = _currentCompany;
        if (_cloud.GetLink(company.Id, user.Id) is null)
        {
            if (!_cloud.HasStoredSession)
            {
                IsServerConnected = false;
                ServerHealthMessage = "Connexion cloud requise : déconnectez-vous puis reconnectez-vous.";
                SyncStatusMessage = ServerHealthMessage;
                return;
            }
            // Association initiale / reconnexion silencieuse avec le jeton conservé.
            if (_cloud.GetLink(company.Id, user.Id) is null)
            {
                await ConnectCloudAfterAuthAsync(user.Email, null, allowSignUp: false);
                return;
            }
        }

        _syncInFlight = true;
        _cloudBusy = true;
        SyncStatusMessage = "Synchronisation en cours…";
        OnPropertyChanged(nameof(ConnectionStatusLabel));
        OnPropertyChanged(nameof(WorkspaceBadge));
        try
        {
            var summary = await _cloud.SyncAsync(Db, company.Id, user.FullName, user.Id);
            if (CurrentUser?.Id != user.Id) return;
            if (summary.SyncedAtMs.HasValue)
                LastSyncLabel = DateTimeOffset.FromUnixTimeMilliseconds(summary.SyncedAtMs.Value).LocalDateTime.ToString("dd/MM/yyyy HH:mm");

            if (summary.Success)
            {
                IsServerConnected = true;
                ServerHealthMessage = "Synchronisation sécurisée active.";
                SyncStatusMessage = summary.Message.StartsWith("Synchronisation terminée", StringComparison.OrdinalIgnoreCase)
                    ? summary.Message
                    : "Synchronisation terminée. " + summary.Message;
                StatusMessage = SyncStatusMessage;
            }
            else
            {
                IsServerConnected = false;
                ServerHealthMessage = "Connexion perdue. Mode hors ligne actif. Vos modifications restent en attente.";
                SyncStatusMessage = summary.Message;
                StatusMessage = summary.Message;
            }
            RefreshActiveData();
        }
        catch (Exception ex)
        {
            IsServerConnected = false;
            ServerHealthMessage = "Connexion perdue. Mode hors ligne actif. Vos modifications restent en attente.";
            SyncStatusMessage = "Mode hors ligne : " + ex.Message;
        }
        finally
        {
            _syncInFlight = false;
            _cloudBusy = false;
            OnPropertyChanged(nameof(ConnectionStatusLabel));
            OnPropertyChanged(nameof(WorkspaceBadge));
        }
    }

    public void SaveCompanySettings(string currency, double vatRate)
    {
        if (_currentUser is null || _currentCompany is null) return;
        if (!Roles.CanEditServerSettings(_currentUser.Role))
        {
            StatusMessage = "Permission refusée : rôle administrateur requis.";
            return;
        }
        var updated = _currentCompany with { Currency = currency, DefaultVatRate = vatRate };
        Db.UpdateCompany(updated, _currentUser.FullName);
        CurrentCompany = updated;
        StatusMessage = "Paramètres enregistrés.";
        RefreshActiveData();
    }

    private async Task GeneratePairingTokenAsync()
    {
        if (_currentUser is null || _currentCompany is null) return;
        if (!Roles.CanManageDevices(_currentUser.Role))
        {
            StatusMessage = "Permission refusée : rôle administrateur requis.";
            return;
        }

        try
        {
            var result = await _cloud.CreatePairingTokenAsync(
                _currentCompany.Id, _currentUser.Id, Roles.Manager);
            if (!result.Success || result.Token is null)
            {
                StatusMessage = result.Message;
                PairingSession = null;
                return;
            }
            PairingSession = result.Token;
            StatusMessage = result.Message;
        }
        catch (Exception ex)
        {
            PairingSession = null;
            StatusMessage = "Création du jeton impossible : " + ex.Message;
        }
    }

    private async Task RevokePairingTokenAsync()
    {
        if (PairingSession is null || _currentUser is null || _currentCompany is null) return;
        if (!Roles.CanManageDevices(_currentUser.Role))
        {
            StatusMessage = "Permission refusée : rôle administrateur requis.";
            return;
        }

        var result = await _cloud.RevokePairingTokenAsync(
            _currentCompany.Id, _currentUser.Id, PairingSession);
        if (result.Success)
        {
            PairingSession = PairingSession with { Revoked = true };
        }
        StatusMessage = result.Message;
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
        _cloudSyncTimer.Stop();
        System.Net.NetworkInformation.NetworkChange.NetworkAvailabilityChanged -= OnNetworkAvailabilityChanged;
        _reminderTimer.Dispose();
        _notifications.Dispose();
    }
}
