package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ContractsDocumentsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.EmployeesScreen
import com.example.ui.screens.FleetEquipmentScreen
import com.example.ui.screens.InventoryScreen
import com.example.ui.screens.InvoicesScreen
import com.example.ui.screens.ModulesHubScreen
import com.example.ui.screens.OperationsScreen
import com.example.ui.screens.RemindersNotificationsScreen
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SettingsSyncScreen
import com.example.ui.screens.TrashScreen
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.CompanyGuardTheme
import com.example.viewmodel.AppRoute
import com.example.viewmodel.MainUiState
import com.example.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: MainViewModel = viewModel()
            val state by vm.uiState.collectAsStateWithLifecycle()
            val useDark = when (state.themeMode) {
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
                AppThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            CompanyGuardTheme(darkTheme = useDark) {
                CompanyGuardRoot(state = state, vm = vm)
            }
        }
    }
}

private data class NavDestination(
    val route: AppRoute,
    val label: String,
    val activeIcon: ImageVector,
    val inactiveIcon: ImageVector,
    val tag: String
)

private val primaryDestinations = listOf(
    NavDestination(AppRoute.DASHBOARD, "Tableau", Icons.Filled.Dashboard, Icons.Outlined.Dashboard, "nav_dashboard"),
    NavDestination(AppRoute.MODULES, "Modules", Icons.Filled.Apps, Icons.Outlined.Apps, "nav_modules"),
    NavDestination(AppRoute.OPERATIONS, "Tâches", Icons.Filled.TaskAlt, Icons.Outlined.TaskAlt, "nav_operations"),
    NavDestination(AppRoute.SETTINGS_SYNC, "Réglages", Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
)

@Composable
private fun CompanyGuardRoot(state: MainUiState, vm: MainViewModel) {
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(state.currentUser?.id) {
        if (state.currentUser != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(state.feedbackMessage) {
        val msg = state.feedbackMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            vm.clearFeedback()
        }
    }

    when {
        state.isBooting -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.safeDrawing),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Image(
                        painter = painterResource(R.drawable.company_guard_icon_1797812964034),
                        contentDescription = stringResource(R.string.cd_app_logo),
                        modifier = Modifier.size(72.dp).clip(RoundedCornerShape(18.dp))
                    )
                    Text("COMPANY GUARD", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
                    Spacer(modifier = Modifier.height(4.dp))
                    CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                }
            }
        }

        state.currentUser == null || state.currentCompany == null -> {
            AuthScreen(
                hasLocalAccounts = state.hasLocalAccounts,
                isLoading = state.authLoading,
                errorMessage = state.authError,
                onClearError = vm::clearAuthError,
                onLogin = vm::login,
                onRegister = vm::registerWorkspace
            )
        }

        else -> {
            val company = state.currentCompany
            val showTopLevelNav = state.currentRoute in primaryDestinations.map { it.route }

            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useRail = maxWidth >= 720.dp

                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    contentWindowInsets = WindowInsets.statusBars,
                    bottomBar = {
                        if (!useRail && showTopLevelNav) {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                windowInsets = WindowInsets.navigationBars
                            ) {
                                primaryDestinations.forEach { dest ->
                                    val selected = state.currentRoute == dest.route
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { vm.navigateTo(dest.route, pushHistory = false) },
                                        icon = { Icon(if (selected) dest.activeIcon else dest.inactiveIcon, contentDescription = dest.label) },
                                        label = { Text(dest.label, maxLines = 1) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.primary,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                        ),
                                        modifier = Modifier.testTag(dest.tag)
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (useRail) {
                            NavigationRail(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxHeight().windowInsetsPadding(WindowInsets.navigationBars)
                            ) {
                                Spacer(modifier = Modifier.height(12.dp))
                                primaryDestinations.forEach { dest ->
                                    val selected = state.currentRoute == dest.route
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { vm.navigateTo(dest.route, pushHistory = false) },
                                        icon = { Icon(if (selected) dest.activeIcon else dest.inactiveIcon, contentDescription = dest.label) },
                                        label = { Text(dest.label) },
                                        modifier = Modifier.testTag("rail_${dest.tag}")
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .then(if (!showTopLevelNav) Modifier.windowInsetsPadding(WindowInsets.navigationBars) else Modifier),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            Box(modifier = Modifier.fillMaxSize().widthIn(max = 920.dp)) {
                                when (state.currentRoute) {
                                    AppRoute.DASHBOARD -> DashboardScreen(
                                        state = state,
                                        onNavigate = { vm.navigateTo(it) }
                                    )
                                    AppRoute.MODULES -> ModulesHubScreen(
                                        state = state,
                                        onNavigate = { vm.navigateTo(it) }
                                    )
                                    AppRoute.EMPLOYEES -> EmployeesScreen(
                                        companyId = company.id,
                                        currency = company.currency,
                                        employees = state.employees,
                                        tasks = state.tasks,
                                        documents = state.documents,
                                        preferredView = state.viewModes["employees"] ?: "cards",
                                        onChangeView = { vm.setViewMode("employees", it) },
                                        onBack = { vm.navigateBack() },
                                        onSave = vm::saveEmployee,
                                        onMoveToTrash = { vm.moveToTrash("EMPLOYÉ", it.id, it.fullName) }
                                    )
                                    AppRoute.FLEET_EQUIPMENT -> FleetEquipmentScreen(
                                        companyId = company.id,
                                        currency = company.currency,
                                        vehicles = state.vehicles,
                                        equipment = state.equipment,
                                        employees = state.employees,
                                        preferredVehicleView = state.viewModes["vehicles"] ?: "cards",
                                        preferredEquipView = state.viewModes["equipment"] ?: "cards",
                                        onChangeVehicleView = { vm.setViewMode("vehicles", it) },
                                        onChangeEquipView = { vm.setViewMode("equipment", it) },
                                        onBack = { vm.navigateBack() },
                                        onSaveVehicle = vm::saveVehicle,
                                        onDeleteVehicle = { vm.moveToTrash("VÉHICULE", it.id, "${it.brand} ${it.model}") },
                                        onSaveEquipment = vm::saveEquipment,
                                        onDeleteEquipment = { vm.moveToTrash("ÉQUIPEMENT", it.id, it.name) }
                                    )
                                    AppRoute.CONTRACTS_DOCS -> ContractsDocumentsScreen(
                                        companyId = company.id,
                                        currency = company.currency,
                                        contracts = state.contracts,
                                        documents = state.documents,
                                        employees = state.employees,
                                        preferredContractView = state.viewModes["contracts"] ?: "cards",
                                        preferredDocView = state.viewModes["documents"] ?: "list",
                                        onChangeContractView = { vm.setViewMode("contracts", it) },
                                        onChangeDocView = { vm.setViewMode("documents", it) },
                                        onBack = { vm.navigateBack() },
                                        onSaveContract = vm::saveContract,
                                        onDeleteContract = { vm.moveToTrash("CONTRAT", it.id, it.title) },
                                        onImportDocument = vm::importDocument,
                                        onVerifyDocument = vm::verifyDocumentIntegrity,
                                        onDeleteDocument = { vm.moveToTrash("DOCUMENT", it.id, it.title) }
                                    )
                                    AppRoute.OPERATIONS -> OperationsScreen(
                                        companyId = company.id,
                                        tasks = state.tasks,
                                        appointments = state.appointments,
                                        employees = state.employees,
                                        vehicles = state.vehicles,
                                        equipment = state.equipment,
                                        contracts = state.contracts,
                                        preferredTaskView = state.viewModes["tasks"] ?: "list",
                                        preferredApptView = state.viewModes["appointments"] ?: "timeline",
                                        onChangeTaskView = { vm.setViewMode("tasks", it) },
                                        onChangeApptView = { vm.setViewMode("appointments", it) },
                                        onSaveTask = vm::saveTask,
                                        onDeleteTask = { vm.moveToTrash("TÂCHE", it.id, it.title) },
                                        onSaveAppointment = vm::saveAppointment,
                                        onDeleteAppointment = { vm.moveToTrash("RENDEZ-VOUS", it.id, it.title) }
                                    )
                                    AppRoute.INVENTORY -> InventoryScreen(
                                        companyId = company.id,
                                        currency = company.currency,
                                        stockItems = state.stockItems,
                                        movements = state.stockMovements,
                                        preferredView = state.viewModes["inventory"] ?: "cards",
                                        onChangeView = { vm.setViewMode("inventory", it) },
                                        onBack = { vm.navigateBack() },
                                        onSaveItem = vm::saveStockItem,
                                        onRecordMovement = vm::recordStockMovement,
                                        onDeleteItem = { vm.moveToTrash("STOCK", it.id, it.name) }
                                    )
                                    AppRoute.INVOICES -> InvoicesScreen(
                                        currency = company.currency,
                                        defaultVatRate = company.defaultVatRate,
                                        invoices = state.invoices,
                                        contracts = state.contracts,
                                        onBack = { vm.navigateBack() },
                                        onSaveInvoice = vm::createOrUpdateInvoice,
                                        onExportPdf = vm::exportInvoicePdf,
                                        onDelete = { vm.moveToTrash("FACTURE", it.id, it.invoiceNumber) }
                                    )
                                    AppRoute.SEARCH -> SearchScreen(
                                        onBack = { vm.navigateBack() },
                                        onQuery = vm::globalSearch,
                                        onOpenRoute = { vm.navigateTo(it) }
                                    )
                                    AppRoute.REMINDERS -> RemindersNotificationsScreen(
                                        reminders = state.reminders,
                                        onBack = { vm.navigateBack() },
                                        onMarkRead = vm::markReminderRead,
                                        onSnooze = vm::snoozeReminder,
                                        onNotifyLocal = vm::sendLocalNotificationTest
                                    )
                                    AppRoute.TRASH -> TrashScreen(
                                        trash = state.trash,
                                        onBack = { vm.navigateBack() },
                                        onRestore = vm::restoreFromTrash,
                                        onPermanentDelete = vm::permanentlyDelete
                                    )
                                    AppRoute.SETTINGS_SYNC -> SettingsSyncScreen(
                                        state = state,
                                        onSelectThemeMode = vm::setThemeMode,
                                        onSaveCompanyPrefs = vm::updateCompanyPreferences,
                                        onTestServer = vm::testServerConnection,
                                        onConnectServer = vm::connectToServer,
                                        onDisconnectServer = vm::disconnectFromServer,
                                        onSyncNow = vm::syncWithRemoteServer,
                                        onGeneratePairing = vm::generatePairingSession,
                                        onRevokePairing = vm::revokePairingSession,
                                        onToggleDeviceApproval = vm::toggleDeviceApproval,
                                        onResolveConflict = vm::resolveConflict,
                                        onCreateBackup = vm::createBackup,
                                        onVerifyBackup = vm::verifyBackup,
                                        onExportBackup = vm::exportBackupToUri,
                                        onImportBackup = vm::importBackupFromUri,
                                        onPreviewBackup = vm::previewBackup,
                                        onDismissBackupPreview = vm::dismissBackupPreview,
                                        onRestoreBackup = vm::restoreBackup,
                                        onRefreshDiagnostics = vm::refreshDiagnostics,
                                        onExportCsv = vm::exportCsv,
                                        onLogout = vm::logout
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
