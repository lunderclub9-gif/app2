package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.local.BackupRecordEntity
import com.example.data.local.SyncConflictEntity
import com.example.security.SecurityManager
import com.example.ui.components.BadgeTone
import com.example.ui.components.GuardCard
import com.example.ui.components.InfoRow
import com.example.ui.components.ModuleTopHeader
import com.example.ui.components.StatusBadge
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.LocalSemanticColors
import com.example.util.Formatters
import com.example.viewmodel.MainUiState

@Composable
fun SettingsSyncScreen(
    state: MainUiState,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onSaveCompanyPrefs: (currency: String, vatRate: Double, serverUrl: String) -> Unit,
    onTestServer: (url: String, port: String) -> Unit,
    onConnectServer: (url: String, port: String, workspaceId: String, email: String, password: String) -> Unit,
    onDisconnectServer: () -> Unit,
    onSyncNow: () -> Unit,
    onGeneratePairing: () -> Unit,
    onRevokePairing: () -> Unit,
    onToggleDeviceApproval: (deviceId: String, approve: Boolean) -> Unit,
    onResolveConflict: (SyncConflictEntity, String) -> Unit,
    onCreateBackup: (password: String) -> Unit,
    onVerifyBackup: (BackupRecordEntity) -> Unit,
    onExportBackup: (BackupRecordEntity, Uri) -> Unit,
    onImportBackup: (Uri) -> Unit,
    onPreviewBackup: (BackupRecordEntity, password: String) -> Unit,
    onDismissBackupPreview: () -> Unit,
    onRestoreBackup: (BackupRecordEntity, password: String) -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onExportCsv: () -> Unit,
    onLogout: () -> Unit
) {
    val sem = LocalSemanticColors.current
    val company = state.currentCompany
    var currency by remember(company?.currency) { mutableStateOf(company?.currency ?: "DZD") }
    var vatText by remember(company?.defaultVatRate) { mutableStateOf((company?.defaultVatRate ?: 19.0).toString()) }
    var serverUrl by remember(company?.serverUrl) { mutableStateOf(company?.serverUrl ?: "") }
    var serverPort by remember(state.serverPort) { mutableStateOf(state.serverPort) }
    var workspaceId by remember(state.serverWorkspaceId) { mutableStateOf(state.serverWorkspaceId) }
    var serverEmail by remember(state.currentUser?.email) { mutableStateOf(state.currentUser?.email ?: "") }
    var serverPassword by remember { mutableStateOf("") }
    val pendingOutbox = state.outbox.count { it.status == "EN_ATTENTE" }
    val openConflicts = state.conflicts.filter { !it.resolved }

    // États des dialogues mot de passe portable (ne sont jamais persistés)
    var showCreateBackupDialog by remember { mutableStateOf(false) }
    var createPwd by remember { mutableStateOf("") }
    var createPwdConfirm by remember { mutableStateOf("") }
    var createPwdError by remember { mutableStateOf<String?>(null) }

    var pendingUnlockRecord by remember { mutableStateOf<BackupRecordEntity?>(null) }
    var unlockPwd by remember { mutableStateOf("") }
    var activeRestorePassword by remember { mutableStateOf("") }
    var pendingExportRecord by remember { mutableStateOf<BackupRecordEntity?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val rec = pendingExportRecord
        if (uri != null && rec != null) {
            onExportBackup(rec, uri)
        }
        pendingExportRecord = null
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onImportBackup(uri)
        }
    }

    LaunchedEffect(company?.id) {
        onRefreshDiagnostics()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ModuleTopHeader(
            title = "Paramètres & Sync",
            subtitle = "Sécurité, sauvegardes portables, appareils et serveur"
        )
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Apparence & Préférences
            item {
                GuardCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Default.DarkMode, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column {
                                Text("Apparence — Horizon Ardoise", style = MaterialTheme.typography.titleMedium)
                                Text("Appliquée immédiatement et mémorisée après redémarrage", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            AppThemeMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = state.themeMode == mode,
                                    onClick = { onSelectThemeMode(mode) },
                                    label = { Text(mode.label) },
                                    modifier = Modifier.testTag("theme_mode_${mode.storageKey.lowercase()}")
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Devise :", style = MaterialTheme.typography.labelLarge)
                            listOf("DZD", "EUR", "USD").forEach { code ->
                                FilterChip(selected = currency == code, onClick = { currency = code }, label = { Text(code) })
                            }
                        }
                        OutlinedTextField(
                            value = vatText,
                            onValueChange = { vatText = it },
                            label = { Text("Taux TVA par défaut (%)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = { onSaveCompanyPrefs(currency, vatText.replace(",", ".").toDoubleOrNull() ?: 19.0, serverUrl) },
                            modifier = Modifier.align(Alignment.End)
                        ) { Text("Enregistrer préférences") }
                    }
                }
            }

            // Connexion serveur privé (indépendant de l'application)
            item {
                GuardCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.CloudSync, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                                Text("Connexion serveur", style = MaterialTheme.typography.titleMedium)
                            }
                            StatusBadge(
                                text = if (state.isServerConnected) "CONNECTÉ" else "HORS LIGNE",
                                tone = if (state.isServerConnected) BadgeTone.SUCCESS else BadgeTone.NEUTRAL
                            )
                        }
                        Text(
                            "L'application fonctionne sans serveur. Saisissez manuellement l'URL HTTPS de votre serveur privé déployé séparément (aucune clé service_role côté client).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        InfoRow("Statut synchronisation", state.syncStatusMessage)
                        InfoRow("Dernière sync réussie", state.lastSyncAt?.let { Formatters.formatDateTime(it) } ?: "Jamais")
                        InfoRow("File d'attente Outbox", "$pendingOutbox opération(s) locale(s)")

                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            label = { Text("URL HTTPS du serveur") },
                            placeholder = { Text("https://votre-serveur-prive") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("server_url_input")
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = serverPort,
                                onValueChange = { serverPort = it.filter { ch -> ch.isDigit() } },
                                label = { Text("Port (optionnel)") },
                                singleLine = true,
                                modifier = Modifier.weight(0.4f)
                            )
                            OutlinedTextField(
                                value = workspaceId,
                                onValueChange = { workspaceId = it },
                                label = { Text("ID société / espace") },
                                singleLine = true,
                                modifier = Modifier.weight(0.6f)
                            )
                        }
                        if (!state.isServerConnected) {
                            OutlinedTextField(
                                value = serverEmail,
                                onValueChange = { serverEmail = it },
                                label = { Text("E-mail compte serveur") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = serverPassword,
                                onValueChange = { serverPassword = it },
                                label = { Text("Mot de passe serveur") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                enabled = !state.isTestingServer && !state.isSyncing,
                                onClick = { onTestServer(serverUrl, serverPort) },
                                modifier = Modifier.weight(1f)
                            ) {
                                if (state.isTestingServer) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                else Text("Tester")
                            }
                            if (!state.isServerConnected) {
                                Button(
                                    enabled = !state.isTestingServer,
                                    onClick = {
                                        val pwd = serverPassword
                                        serverPassword = ""
                                        onConnectServer(serverUrl, serverPort, workspaceId, serverEmail, pwd)
                                    },
                                    modifier = Modifier.weight(1f).testTag("connect_server_button")
                                ) { Text("Connecter") }
                            } else {
                                OutlinedButton(
                                    onClick = onDisconnectServer,
                                    modifier = Modifier.weight(1f).testTag("disconnect_server_button")
                                ) { Text("Déconnecter") }
                            }
                        }
                        if (state.isServerConnected) {
                            Button(
                                enabled = !state.isSyncing,
                                onClick = onSyncNow,
                                modifier = Modifier.fillMaxWidth().testTag("sync_now_button")
                            ) {
                                if (state.isSyncing) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                else Text("Synchroniser maintenant")
                            }
                        }
                        state.serverHealth?.let { h ->
                            Surface(
                                color = if (h.reachable) sem.successContainer else sem.warningContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = h.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (h.reachable) sem.success else sem.warning,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                        state.serverError?.let { err ->
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Résolution des conflits
            if (openConflicts.isNotEmpty()) {
                item {
                    Text("Conflits à résoudre (${openConflicts.size})", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.error)
                }
                items(openConflicts, key = { it.id }) { c ->
                    GuardCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                StatusBadge("CONFLIT", BadgeTone.ERROR)
                                Text(c.recordTitle, style = MaterialTheme.typography.titleMedium)
                            }
                            Text("Local : ${c.localSummary}", style = MaterialTheme.typography.bodySmall)
                            Text("Serveur : ${c.serverSummary}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onResolveConflict(c, "GARDER_LOCAL") }) { Text("Garder local") }
                                Button(onClick = { onResolveConflict(c, "GARDER_SERVEUR") }) { Text("Garder serveur") }
                            }
                        }
                    }
                }
            }

            // Appareils connectés & Appairage QR sécurisé
            item {
                GuardCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Devices, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Appareils & Appairage QR (optionnel)", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            "Jeton aléatoire local (24 octets, 5 min, usage unique, révocable). La validation atomique distante sera activée via RPC serveur claim_pairing_token.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        state.devices.forEach { d ->
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${d.deviceName}${if (d.isCurrentDevice) " (cet appareil)" else ""}", style = MaterialTheme.typography.titleSmall)
                                    Text("${d.platform} • Code ${d.pairingCode} • ${d.approvalStatus}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (!d.isCurrentDevice) {
                                    TextButton(onClick = { onToggleDeviceApproval(d.id, d.isRevoked) }) {
                                        Text(if (d.isRevoked) "Approuver" else "Révoquer")
                                    }
                                }
                            }
                        }
                        OutlinedButton(onClick = onGeneratePairing, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.QrCode2, contentDescription = null)
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Générer un jeton QR unique (5 min)")
                        }
                        state.pairingSession?.let { ps ->
                            val usable = ps.isUsable()
                            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text("Jeton unique (aucun secret admin) :", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        StatusBadge(
                                            text = when {
                                                ps.revoked -> "RÉVOQUÉ"
                                                ps.consumed -> "UTILISÉ"
                                                ps.isExpired() -> "EXPIRÉ"
                                                else -> "ACTIF"
                                            },
                                            tone = if (usable) BadgeTone.SUCCESS else BadgeTone.ERROR
                                        )
                                    }
                                    Text(ps.token, style = MaterialTheme.typography.labelSmall)
                                    Text("Condensat serveur SHA-256 : ${ps.tokenHashSha256().take(16)}…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text("Expire à : ${Formatters.formatDateTime(ps.expiresAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (usable) {
                                            TextButton(onClick = onRevokePairing) {
                                                Text("Révoquer", color = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Sauvegardes portables chiffrées, vérification & restauration sécurisée
            item {
                GuardCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Backup, contentDescription = null, tint = sem.success)
                            Text("Sauvegardes portables chiffrées (V3)", style = MaterialTheme.typography.titleMedium)
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "• Intégrité fichier (SHA-256) : détecte troncature et corruption accidentelle.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    "• Chiffrement & Authenticité (PBKDF2-HMAC-SHA256 210 000 itér. + AES-256-GCM + AAD) : indépendant du Keystore, restaurable après réinstallation ou sur Windows/Android avec votre mot de passe.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    createPwd = ""
                                    createPwdConfirm = ""
                                    createPwdError = null
                                    showCreateBackupDialog = true
                                },
                                modifier = Modifier.weight(1f).testTag("create_backup_button")
                            ) {
                                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Créer .cgbak")
                            }
                            OutlinedButton(
                                onClick = { importLauncher.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1f).testTag("import_backup_button")
                            ) {
                                Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Importer .cgbak")
                            }
                        }
                        OutlinedButton(onClick = onExportCsv, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("Exporter synthèse CSV")
                        }
                        state.backups.take(6).forEach { b ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(b.fileName, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                                        StatusBadge(
                                            text = if (b.formatVersion >= 3) "PORTABLE V3" else "LEGACY",
                                            tone = if (b.formatVersion >= 3) BadgeTone.SUCCESS else BadgeTone.WARNING
                                        )
                                    }
                                    Text(
                                        "${b.recordCount} élém. • ${Formatters.formatFileSize(b.sizeBytes)} • ${b.kdfInfo}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        "SHA-256 : ${b.sha256Checksum.take(20)}…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                        TextButton(onClick = { onVerifyBackup(b) }) {
                                            Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.size(3.dp))
                                            Text("SHA-256")
                                        }
                                        TextButton(onClick = {
                                            pendingExportRecord = b
                                            exportLauncher.launch(b.fileName)
                                        }) {
                                            Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.size(3.dp))
                                            Text("Exporter")
                                        }
                                        TextButton(onClick = {
                                            unlockPwd = ""
                                            pendingUnlockRecord = b
                                        }) {
                                            Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.size(3.dp))
                                            Text("Restaurer")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Diagnostics locaux & ressources
            item {
                GuardCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                                Text("Diagnostics locaux", style = MaterialTheme.typography.titleMedium)
                            }
                            TextButton(onClick = onRefreshDiagnostics) { Text("Actualiser") }
                        }
                        state.diagnostics?.let { d ->
                            InfoRow("Taille base SQLite", Formatters.formatFileSize(d.dbSizeBytes))
                            InfoRow("Android Keystore (session)", if (d.keystoreAvailable) "Disponible" else "Mode test JVM")
                            InfoRow("Mémoire JVM utilisée", "${d.jvmUsedMemoryMb} / ${d.jvmMaxMemoryMb} Mo")
                            InfoRow("Outbox en attente", "${d.pendingOutboxCount} opération(s)")
                            InfoRow("Conflits ouverts", "${d.openConflictsCount}")
                        }
                    }
                }
            }

            // Journal d'audit récent
            if (state.auditLogs.isNotEmpty()) {
                item {
                    GuardCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("Journal d'audit (${state.auditLogs.size})", style = MaterialTheme.typography.titleMedium)
                            }
                            state.auditLogs.take(6).forEach { log ->
                                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                    Text("${log.module} • ${log.action}", style = MaterialTheme.typography.labelLarge)
                                    Text("${log.targetLabel} — ${log.actorName} (${Formatters.formatDateTime(log.createdAt)})", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            // Déconnexion
            item {
                Spacer(modifier = Modifier.height(6.dp))
                Button(
                    onClick = onLogout,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("logout_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                    Spacer(modifier = Modifier.size(8.dp))
                    Text("Verrouiller / Se déconnecter", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    // Dialogue création sauvegarde portable chiffrée
    if (showCreateBackupDialog) {
        AlertDialog(
            onDismissRequest = { showCreateBackupDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Créer une sauvegarde portable chiffrée") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Choisissez un mot de passe fort (min. ${SecurityManager.BACKUP_MIN_PASSWORD_LEN} caractères). Conservez-le en lieu sûr : il est indispensable pour restaurer sur un autre appareil ou après réinstallation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = createPwd,
                        onValueChange = { createPwd = it; createPwdError = null },
                        label = { Text("Mot de passe de sauvegarde") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = createPwdConfirm,
                        onValueChange = { createPwdConfirm = it; createPwdError = null },
                        label = { Text("Confirmer le mot de passe") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    createPwdError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    when {
                        createPwd.length < SecurityManager.BACKUP_MIN_PASSWORD_LEN ->
                            createPwdError = "Minimum ${SecurityManager.BACKUP_MIN_PASSWORD_LEN} caractères requis."
                        createPwd != createPwdConfirm ->
                            createPwdError = "Les deux mots de passe ne correspondent pas."
                        else -> {
                            val chosen = createPwd
                            createPwd = ""
                            createPwdConfirm = ""
                            showCreateBackupDialog = false
                            onCreateBackup(chosen)
                        }
                    }
                }) { Text("Chiffrer & Sauvegarder") }
            },
            dismissButton = {
                TextButton(onClick = {
                    createPwd = ""
                    createPwdConfirm = ""
                    showCreateBackupDialog = false
                }) { Text("Annuler") }
            }
        )
    }

    // Dialogue saisie mot de passe pour prévisualiser / restaurer
    pendingUnlockRecord?.let { rec ->
        AlertDialog(
            onDismissRequest = { unlockPwd = ""; pendingUnlockRecord = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Déchiffrer la sauvegarde") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(rec.fileName, style = MaterialTheme.typography.labelMedium)
                    Text(
                        "Saisissez le mot de passe de cette archive pour vérifier l'authenticité AES-256-GCM et prévisualiser le contenu avant restauration.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = unlockPwd,
                        onValueChange = { unlockPwd = it },
                        label = { Text("Mot de passe") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    activeRestorePassword = unlockPwd
                    unlockPwd = ""
                    pendingUnlockRecord = null
                    onPreviewBackup(rec, activeRestorePassword)
                }) { Text("Vérifier & Prévisualiser") }
            },
            dismissButton = {
                TextButton(onClick = { unlockPwd = ""; pendingUnlockRecord = null }) { Text("Annuler") }
            }
        )
    }

    state.backupPreview?.let { preview ->
        AlertDialog(
            onDismissRequest = { activeRestorePassword = ""; onDismissBackupPreview() },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Prévisualisation de restauration") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusBadge(
                            text = if (preview.fileIntegrityValid) "SHA-256 OK" else "SHA-256 NOK",
                            tone = if (preview.fileIntegrityValid) BadgeTone.SUCCESS else BadgeTone.ERROR
                        )
                        StatusBadge(
                            text = if (preview.authenticityValid) "AES-GCM OK" else "AES-GCM NOK",
                            tone = if (preview.authenticityValid) BadgeTone.SUCCESS else BadgeTone.ERROR
                        )
                    }
                    Text(preview.encryptionSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(4.dp))
                    InfoRow("Entreprise", preview.companyName)
                    InfoRow("Employés", preview.employeesCount.toString())
                    InfoRow("Véhicules / Machines", "${preview.vehiclesCount} / ${preview.equipmentCount}")
                    InfoRow("Contrats", preview.contractsCount.toString())
                    InfoRow("Documents (pièces)", "${preview.documentsCount} (${preview.attachmentsIncludedCount} jointes)")
                    InfoRow("Tâches / RDV", "${preview.tasksCount} / ${preview.appointmentsCount}")
                    InfoRow("Stock / Mouvements", "${preview.stockCount} / ${preview.stockMovementsCount}")
                    InfoRow("Factures", preview.invoicesCount.toString())
                    InfoRow("Outbox / Rappels", "${preview.outboxCount} / ${preview.reminderStatesCount}")
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "La restauration prépare les pièces jointes, vérifie leurs empreintes SHA-256, puis applique les données dans une transaction SQLite atomique.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val pwd = activeRestorePassword
                    activeRestorePassword = ""
                    onRestoreBackup(preview.record, pwd)
                }) { Text("Confirmer la restauration") }
            },
            dismissButton = {
                TextButton(onClick = { activeRestorePassword = ""; onDismissBackupPreview() }) { Text("Annuler") }
            }
        )
    }
}
