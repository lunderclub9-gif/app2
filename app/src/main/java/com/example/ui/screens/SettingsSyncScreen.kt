package com.example.ui.screens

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
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Restore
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
import androidx.compose.ui.unit.dp
import com.example.data.local.BackupRecordEntity
import com.example.data.local.SyncConflictEntity
import com.example.ui.components.BadgeTone
import com.example.ui.components.GuardCard
import com.example.ui.components.InfoRow
import com.example.ui.components.ModuleTopHeader
import com.example.ui.components.StatusBadge
import com.example.ui.theme.LocalSemanticColors
import com.example.util.Formatters
import com.example.viewmodel.MainUiState

@Composable
fun SettingsSyncScreen(
    state: MainUiState,
    onToggleDarkTheme: (Boolean) -> Unit,
    onSaveCompanyPrefs: (currency: String, vatRate: Double, serverUrl: String) -> Unit,
    onTestServer: (String) -> Unit,
    onGeneratePairing: () -> Unit,
    onRevokePairing: () -> Unit,
    onToggleDeviceApproval: (deviceId: String, approve: Boolean) -> Unit,
    onResolveConflict: (SyncConflictEntity, String) -> Unit,
    onCreateBackup: () -> Unit,
    onVerifyBackup: (BackupRecordEntity) -> Unit,
    onPreviewBackup: (BackupRecordEntity) -> Unit,
    onDismissBackupPreview: () -> Unit,
    onRestoreBackup: (BackupRecordEntity) -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onExportCsv: () -> Unit,
    onLogout: () -> Unit
) {
    val sem = LocalSemanticColors.current
    val company = state.currentCompany
    var currency by remember(company?.currency) { mutableStateOf(company?.currency ?: "DZD") }
    var vatText by remember(company?.defaultVatRate) { mutableStateOf((company?.defaultVatRate ?: 19.0).toString()) }
    var serverUrl by remember(company?.serverUrl) { mutableStateOf(company?.serverUrl ?: "") }
    val pendingOutbox = state.outbox.count { it.status == "EN_ATTENTE" }
    val openConflicts = state.conflicts.filter { !it.resolved }

    LaunchedEffect(company?.id) {
        onRefreshDiagnostics()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ModuleTopHeader(
            title = "Paramètres & Sync",
            subtitle = "Sécurité, appareils, sauvegardes et serveur distant"
        )
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Apparence & Préférences
            item {
                GuardCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Default.DarkMode, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Column {
                                    Text("Thème sombre Bleu Gardien", style = MaterialTheme.typography.titleMedium)
                                    Text("Désactivez pour passer au thème clair", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Switch(
                                checked = state.darkTheme,
                                onCheckedChange = onToggleDarkTheme,
                                modifier = Modifier.testTag("theme_switch")
                            )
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

            // Serveur distant Supabase auto-hébergé
            item {
                GuardCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.CloudSync, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                            Text("Serveur distant (Supabase auto-hébergé)", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            "L'application fonctionne hors ligne dès maintenant. Lorsque votre serveur HTTPS (ou WireGuard) sera installé, renseignez son URL ci-dessous pour tester /auth/v1/health.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        InfoRow("File d'attente Outbox", "$pendingOutbox opération(s) locale(s)")
                        InfoRow("État espace", if (serverUrl.isBlank()) "Local uniquement" else "Serveur configuré")
                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            label = { Text("URL HTTPS serveur (optionnel)") },
                            placeholder = { Text("https://sync.mon-entreprise.dz") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = !state.isTestingServer,
                                onClick = { onTestServer(serverUrl) }
                            ) {
                                if (state.isTestingServer) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                else Text("Tester connexion")
                            }
                            Button(onClick = { onSaveCompanyPrefs(currency, vatText.replace(",", ".").toDoubleOrNull() ?: 19.0, serverUrl) }) {
                                Text("Enregistrer URL")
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

            // Sauvegardes chiffrées, vérification & restauration sécurisée
            item {
                GuardCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Backup, contentDescription = null, tint = sem.success)
                            Text("Sauvegardes chiffrées & Restauration", style = MaterialTheme.typography.titleMedium)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onCreateBackup, modifier = Modifier.weight(1f)) {
                                Text("Créer sauvegarde")
                            }
                            OutlinedButton(onClick = onExportCsv, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Export CSV")
                            }
                        }
                        state.backups.take(4).forEach { b ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(b.fileName, style = MaterialTheme.typography.labelMedium)
                                Text(
                                    "${b.recordCount} élém. • ${Formatters.formatFileSize(b.sizeBytes)} • ${if (b.encrypted) "AES-256-GCM" else "SHA-256"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                    TextButton(onClick = { onVerifyBackup(b) }) {
                                        Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.size(4.dp))
                                        Text("Vérifier")
                                    }
                                    TextButton(onClick = { onPreviewBackup(b) }) {
                                        Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.size(4.dp))
                                        Text("Restaurer")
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
                            InfoRow("Android Keystore", if (d.keystoreAvailable) "Disponible" else "Mode test JVM")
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

    state.backupPreview?.let { preview ->
        AlertDialog(
            onDismissRequest = onDismissBackupPreview,
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Prévisualisation de restauration") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusBadge(
                        text = if (preview.integrityValid) "SHA-256 VALIDE" else "INVALIDE",
                        tone = if (preview.integrityValid) BadgeTone.SUCCESS else BadgeTone.ERROR
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    InfoRow("Entreprise", preview.companyName)
                    InfoRow("Employés", preview.employeesCount.toString())
                    InfoRow("Véhicules / Machines", "${preview.vehiclesCount} / ${preview.equipmentCount}")
                    InfoRow("Contrats", preview.contractsCount.toString())
                    InfoRow("Tâches / RDV", "${preview.tasksCount} / ${preview.appointmentsCount}")
                    InfoRow("Stock / Factures", "${preview.stockCount} / ${preview.invoicesCount}")
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "La restauration applique les enregistrements dans une transaction SQLite atomique.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(onClick = { onRestoreBackup(preview.record) }) { Text("Confirmer la restauration") }
            },
            dismissButton = {
                TextButton(onClick = onDismissBackupPreview) { Text("Annuler") }
            }
        )
    }
}
