package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.BadgeTone
import com.example.ui.components.BarSummaryChart
import com.example.ui.components.ChartSegment
import com.example.ui.components.DonutDistributionChart
import com.example.ui.components.GuardCard
import com.example.ui.components.KpiTile
import com.example.ui.components.ProgressMetricBar
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.SyncStatePill
import com.example.ui.theme.LocalSemanticColors
import com.example.util.Formatters
import com.example.viewmodel.AppRoute
import com.example.viewmodel.MainUiState

@Composable
fun DashboardScreen(
    state: MainUiState,
    onNavigate: (AppRoute) -> Unit
) {
    val sem = LocalSemanticColors.current
    val company = state.currentCompany
    val currency = company?.currency ?: "DZD"
    val now = System.currentTimeMillis()
    val unreadReminders = state.reminders.count { !it.isRead && !it.isSnoozed }
    val activeEmployees = state.employees.count { it.status == "ACTIF" }
    val activeContracts = state.contracts.count { it.status == "ACTIF" }
    val expiringContracts = state.contracts.count {
        val d = Formatters.daysUntil(it.endDateAt)
        d != null && d <= 30
    }
    val pendingTasks = state.tasks.count { it.status != "TERMINÉE" }
    val upcomingAppts = state.appointments.count { it.startsAt >= now }
    val lowStockCount = state.stockItems.count { it.quantity <= it.minThreshold }
    val pendingOutbox = state.outbox.count { it.status == "EN_ATTENTE" }
    val failedOutbox = state.outbox.count { it.status == "ÉCHEC" }
    val totalInvoicedTtc = state.invoices.sumOf { it.totalTtc }
    val paidTtc = state.invoices.filter { it.status == "PAYÉE" }.sumOf { it.totalTtc }
    val unpaidTtc = (totalInvoicedTtc - paidTtc).coerceAtLeast(0.0)
    val collectionRate = if (totalInvoicedTtc > 0.0) (paidTtc / totalInvoicedTtc).toFloat() else 0f

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Command Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Image(
                        painter = painterResource(R.drawable.revetement_logo),
                        contentDescription = stringResource(R.string.cd_app_logo),
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Crop
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = company?.name ?: "REVÊTEMENT",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = state.currentUser?.let { "${it.fullName} • ${it.role}" } ?: "Centre de pilotage local",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onNavigate(AppRoute.SEARCH) },
                        modifier = Modifier.testTag("dashboard_search_button")
                    ) {
                        Icon(Icons.Default.Search, contentDescription = stringResource(R.string.cd_search))
                    }
                    IconButton(
                        onClick = { onNavigate(AppRoute.REMINDERS) },
                        modifier = Modifier.testTag("dashboard_notifications_button")
                    ) {
                        BadgedBox(
                            badge = {
                                if (unreadReminders > 0) {
                                    Badge { Text(unreadReminders.coerceAtMost(99).toString()) }
                                }
                            }
                        ) {
                            Icon(Icons.Default.Notifications, contentDescription = stringResource(R.string.cd_notifications))
                        }
                    }
                }
            }
        }

        // REVÊTEMENT Financial Command Panel (restrained, crisp contrast in both themes)
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier.background(
                        Brush.horizontalGradient(
                            if (sem.isDark) listOf(Color(0xFF321820), Color(0xFF242428))
                            else listOf(Color(0xFFFFF5F2), Color(0xFFFFFFFF))
                        )
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "VUE D’ENSEMBLE FINANCIÈRE",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                            SyncStatePill(
                                pendingCount = pendingOutbox,
                                failedCount = failedOutbox,
                                isServerConfigured = state.isServerConnected || !company?.serverUrl.isNullOrBlank(),
                                onClick = { onNavigate(AppRoute.SETTINGS_SYNC) }
                            )
                        }
                        Text(
                            text = Formatters.formatCurrency(totalInvoicedTtc, currency),
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        ProgressMetricBar(
                            progress = collectionRate,
                            color = sem.success,
                            label = "Encaissé : ${Formatters.formatCurrency(paidTtc, currency)}",
                            trailing = "Reste : ${Formatters.formatCurrency(unpaidTtc, currency)}"
                        )
                    }
                }
            }
        }

        // Quick Module Strip
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val actions = listOf(
                    Triple("Employés", Icons.Default.Groups, AppRoute.EMPLOYEES),
                    Triple("Flotte", Icons.Default.DirectionsCar, AppRoute.FLEET_EQUIPMENT),
                    Triple("Contrats", Icons.Default.Description, AppRoute.CONTRACTS_DOCS),
                    Triple("Tâches", Icons.Default.TaskAlt, AppRoute.OPERATIONS),
                    Triple("Stock", Icons.Default.Inventory2, AppRoute.INVENTORY),
                    Triple("Factures", Icons.AutoMirrored.Filled.ReceiptLong, AppRoute.INVOICES)
                )
                items(actions) { (label, icon, route) ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onNavigate(route) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(17.dp))
                            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }

        // Complete Operational KPI Grid (Real DB data only)
        item {
            SectionHeader(
                title = "Indicateurs opérationnels",
                subtitle = "Données locales temps réel"
            )
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KpiTile(
                        label = "Employés actifs",
                        value = activeEmployees.toString(),
                        icon = Icons.Default.Groups,
                        accent = MaterialTheme.colorScheme.primary,
                        subtitle = "${state.employees.size} total",
                        onClick = { onNavigate(AppRoute.EMPLOYEES) },
                        modifier = Modifier.weight(1f)
                    )
                    KpiTile(
                        label = "Véhicules",
                        value = state.vehicles.size.toString(),
                        icon = Icons.Default.DirectionsCar,
                        accent = sem.info,
                        subtitle = "${state.vehicles.count { it.status == "MAINTENANCE" }} maint.",
                        onClick = { onNavigate(AppRoute.FLEET_EQUIPMENT) },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KpiTile(
                        label = "Équipements",
                        value = state.equipment.size.toString(),
                        icon = Icons.Default.Build,
                        accent = Color(0xFF818CF8),
                        subtitle = "${state.equipment.count { it.conditionStatus == "EN PANNE" }} panne(s)",
                        onClick = { onNavigate(AppRoute.FLEET_EQUIPMENT) },
                        modifier = Modifier.weight(1f)
                    )
                    KpiTile(
                        label = "Contrats actifs",
                        value = activeContracts.toString(),
                        icon = Icons.Default.Description,
                        accent = if (expiringContracts > 0) sem.warning else sem.success,
                        subtitle = if (expiringContracts > 0) "$expiringContracts à échéance" else "À jour",
                        onClick = { onNavigate(AppRoute.CONTRACTS_DOCS) },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KpiTile(
                        label = "Tâches ouvertes",
                        value = pendingTasks.toString(),
                        icon = Icons.Default.TaskAlt,
                        accent = MaterialTheme.colorScheme.primary,
                        subtitle = "${state.tasks.count { it.status == "TERMINÉE" }} term.",
                        onClick = { onNavigate(AppRoute.OPERATIONS) },
                        modifier = Modifier.weight(1f)
                    )
                    KpiTile(
                        label = "RDV à venir",
                        value = upcomingAppts.toString(),
                        icon = Icons.Default.EventAvailable,
                        accent = sem.info,
                        subtitle = "${state.appointments.size} total",
                        onClick = { onNavigate(AppRoute.OPERATIONS) },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KpiTile(
                        label = "Stock bas",
                        value = lowStockCount.toString(),
                        icon = Icons.Default.Inventory2,
                        accent = if (lowStockCount > 0) MaterialTheme.colorScheme.error else sem.success,
                        subtitle = "${state.stockItems.size} réf.",
                        onClick = { onNavigate(AppRoute.INVENTORY) },
                        modifier = Modifier.weight(1f)
                    )
                    KpiTile(
                        label = "Échéances & rappels",
                        value = unreadReminders.toString(),
                        icon = Icons.Default.Notifications,
                        accent = if (unreadReminders > 0) sem.warning else sem.success,
                        subtitle = "${state.reminders.size} alerte(s)",
                        onClick = { onNavigate(AppRoute.REMINDERS) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Tasks Donut Chart
        item {
            GuardCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeader(
                        title = "Avancement des tâches",
                        subtitle = "Répartition réelle par statut",
                        actionLabel = "Ouvrir",
                        onAction = { onNavigate(AppRoute.OPERATIONS) }
                    )
                    val todo = state.tasks.count { it.status == "À FAIRE" }.toFloat()
                    val inProgress = state.tasks.count { it.status == "EN COURS" }.toFloat()
                    val done = state.tasks.count { it.status == "TERMINÉE" }.toFloat()
                    if (state.tasks.isEmpty()) {
                        Text(
                            text = "Aucune tâche enregistrée. Ajoutez une tâche structurée depuis l'onglet Tâches.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        DonutDistributionChart(
                            segments = listOf(
                                ChartSegment("En cours", inProgress, MaterialTheme.colorScheme.primary),
                                ChartSegment("À faire", todo, sem.warning),
                                ChartSegment("Terminées", done, sem.success)
                            ),
                            centerValue = state.tasks.size.toString(),
                            centerLabel = "Tâches"
                        )
                    }
                }
            }
        }

        // Asset Overview Bar Chart
        item {
            GuardCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeader(
                        title = "Volumes du parc",
                        subtitle = "Enregistrements actifs hors ligne"
                    )
                    BarSummaryChart(
                        bars = listOf(
                            ChartSegment("Pers.", state.employees.size.toFloat(), MaterialTheme.colorScheme.primary),
                            ChartSegment("Véhic.", state.vehicles.size.toFloat(), sem.info),
                            ChartSegment("Engins", state.equipment.size.toFloat(), Color(0xFF818CF8)),
                            ChartSegment("Contr.", state.contracts.size.toFloat(), sem.warning),
                            ChartSegment("Stock", state.stockItems.size.toFloat(), sem.success)
                        )
                    )
                }
            }
        }

        // Upcoming Expirations & Reminders
        if (state.reminders.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Échéances prioritaires",
                    subtitle = "$unreadReminders rappel(s) non lu(s)",
                    actionLabel = "Tout voir",
                    onAction = { onNavigate(AppRoute.REMINDERS) }
                )
            }
            items(state.reminders.filter { !it.isSnoozed }.take(4)) { r ->
                GuardCard(onClick = { onNavigate(AppRoute.REMINDERS) }) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (r.severity == "URGENT") MaterialTheme.colorScheme.errorContainer
                                    else sem.warningContainer
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.WarningAmber,
                                contentDescription = null,
                                tint = if (r.severity == "URGENT") MaterialTheme.colorScheme.error else sem.warning,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(r.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(r.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        StatusBadge(
                            text = if (r.dueAt != null) Formatters.expiryLabel(r.dueAt) else "Alerte",
                            tone = if (r.severity == "URGENT") BadgeTone.ERROR else BadgeTone.WARNING
                        )
                    }
                }
            }
        }

        // Tasks requiring attention: urgent or overdue, not completed
        val attentionTasks = state.tasks.filter { it.status != "TERMINÉE" && (it.priority == "HAUTE" || (it.dueDateAt != null && it.dueDateAt <= now)) }.take(3)
        if (attentionTasks.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Tâches en attente",
                    subtitle = "${attentionTasks.size} à traiter",
                    actionLabel = "Toutes",
                    onAction = { onNavigate(AppRoute.OPERATIONS) }
                )
            }
            items(attentionTasks, key = { it.id }) { t ->
                GuardCard(onClick = { onNavigate(AppRoute.OPERATIONS) }) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(sem.infoContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.TaskAlt,
                                contentDescription = null,
                                tint = sem.info,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val subParts = mutableListOf<String>()
                            if (t.assigneeName.isNotBlank()) subParts.add(t.assigneeName)
                            subParts.add(t.priority)
                            if (t.dueDateAt != null) subParts.add(Formatters.expiryLabel(t.dueDateAt))
                            Text(subParts.joinToString(" • "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        StatusBadge(text = t.status, tone = BadgeTone.NEUTRAL)
                    }
                }
            }
        }

        // Recent Appointments Preview
        val nextAppointments = state.appointments.filter { it.startsAt >= now }.sortedBy { it.startsAt }.take(3)
        if (nextAppointments.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Prochains rendez-vous",
                    actionLabel = "Agenda",
                    onAction = { onNavigate(AppRoute.OPERATIONS) }
                )
            }
            items(nextAppointments, key = { it.id }) { a ->
                GuardCard(onClick = { onNavigate(AppRoute.OPERATIONS) }) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(sem.infoContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = sem.info, modifier = Modifier.size(19.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(a.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(a.location.ifBlank { "Lieu non précisé" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusBadge(Formatters.formatDateTime(a.startsAt), BadgeTone.INFO)
                    }
                }
            }
        }

        // Recent Activity
        item {
            SectionHeader(title = "Activité récente", subtitle = "Journal d'audit local")
        }
        if (state.auditLogs.isEmpty()) {
            item {
                GuardCard {
                    Text(
                        text = "Aucune activité enregistrée pour le moment.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        }
        items(state.auditLogs.take(4)) { log ->
            GuardCard {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val icon: ImageVector = when (log.module) {
                        "EMPLOYÉS" -> Icons.Default.Groups
                        "FLOTTE", "ÉQUIPEMENTS" -> Icons.Default.Build
                        "TÂCHES" -> Icons.AutoMirrored.Filled.Assignment
                        "STOCK" -> Icons.Default.Inventory2
                        else -> Icons.Default.Description
                    }
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${log.action} • ${log.targetLabel}", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${log.actorName} • ${Formatters.formatDateTime(log.createdAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
