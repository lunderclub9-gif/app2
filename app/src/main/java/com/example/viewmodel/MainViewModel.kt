package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CompanyGuardApp
import com.example.data.local.*
import com.example.data.repository.BackupPreview
import com.example.data.repository.DatabaseDiagnostics
import com.example.data.repository.DerivedReminder
import com.example.data.repository.LoginOutcome
import com.example.data.repository.PairingCompletion
import com.example.data.repository.ServerHealthResult
import com.example.security.SecurityManager
import com.example.ui.theme.AppThemeMode
import com.example.util.Formatters
import com.example.util.LocalNotificationHelper
import com.example.util.ReminderAlarmScheduler
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class AppRoute {
    DASHBOARD,
    MODULES,
    EMPLOYEES,
    FLEET_EQUIPMENT,
    CONTRACTS_DOCS,
    OPERATIONS,
    INVENTORY,
    INVOICES,
    SEARCH,
    REMINDERS,
    TRASH,
    SETTINGS_SYNC
}

data class TrashEntry(
    val id: String,
    val entityType: String,
    val title: String,
    val subtitle: String,
    val deletedAt: Long
)

data class SearchResultItem(
    val id: String,
    val category: String,
    val title: String,
    val subtitle: String,
    val targetRoute: AppRoute
)

data class PairingSession(
    val token: String,
    val expiresAt: Long,
    val companyId: String
)

data class MainUiState(
    val isBooting: Boolean = true,
    val hasLocalAccounts: Boolean = false,
    val currentUser: UserAccountEntity? = null,
    val currentCompany: CompanyEntity? = null,
    val darkTheme: Boolean = true,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val viewModes: Map<String, String> = emptyMap(),
    val currentRoute: AppRoute = AppRoute.DASHBOARD,
    val routeHistory: List<AppRoute> = emptyList(),
    val authError: String? = null,
    val authLoading: Boolean = false,
    val pairingRequiredEmail: String? = null,
    val pairingMessage: String? = null,
    val pairingPendingApproval: Boolean = false,
    val feedbackMessage: String? = null,
    val isTestingServer: Boolean = false,
    val isSyncing: Boolean = false,
    val serverHealth: ServerHealthResult? = null,
    val serverPort: String = "",
    val serverWorkspaceId: String = "",
    val isServerConnected: Boolean = false,
    val lastSyncAt: Long? = null,
    val syncStatusMessage: String = "Mode hors ligne. Vos données restent disponibles localement.",
    val serverError: String? = null,
    val pairingSession: SecurityManager.PairingTokenState? = null,
    val backupPreview: BackupPreview? = null,
    val diagnostics: DatabaseDiagnostics? = null,
    val employees: List<EmployeeEntity> = emptyList(),
    val vehicles: List<VehicleEntity> = emptyList(),
    val equipment: List<EquipmentEntity> = emptyList(),
    val contracts: List<ContractEntity> = emptyList(),
    val documents: List<DocAttachmentEntity> = emptyList(),
    val tasks: List<TaskEntity> = emptyList(),
    val appointments: List<AppointmentEntity> = emptyList(),
    val stockItems: List<StockItemEntity> = emptyList(),
    val stockMovements: List<StockMovementEntity> = emptyList(),
    val invoices: List<InvoiceEntity> = emptyList(),
    val reminders: List<DerivedReminder> = emptyList(),
    val trash: List<TrashEntry> = emptyList(),
    val devices: List<ConnectedDeviceEntity> = emptyList(),
    val outbox: List<SyncOutboxEntity> = emptyList(),
    val conflicts: List<SyncConflictEntity> = emptyList(),
    val auditLogs: List<AuditLogEntity> = emptyList(),
    val backups: List<BackupRecordEntity> = emptyList()
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = (application as CompanyGuardApp).repository
    private val prefs = application.getSharedPreferences("cg_ui_prefs", Context.MODE_PRIVATE)

    private val _sessionCompanyId = MutableStateFlow<String?>(null)
    private val initialThemeMode = AppThemeMode.fromStorage(
        raw = prefs.getString("theme_mode", null),
        legacyDark = prefs.getBoolean("dark_theme", true)
    )
    private val initialViewModes = mapOf(
        "employees" to (prefs.getString("view_employees", "cards") ?: "cards"),
        "vehicles" to (prefs.getString("view_vehicles", "cards") ?: "cards"),
        "equipment" to (prefs.getString("view_equipment", "cards") ?: "cards"),
        "contracts" to (prefs.getString("view_contracts", "cards") ?: "cards"),
        "documents" to (prefs.getString("view_documents", "list") ?: "list"),
        "tasks" to (prefs.getString("view_tasks", "list") ?: "list"),
        "appointments" to (prefs.getString("view_appointments", "timeline") ?: "timeline"),
        "inventory" to (prefs.getString("view_inventory", "cards") ?: "cards"),
        "invoices" to (prefs.getString("view_invoices", "cards") ?: "cards")
    )
    private val _baseState = MutableStateFlow(
        MainUiState(
            darkTheme = initialThemeMode == AppThemeMode.DARK,
            themeMode = initialThemeMode,
            viewModes = initialViewModes,
            serverPort = prefs.getString("server_port", "") ?: "",
            serverWorkspaceId = prefs.getString("server_workspace_id", "") ?: "",
            lastSyncAt = prefs.getLong("last_sync_at", 0L).takeIf { it > 0L }
        )
    )

    val uiState: StateFlow<MainUiState> = _baseState.asStateFlow()

    init {
        viewModelScope.launch {
            val hasAccounts = repo.hasAnyLocalAccount()
            val saved = repo.restoreSavedSession()
            if (saved != null) {
                val user = repo.getUserById(saved.first)
                val company = repo.getCompanyById(saved.second)
                if (user != null && company != null) {
                    _baseState.update {
                        it.copy(
                            isBooting = false,
                            hasLocalAccounts = true,
                            currentUser = user,
                            currentCompany = company
                        )
                    }
                    _sessionCompanyId.value = company.id
                    // Reconnexion cloud silencieuse via le jeton conservé (Android Keystore).
                    launchCloudConnect(user.email, null, false)
                } else {
                    _baseState.update { it.copy(isBooting = false, hasLocalAccounts = hasAccounts) }
                }
            } else {
                _baseState.update { it.copy(isBooting = false, hasLocalAccounts = hasAccounts) }
            }
        }

        // Souscriptions réactives Room filtrées par companyId
        observeWorkspaceStreams()

        // Synchronisation automatique sobre : toutes les 2 minutes, uniquement si une session existe.
        viewModelScope.launch {
            while (isActive) {
                delay(120_000L)
                val st = _baseState.value
                val company = st.currentCompany
                if (!st.isBooting && !st.isSyncing && company != null && st.currentUser != null) {
                    if (repo.cloud.getLink(company.id) != null || repo.cloud.hasStoredSession()) {
                        syncWithRemoteServer()
                    }
                }
            }
        }
    }

    private fun observeWorkspaceStreams() {
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeEmployees(cid) }
                .collect { list -> _baseState.update { it.copy(employees = list) }; recomputeReminders() }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeVehicles(cid) }
                .collect { list -> _baseState.update { it.copy(vehicles = list) }; recomputeReminders() }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeEquipment(cid) }
                .collect { list -> _baseState.update { it.copy(equipment = list) }; recomputeReminders() }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeContracts(cid) }
                .collect { list -> _baseState.update { it.copy(contracts = list) }; recomputeReminders() }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeDocuments(cid) }
                .collect { list -> _baseState.update { it.copy(documents = list) } }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeTasks(cid) }
                .collect { list -> _baseState.update { it.copy(tasks = list) }; recomputeReminders() }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeAppointments(cid) }
                .collect { list -> _baseState.update { it.copy(appointments = list) } }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeStock(cid) }
                .collect { list -> _baseState.update { it.copy(stockItems = list) }; recomputeReminders() }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeStockMovements(cid) }
                .collect { list -> _baseState.update { it.copy(stockMovements = list) } }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeInvoices(cid) }
                .collect { list -> _baseState.update { it.copy(invoices = list) }; recomputeReminders() }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeDevices(cid) }
                .collect { list -> _baseState.update { it.copy(devices = list) } }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeOutbox(cid) }
                .collect { list -> _baseState.update { it.copy(outbox = list) } }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeConflicts(cid) }
                .collect { list -> _baseState.update { it.copy(conflicts = list) } }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeAudit(cid) }
                .collect { list -> _baseState.update { it.copy(auditLogs = list) } }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeBackups(cid) }
                .collect { list -> _baseState.update { it.copy(backups = list) } }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid -> repo.observeReminderStates(cid) }
                .collect { states ->
                    reminderStatesCache = states.associateBy { it.id }
                    recomputeReminders()
                }
        }
        viewModelScope.launch {
            _sessionCompanyId.filterNotNull().flatMapLatest { cid ->
                combine(
                    repo.observeDeletedEmployees(cid),
                    repo.observeDeletedVehicles(cid),
                    repo.observeDeletedEquipment(cid),
                    repo.observeDeletedContracts(cid),
                    repo.observeDeletedDocuments(cid),
                    repo.observeDeletedTasks(cid),
                    repo.observeDeletedAppointments(cid),
                    repo.observeDeletedStock(cid),
                    repo.observeDeletedInvoices(cid)
                ) { arr ->
                    val items = mutableListOf<TrashEntry>()
                    @Suppress("UNCHECKED_CAST")
                    (arr[0] as List<EmployeeEntity>).forEach { items.add(TrashEntry(it.id, "EMPLOYÉ", it.fullName, it.jobTitle, it.deletedAt ?: 0L)) }
                    @Suppress("UNCHECKED_CAST")
                    (arr[1] as List<VehicleEntity>).forEach { items.add(TrashEntry(it.id, "VÉHICULE", "${it.brand} ${it.model}", it.registrationNumber, it.deletedAt ?: 0L)) }
                    @Suppress("UNCHECKED_CAST")
                    (arr[2] as List<EquipmentEntity>).forEach { items.add(TrashEntry(it.id, "ÉQUIPEMENT", it.name, it.serialNumber, it.deletedAt ?: 0L)) }
                    @Suppress("UNCHECKED_CAST")
                    (arr[3] as List<ContractEntity>).forEach { items.add(TrashEntry(it.id, "CONTRAT", it.title, it.partyName, it.deletedAt ?: 0L)) }
                    @Suppress("UNCHECKED_CAST")
                    (arr[4] as List<DocAttachmentEntity>).forEach { items.add(TrashEntry(it.id, "DOCUMENT", it.title, it.fileName, it.deletedAt ?: 0L)) }
                    @Suppress("UNCHECKED_CAST")
                    (arr[5] as List<TaskEntity>).forEach { items.add(TrashEntry(it.id, "TÂCHE", it.title, it.status, it.deletedAt ?: 0L)) }
                    @Suppress("UNCHECKED_CAST")
                    (arr[6] as List<AppointmentEntity>).forEach { items.add(TrashEntry(it.id, "RENDEZ-VOUS", it.title, it.location, it.deletedAt ?: 0L)) }
                    @Suppress("UNCHECKED_CAST")
                    (arr[7] as List<StockItemEntity>).forEach { items.add(TrashEntry(it.id, "STOCK", it.name, "${it.quantity} ${it.unit}", it.deletedAt ?: 0L)) }
                    @Suppress("UNCHECKED_CAST")
                    (arr[8] as List<InvoiceEntity>).forEach { items.add(TrashEntry(it.id, "FACTURE", it.invoiceNumber, it.customerName, it.deletedAt ?: 0L)) }
                    items.sortedByDescending { it.deletedAt }
                }
            }.collect { trash -> _baseState.update { it.copy(trash = trash) } }
        }
    }

    private var reminderStatesCache: Map<String, ReminderStateEntity> = emptyMap()

    private fun recomputeReminders() {
        val s = _baseState.value
        val now = System.currentTimeMillis()
        val list = mutableListOf<DerivedReminder>()

        fun addIfSoon(id: String, title: String, subtitle: String, category: String, dueAt: Long?, urgentDays: Long = 7L, warnDays: Long = 30L) {
            val days = Formatters.daysUntil(dueAt) ?: return
            if (days > warnDays) return
            val state = reminderStatesCache[id]
            val snoozed = state?.snoozedUntilAt != null && state.snoozedUntilAt > now
            val sev = when {
                days <= urgentDays -> "URGENT"
                else -> "ATTENTION"
            }
            list.add(DerivedReminder(id, title, subtitle, category, dueAt, sev, state?.isRead == true, snoozed))
        }

        s.contracts.forEach { addIfSoon("contract:${it.id}", "Contrat : ${it.title}", it.partyName, "CONTRAT", it.endDateAt) }
        s.vehicles.forEach {
            addIfSoon("veh_ins:${it.id}", "Assurance : ${it.brand} ${it.model}", it.registrationNumber, "VÉHICULE", it.insuranceExpiryAt)
            addIfSoon("veh_ct:${it.id}", "Contrôle technique : ${it.brand} ${it.model}", it.registrationNumber, "VÉHICULE", it.inspectionExpiryAt)
            addIfSoon("veh_mnt:${it.id}", "Maintenance : ${it.brand} ${it.model}", it.registrationNumber, "VÉHICULE", it.nextMaintenanceAt)
        }
        s.equipment.forEach { addIfSoon("eq_mnt:${it.id}", "Révision : ${it.name}", it.location, "ÉQUIPEMENT", it.nextMaintenanceAt) }
        s.employees.forEach { addIfSoon("emp_doc:${it.id}", "Document employé : ${it.fullName}", it.jobTitle, "EMPLOYÉ", it.documentExpiryAt) }
        s.tasks.filter { it.status != "TERMINÉE" }.forEach {
            addIfSoon("task:${it.id}", "Tâche : ${it.title}", "Assignée à ${it.assigneeName.ifBlank { "non assigné" }}", "TÂCHE", it.dueDateAt, urgentDays = 2, warnDays = 10)
        }
        s.stockItems.filter { it.quantity <= it.minThreshold }.forEach {
            val id = "stock:${it.id}"
            val state = reminderStatesCache[id]
            val snoozed = state?.snoozedUntilAt != null && state.snoozedUntilAt > now
            list.add(
                DerivedReminder(
                    id = id,
                    title = "Stock bas : ${it.name}",
                    subtitle = "${it.quantity} ${it.unit} restant(s) (seuil ${it.minThreshold})",
                    category = "STOCK",
                    dueAt = null,
                    severity = if (it.quantity <= 0) "URGENT" else "ATTENTION",
                    isRead = state?.isRead == true,
                    isSnoozed = snoozed
                )
            )
        }
        val sorted = list.sortedWith(
            compareBy<DerivedReminder> { it.isSnoozed }
                .thenBy { it.isRead }
                .thenBy { if (it.severity == "URGENT") 0 else 1 }
                .thenBy { it.dueAt ?: 0L }
        )
        _baseState.update { it.copy(reminders = sorted) }
        // Planification locale des alertes (son, sévérité, rappel J-X, dépassement).
        try {
            ReminderAlarmScheduler.syncSchedule(getApplication(), sorted)
        } catch (_: Exception) {
        }
    }

    // Navigation & backstack
    fun navigateTo(route: AppRoute, pushHistory: Boolean = true) {
        val current = _baseState.value.currentRoute
        if (current == route) return
        val topTabs = setOf(AppRoute.DASHBOARD, AppRoute.MODULES, AppRoute.OPERATIONS, AppRoute.SETTINGS_SYNC)
        val newHistory = if (!pushHistory || route in topTabs) emptyList() else _baseState.value.routeHistory + current
        _baseState.update { it.copy(currentRoute = route, routeHistory = newHistory) }
    }

    fun navigateBack(): Boolean {
        val hist = _baseState.value.routeHistory
        return if (hist.isNotEmpty()) {
            val prev = hist.last()
            _baseState.update { it.copy(currentRoute = prev, routeHistory = hist.dropLast(1)) }
            true
        } else if (_baseState.value.currentRoute != AppRoute.DASHBOARD) {
            _baseState.update { it.copy(currentRoute = AppRoute.DASHBOARD) }
            true
        } else false
    }

    fun clearFeedback() = _baseState.update { it.copy(feedbackMessage = null) }
    fun clearAuthError() = _baseState.update { it.copy(authError = null) }
    private fun notify(msg: String) = _baseState.update { it.copy(feedbackMessage = msg) }

    fun toggleDarkTheme(dark: Boolean) {
        setThemeMode(if (dark) AppThemeMode.DARK else AppThemeMode.LIGHT)
    }

    fun setThemeMode(mode: AppThemeMode) {
        prefs.edit()
            .putString("theme_mode", mode.storageKey)
            .putBoolean("dark_theme", mode == AppThemeMode.DARK)
            .apply()
        _baseState.update { it.copy(themeMode = mode, darkTheme = mode == AppThemeMode.DARK) }
    }

    fun setViewMode(moduleKey: String, viewKey: String) {
        prefs.edit().putString("view_$moduleKey", viewKey).apply()
        _baseState.update { it.copy(viewModes = it.viewModes + (moduleKey to viewKey)) }
    }

    fun getViewMode(moduleKey: String, default: String = "cards"): String {
        return _baseState.value.viewModes[moduleKey] ?: default
    }

    // Auth
    fun registerWorkspace(
        companyName: String,
        sector: String,
        ownerName: String,
        email: String,
        password: String,
        currency: String
    ) {
        viewModelScope.launch {
            _baseState.update { it.copy(authLoading = true, authError = null) }
            val result = repo.registerOwnerWorkspaceOnline(companyName, sector, ownerName, email, password, currency)
            result.onSuccess { (user, company) ->
                _baseState.update {
                    it.copy(
                        authLoading = false,
                        hasLocalAccounts = true,
                        currentUser = user,
                        currentCompany = company,
                        currentRoute = AppRoute.DASHBOARD,
                        routeHistory = emptyList(),
                        feedbackMessage = "Espace « ${company.name} » créé."
                    )
                }
                _sessionCompanyId.value = company.id
                launchCloudConnect(email, null, false)
            }.onFailure { err ->
                _baseState.update { it.copy(authLoading = false, authError = err.message ?: "Erreur lors de la création.") }
            }
        }
    }

    fun login(email: String, password: String) {
        viewModelScope.launch {
            _baseState.update { it.copy(authLoading = true, authError = null) }
            when (val outcome = repo.loginOrPair(email, password)) {
                is LoginOutcome.Authenticated -> {
                    val (user, company) = outcome
                    _baseState.update {
                        it.copy(
                            authLoading = false,
                            pairingRequiredEmail = null,
                            pairingMessage = null,
                            pairingPendingApproval = false,
                            currentUser = user,
                            currentCompany = company,
                            currentRoute = AppRoute.DASHBOARD,
                            routeHistory = emptyList(),
                            feedbackMessage = "Bienvenue, ${user.fullName}."
                        )
                    }
                    _sessionCompanyId.value = company.id
                    launchCloudConnect(email, null, false)
                }
                is LoginOutcome.PairingRequired -> {
                    _baseState.update {
                        it.copy(
                            authLoading = false,
                            authError = null,
                            pairingRequiredEmail = outcome.email,
                            pairingMessage = outcome.message,
                            pairingPendingApproval = false
                        )
                    }
                }
                is LoginOutcome.Failed -> {
                    _baseState.update { it.copy(authLoading = false, authError = outcome.message) }
                }
            }
        }
    }

    /** Étape 2 : valide le jeton d'appairage via le serveur et crée le mapping local seulement alors. */
    fun completePairingForLogin(token: String) {
        if (token.trim().length < 16) {
            _baseState.update { it.copy(authError = "Jeton d'appairage invalide.") }
            return
        }
        viewModelScope.launch {
            _baseState.update { it.copy(authLoading = true, authError = null) }
            repo.completePairingAfterLogin(token)
                .onSuccess { completion ->
                    when (completion) {
                        is PairingCompletion.Approved -> {
                            val (user, company) = completion
                            _baseState.update {
                                it.copy(
                                    authLoading = false,
                                    pairingRequiredEmail = null,
                                    pairingMessage = null,
                                    pairingPendingApproval = false,
                                    authError = null,
                                    currentUser = user,
                                    currentCompany = company,
                                    currentRoute = AppRoute.DASHBOARD,
                                    routeHistory = emptyList(),
                                    feedbackMessage = "Bienvenue, ${user.fullName}."
                                )
                            }
                            _sessionCompanyId.value = company.id
                            launchCloudConnect(user.email, null, false)
                        }
                        is PairingCompletion.PendingApproval -> {
                            _baseState.update {
                                it.copy(
                                    authLoading = false,
                                    pairingPendingApproval = true,
                                    pairingMessage = completion.message,
                                    authError = null
                                )
                            }
                        }
                    }
                }
                .onFailure { err ->
                    _baseState.update { it.copy(authLoading = false, authError = err.message ?: "Appairage refusé par le serveur.") }
                }
        }
    }

    fun cancelPairing() {
        repo.clearPendingPairing()
        _baseState.update {
            it.copy(
                pairingRequiredEmail = null,
                pairingMessage = null,
                pairingPendingApproval = false,
                authError = null
            )
        }
    }

    fun logout() {
        repo.logout()
        repo.cloud.forgetSession()
        ReminderAlarmScheduler.syncSchedule(getApplication(), emptyList())
        _sessionCompanyId.value = null
        _baseState.update {
            MainUiState(
                isBooting = false,
                hasLocalAccounts = true,
                darkTheme = it.darkTheme,
                themeMode = it.themeMode,
                viewModes = it.viewModes
            )
        }
    }

    private fun actorName(): String = _baseState.value.currentUser?.fullName ?: "Système"
    private fun companyId(): String? = _baseState.value.currentCompany?.id

    private fun requireWritePermission(): Boolean {
        val role = _baseState.value.currentUser?.role ?: "LECTEUR"
        return if (!SecurityManager.RolePermissions.canWriteBusinessRecords(role)) {
            notify("Permission refusée : compte en lecture seule.")
            false
        } else true
    }

    // CRUD
    fun saveEmployee(entity: EmployeeEntity, isNew: Boolean) = viewModelScope.launch {
        if (!requireWritePermission()) return@launch
        repo.saveEmployee(entity, actorName(), isNew)
        notify(if (isNew) "Employé ajouté." else "Employé mis à jour.")
    }

    fun saveVehicle(entity: VehicleEntity, isNew: Boolean) = viewModelScope.launch {
        if (!requireWritePermission()) return@launch
        repo.saveVehicle(entity, actorName(), isNew)
        notify(if (isNew) "Véhicule enregistré." else "Véhicule mis à jour.")
    }

    fun saveEquipment(entity: EquipmentEntity, isNew: Boolean) = viewModelScope.launch {
        if (!requireWritePermission()) return@launch
        repo.saveEquipment(entity, actorName(), isNew)
        notify(if (isNew) "Équipement ajouté." else "Équipement mis à jour.")
    }

    fun saveContract(entity: ContractEntity, isNew: Boolean) = viewModelScope.launch {
        if (!requireWritePermission()) return@launch
        repo.saveContract(entity, actorName(), isNew)
        notify(if (isNew) "Contrat créé." else "Contrat mis à jour.")
    }

    fun importDocument(title: String, category: String, linkedType: String, linkedName: String, uri: Uri) =
        viewModelScope.launch {
            if (!requireWritePermission()) return@launch
            val cid = companyId() ?: return@launch
            repo.importDocumentFromUri(cid, actorName(), title, category, linkedType, linkedName, uri)
                .onSuccess { notify("Document importé et vérifié (${it.fileType}).") }
                .onFailure { notify(it.message ?: "Échec de l'import.") }
        }

    fun verifyDocumentIntegrity(doc: DocAttachmentEntity) = viewModelScope.launch {
        repo.verifyDocumentIntegrity(doc)
            .onSuccess { ok ->
                notify(if (ok) "Intégrité SHA-256 confirmée pour « ${doc.title} »." else "ALERTE : fichier altéré !")
            }
            .onFailure { notify(it.message ?: "Vérification impossible.") }
    }

    fun saveTask(entity: TaskEntity, isNew: Boolean) = viewModelScope.launch {
        if (!requireWritePermission()) return@launch
        repo.saveTask(entity, actorName(), isNew)
        notify(if (isNew) "Tâche ajoutée." else "Tâche mise à jour.")
    }

    fun saveAppointment(entity: AppointmentEntity, isNew: Boolean) = viewModelScope.launch {
        if (!requireWritePermission()) return@launch
        repo.saveAppointment(entity, actorName(), isNew)
        notify(if (isNew) "Rendez-vous planifié." else "Rendez-vous mis à jour.")
    }

    fun saveStockItem(entity: StockItemEntity, isNew: Boolean) = viewModelScope.launch {
        if (!requireWritePermission()) return@launch
        repo.saveStockItem(entity, actorName(), isNew)
        notify(if (isNew) "Article ajouté au stock." else "Article mis à jour.")
    }

    fun recordStockMovement(itemId: String, type: String, qty: Double, reason: String) = viewModelScope.launch {
        if (!requireWritePermission()) return@launch
        val cid = companyId() ?: return@launch
        repo.recordStockMovement(cid, actorName(), itemId, type, qty, reason)
            .onSuccess { notify("Mouvement $type enregistré (nouveau stock : ${it.quantity} ${it.unit}).") }
            .onFailure { notify(it.message ?: "Mouvement refusé.") }
    }

    fun createOrUpdateInvoice(
        existing: InvoiceEntity?,
        customerName: String,
        itemsSummary: String,
        subtotalHt: Double,
        discountPercent: Double,
        vatRate: Double,
        status: String,
        dueDateAt: Long?
    ) = viewModelScope.launch {
        if (!requireWritePermission()) return@launch
        val company = _baseState.value.currentCompany ?: return@launch
        val num = existing?.invoiceNumber ?: repo.nextInvoiceNumber(company.id)
        val totals = Formatters.calculateInvoiceTotals(
            listOf(java.math.BigDecimal.ONE to java.math.BigDecimal.valueOf(subtotalHt)),
            java.math.BigDecimal.valueOf(discountPercent),
            java.math.BigDecimal.valueOf(vatRate)
        )
        val entity = InvoiceEntity(
            id = existing?.id ?: Formatters.newUuid(),
            companyId = company.id,
            invoiceNumber = num,
            customerName = customerName.trim(),
            itemsSummary = itemsSummary.trim(),
            subtotalHt = totals.taxableHt.toDouble(),
            discountPercent = discountPercent,
            vatRatePercent = vatRate,
            vatAmount = totals.vatAmount.toDouble(),
            totalTtc = totals.totalTtc.toDouble(),
            currency = company.currency,
            status = status,
            issueDateAt = existing?.issueDateAt ?: System.currentTimeMillis(),
            dueDateAt = dueDateAt,
            paidAt = if (status == "PAYÉE") (existing?.paidAt ?: System.currentTimeMillis()) else null,
            version = existing?.version ?: 1
        )
        repo.saveInvoice(entity, actorName(), existing == null)
        notify(if (existing == null) "Facture $num créée." else "Facture $num mise à jour.")
    }

    fun exportInvoicePdf(invoice: InvoiceEntity) = viewModelScope.launch {
        val company = _baseState.value.currentCompany ?: return@launch
        repo.exportInvoicePdf(invoice, company)
            .onSuccess { notify("PDF généré : ${it.name}") }
            .onFailure { notify("Erreur PDF : ${it.message}") }
    }

    fun moveToTrash(entityType: String, entityId: String, label: String) = viewModelScope.launch {
        if (!requireWritePermission()) return@launch
        val cid = companyId() ?: return@launch
        repo.moveToTrash(cid, actorName(), entityType, entityId, label)
        notify("Déplacé vers la corbeille.")
    }

    fun restoreFromTrash(entry: TrashEntry) = viewModelScope.launch {
        if (!requireWritePermission()) return@launch
        val cid = companyId() ?: return@launch
        repo.restoreFromTrash(cid, actorName(), entry.entityType, entry.id, entry.title)
        notify("« ${entry.title} » restauré.")
    }

    fun permanentlyDelete(entry: TrashEntry) = viewModelScope.launch {
        val role = _baseState.value.currentUser?.role ?: "LECTEUR"
        if (!SecurityManager.RolePermissions.canPermanentlyDelete(role)) {
            notify("Permission refusée : rôle administrateur requis.")
            return@launch
        }
        val cid = companyId() ?: return@launch
        repo.permanentlyDelete(cid, actorName(), entry.entityType, entry.id, entry.title)
        notify("Suppression définitive effectuée.")
    }

    fun markReminderRead(id: String) = viewModelScope.launch {
        val cid = companyId() ?: return@launch
        repo.markReminderRead(cid, id, true)
    }

    fun snoozeReminder(id: String) = viewModelScope.launch {
        val cid = companyId() ?: return@launch
        repo.snoozeReminder(cid, id, 24)
        notify("Rappel reporté de 24 h.")
    }

    fun sendLocalNotificationTest(reminder: DerivedReminder) {
        val ok = LocalNotificationHelper.showReminder(
            getApplication(),
            reminder.id.hashCode(),
            reminder.title,
            reminder.subtitle
        )
        notify(if (ok) "Notification locale envoyée." else "Autorisez les notifications dans les réglages Android.")
    }

    fun updateCompanyPreferences(currency: String, defaultVat: Double) = viewModelScope.launch {
        val role = _baseState.value.currentUser?.role ?: "LECTEUR"
        if (!SecurityManager.RolePermissions.canEditServerSettings(role)) {
            notify("Permission refusée : rôle administrateur requis.")
            return@launch
        }
        val company = _baseState.value.currentCompany ?: return@launch
        val updated = company.copy(currency = currency, defaultVatRate = defaultVat)
        repo.updateCompanySettings(updated, actorName())
        _baseState.update { it.copy(currentCompany = updated, feedbackMessage = "Paramètres enregistrés.") }
    }

    /** Connexion cloud automatique et silencieuse (aucune URL, clé ou port demandé à l'utilisateur). */
    private fun launchCloudConnect(email: String, password: String?, allowSignUp: Boolean) {
        viewModelScope.launch { connectCloudNow(email, password, allowSignUp) }
    }

    private suspend fun connectCloudNow(email: String, password: String?, allowSignUp: Boolean) {
        val company = _baseState.value.currentCompany ?: return
        val user = _baseState.value.currentUser ?: return
        if (email.isBlank()) {
            _baseState.update { it.copy(syncStatusMessage = "Mode hors ligne. Vos données restent disponibles localement.") }
            return
        }
        _baseState.update { it.copy(isTestingServer = true, serverError = null, syncStatusMessage = "Synchronisation en cours…") }
        val outcome = repo.cloud.connect(company, user, password, allowSignUp)
        if (_baseState.value.currentUser?.id != user.id) return
        if (!outcome.connected) {
            _baseState.update {
                it.copy(
                    isTestingServer = false,
                    isServerConnected = false,
                    serverError = if (outcome.pendingApproval) outcome.message else null,
                    syncStatusMessage = outcome.message,
                    feedbackMessage = outcome.message
                )
            }
            return
        }
        val updated = company.copy(workspaceMode = "CENTRAL_LINKED")
        if (company.workspaceMode != updated.workspaceMode) {
            repo.updateCompanySettings(updated, actorName(), "Association espace cloud")
            _baseState.update { it.copy(currentCompany = updated) }
        }
        _baseState.update { it.copy(isTestingServer = false, isServerConnected = true, serverError = null) }
        syncCloudNowInternal()
    }

    /** Synchronisation manuelle demandée par l'utilisateur (bouton « Synchroniser maintenant »). */
    fun syncWithRemoteServer() = viewModelScope.launch {
        val state = _baseState.value
        val company = state.currentCompany ?: return@launch
        val user = state.currentUser ?: return@launch
        if (state.isSyncing || state.isTestingServer) return@launch
        if (repo.cloud.getLink(company.id) == null) {
            if (!repo.cloud.hasStoredSession()) {
                _baseState.update {
                    it.copy(
                        isServerConnected = false,
                        syncStatusMessage = "Connexion cloud requise : déconnectez-vous puis reconnectez-vous."
                    )
                }
                return@launch
            }
            connectCloudNow(user.email, null, false)
            return@launch
        }
        syncCloudNowInternal()
    }

    private suspend fun syncCloudNowInternal() {
        val company = _baseState.value.currentCompany ?: return
        _baseState.update { it.copy(isSyncing = true, serverError = null, syncStatusMessage = "Synchronisation en cours…") }
        val res = repo.cloud.sync(company.id)
        if (res.syncedAt != null) prefs.edit().putLong("last_sync_at", res.syncedAt).apply()
        _baseState.update {
            it.copy(
                isSyncing = false,
                isServerConnected = res.success,
                lastSyncAt = res.syncedAt ?: it.lastSyncAt,
                serverError = if (res.success) null else "Connexion perdue. Mode hors ligne actif. Vos modifications restent en attente.",
                syncStatusMessage = res.message,
                feedbackMessage = if (res.success) "Synchronisation terminée." else null
            )
        }
        if (res.success) recomputeReminders()
    }

    /**
     * Appairage serveur : le jeton créé par un administrateur (Windows) est validé
     * atomiquement par claim_pairing_token (expiration, usage unique, société, approbation).
     */
    fun claimPairingToken(token: String) = viewModelScope.launch {
        val cid = companyId() ?: return@launch
        val company = _baseState.value.currentCompany ?: return@launch
        if (token.trim().length < 16) {
            notify("Jeton d'appairage invalide.")
            return@launch
        }
        if (!repo.cloud.hasStoredSession()) {
            notify("Connectez-vous avec votre compte serveur (en ligne) avant d'appairer cet appareil.")
            return@launch
        }
        repo.claimPairingToken(cid, token)
            .onSuccess { msg ->
                val updated = company.copy(workspaceMode = "CENTRAL_LINKED")
                _baseState.update { it.copy(currentCompany = updated, feedbackMessage = msg) }
                syncWithRemoteServer()
            }
            .onFailure { err ->
                notify(err.message ?: "Appairage refusé par le serveur.")
            }
    }

    fun toggleDeviceApproval(deviceId: String, approve: Boolean) = viewModelScope.launch {
        val role = _baseState.value.currentUser?.role ?: "LECTEUR"
        if (!SecurityManager.RolePermissions.canManageDevices(role)) {
            notify("Permission refusée : rôle administrateur requis.")
            return@launch
        }
        val cid = companyId() ?: return@launch
        repo.revokeOrApproveDevice(cid, actorName(), deviceId, approve)
        notify(if (approve) "Appareil approuvé." else "Appareil révoqué.")
    }

    fun resolveConflict(conflict: SyncConflictEntity, choice: String) = viewModelScope.launch {
        val cid = companyId() ?: return@launch
        try {
            repo.resolveConflict(cid, actorName(), conflict, choice)
            notify("Conflit résolu : $choice.")
            syncWithRemoteServer()
        } catch (e: Exception) {
            notify("Résolution non terminée : ${e.message ?: "conflit conservé"}.")
        }
    }

    fun createBackup(password: String) = viewModelScope.launch {
        val cid = companyId() ?: return@launch
        repo.createPortableBackup(cid, actorName(), password.toCharArray())
            .onSuccess { notify("Sauvegarde portable créée (${it.recordCount} élém., AES-256-GCM + SHA-256).") }
            .onFailure { notify("Erreur de sauvegarde : ${it.message}") }
    }

    fun verifyBackup(record: BackupRecordEntity) = viewModelScope.launch {
        val check = repo.checkBackupFileIntegrity(record)
        notify(check.note)
    }

    fun exportBackupToUri(record: BackupRecordEntity, destUri: Uri) = viewModelScope.launch {
        repo.exportBackupToUri(record, destUri)
            .onSuccess { bytes -> notify("Sauvegarde exportée (${Formatters.formatFileSize(bytes)}).") }
            .onFailure { notify("Erreur export : ${it.message}") }
    }

    fun importBackupFromUri(srcUri: Uri) = viewModelScope.launch {
        val cid = companyId() ?: return@launch
        repo.importBackupFileFromUri(cid, actorName(), srcUri)
            .onSuccess { notify("Archive importée (${it.fileName}). Saisissez le mot de passe pour vérifier/restaurer.") }
            .onFailure { notify("Erreur import : ${it.message}") }
    }

    fun previewBackup(record: BackupRecordEntity, password: String) = viewModelScope.launch {
        repo.previewPortableBackup(record, password.toCharArray())
            .onSuccess { preview -> _baseState.update { it.copy(backupPreview = preview) } }
            .onFailure { notify(it.message ?: "Impossible de déchiffrer la sauvegarde.") }
    }

    fun dismissBackupPreview() = _baseState.update { it.copy(backupPreview = null) }

    fun restoreBackup(record: BackupRecordEntity, password: String) = viewModelScope.launch {
        val role = _baseState.value.currentUser?.role ?: "LECTEUR"
        if (!SecurityManager.RolePermissions.canRestoreBackup(role)) {
            notify("Permission refusée : rôle administrateur requis.")
            return@launch
        }
        repo.restorePortableBackup(record, password.toCharArray(), actorName())
            .onSuccess { count ->
                _baseState.update { it.copy(backupPreview = null) }
                notify("Restauration atomique terminée : $count enregistrement(s) restaurés.")
            }
            .onFailure { notify(it.message ?: "Échec de la restauration.") }
    }

    fun refreshDiagnostics() = viewModelScope.launch {
        val cid = companyId() ?: return@launch
        val raw = repo.getDatabaseDiagnostics(cid)
        _baseState.update { it.copy(diagnostics = raw) }
    }

    fun exportCsv() = viewModelScope.launch {
        val cid = companyId() ?: return@launch
        repo.exportSummaryCsv(cid)
            .onSuccess { notify("Export CSV enregistré : ${it.name}") }
            .onFailure { notify("Erreur export CSV : ${it.message}") }
    }

    fun globalSearch(query: String): List<SearchResultItem> {
        val q = query.trim().lowercase()
        val s = _baseState.value
        val results = mutableListOf<SearchResultItem>()
        if (q.isEmpty()) return results

        s.employees.filter { it.fullName.lowercase().contains(q) || it.jobTitle.lowercase().contains(q) || it.department.lowercase().contains(q) }
            .forEach { results.add(SearchResultItem(it.id, "Employés", it.fullName, "${it.jobTitle} • ${it.department}", AppRoute.EMPLOYEES)) }
        s.vehicles.filter { it.brand.lowercase().contains(q) || it.model.lowercase().contains(q) || it.registrationNumber.lowercase().contains(q) }
            .forEach { results.add(SearchResultItem(it.id, "Flotte", "${it.brand} ${it.model}", it.registrationNumber, AppRoute.FLEET_EQUIPMENT)) }
        s.equipment.filter { it.name.lowercase().contains(q) || it.serialNumber.lowercase().contains(q) || it.category.lowercase().contains(q) }
            .forEach { results.add(SearchResultItem(it.id, "Équipements", it.name, "${it.category} • ${it.serialNumber}", AppRoute.FLEET_EQUIPMENT)) }
        s.contracts.filter { it.title.lowercase().contains(q) || it.partyName.lowercase().contains(q) }
            .forEach { results.add(SearchResultItem(it.id, "Contrats", it.title, "${it.contractType} • ${it.partyName}", AppRoute.CONTRACTS_DOCS)) }
        s.documents.filter { it.title.lowercase().contains(q) || it.fileName.lowercase().contains(q) }
            .forEach { results.add(SearchResultItem(it.id, "Documents", it.title, "${it.fileType} • ${it.category}", AppRoute.CONTRACTS_DOCS)) }
        s.tasks.filter { it.title.lowercase().contains(q) || it.assigneeName.lowercase().contains(q) }
            .forEach { results.add(SearchResultItem(it.id, "Tâches", it.title, "${it.priority} • ${it.status}", AppRoute.OPERATIONS)) }
        s.stockItems.filter { it.name.lowercase().contains(q) || it.sku.lowercase().contains(q) }
            .forEach { results.add(SearchResultItem(it.id, "Stock", it.name, "${it.quantity} ${it.unit} • ${it.location}", AppRoute.INVENTORY)) }
        s.invoices.filter { it.invoiceNumber.lowercase().contains(q) || it.customerName.lowercase().contains(q) }
            .forEach { results.add(SearchResultItem(it.id, "Factures", it.invoiceNumber, "${it.customerName} • ${Formatters.formatCurrency(it.totalTtc, it.currency)}", AppRoute.INVOICES)) }
        return results
    }
}
