package com.example.ui.screens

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
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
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
    val unreadReminders = state.reminders.count { !it.isRead && !it.isSnoozed }
    val pendingTasks = state.tasks.count { it.status != "TERMINÉE" }
    val lowStockCount = state.stockItems.count { it.quantity <= it.minThreshold }
    val expiringContracts = state.contracts.count {
        val d = Formatters.daysUntil(it.endDateAt)
        d != null && d <= 30
    }
    val pendingOutbox = state.outbox.count { it.status == "EN_ATTENTE" }
    val failedOutbox = state.outbox.count { it.status == "ÉCHEC" }
    val totalInvoicedTtc = state.invoices.sumOf { it.totalTtc }
    val paidTtc = state.invoices.filter { it.status == "PAYÉE" }.sumOf { it.totalTtc }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Top Command Header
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
                        painter = painterResource(R.drawable.company_guard_icon_1797812964034),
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
                            text = company?.name ?: "COMPANY GUARD",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = state.currentUser?.let { "${it.fullName} • ${it.role}" } ?: "Espace local",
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

        // Hero Bleu Gardien Command Card
        item {
            val shape = RoundedCornerShape(20.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), shape)
            ) {
                Image(
                    painter = painterResource(R.drawable.img_guard_hero_1797812964077),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color(0xE6081326),
                                    Color(0xCC0D1B33),
                                    Color(0x990A1426)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "CHIFFRE FACTURÉ TTC",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFF93C5FD),
                            fontWeight = FontWeight.SemiBold
                        )
                        SyncStatePill(
                            pendingCount = pendingOutbox,
                            failedCount = failedOutbox,
                            isServerConfigured = !company?.serverUrl.isNullOrBlank(),
                            onClick = { onNavigate(AppRoute.SETTINGS_SYNC) }
                        )
                    }
                    Text(
                        text = Formatters.formatCurrency(totalInvoicedTtc, currency),
                        style = MaterialTheme.typography.displaySmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Encaissé : ${Formatters.formatCurrency(paidTtc, currency)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF6EE7B7)
                        )
                        Text(
                            text = "${state.invoices.size} facture(s)",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFCBD5E1)
                        )
                    }
                }
            }
        }

        // Quick Actions Strip
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val actions = listOf(
                    Triple("Employés", Icons.Default.Groups, AppRoute.EMPLOYEES),
                    Triple("Flotte", Icons.Default.DirectionsCar, AppRoute.FLEET_EQUIPMENT),
                    Triple("Contrats", Icons.Default.Description, AppRoute.CONTRACTS_DOCS),
                    Triple("Stock", Icons.Default.Inventory2, AppRoute.INVENTORY),
                    Triple("Factures", Icons.AutoMirrored.Filled.ReceiptLong, AppRoute.INVOICES)
                )
                items(actions) { (label, icon, route) ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                            .clickable { onNavigate(route) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }

        // KPI Grid
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KpiTile(
                        label = "Employés actifs",
                        value = state.employees.count { it.status == "ACTIF" }.toString(),
                        icon = Icons.Default.Groups,
                        accent = MaterialTheme.colorScheme.primary,
                        subtitle = "${state.employees.size} total",
                        onClick = { onNavigate(AppRoute.EMPLOYEES) },
                        modifier = Modifier.weight(1f)
                    )
                    KpiTile(
                        label = "Véhicules & Engins",
                        value = (state.vehicles.size + state.equipment.size).toString(),
                        icon = Icons.Default.DirectionsCar,
                        accent = MaterialTheme.colorScheme.tertiary,
                        subtitle = "${state.vehicles.count { it.status == "MAINTENANCE" }} maint.",
                        onClick = { onNavigate(AppRoute.FLEET_EQUIPMENT) },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KpiTile(
                        label = "Contrats à surveiller",
                        value = expiringContracts.toString(),
                        icon = Icons.Default.Description,
                        accent = if (expiringContracts > 0) sem.warning else sem.success,
                        subtitle = "${state.contracts.size} actifs",
                        onClick = { onNavigate(AppRoute.CONTRACTS_DOCS) },
                        modifier = Modifier.weight(1f)
                    )
                    KpiTile(
                        label = "Alertes stock bas",
                        value = lowStockCount.toString(),
                        icon = Icons.Default.Inventory2,
                        accent = if (lowStockCount > 0) MaterialTheme.colorScheme.error else sem.success,
                        subtitle = "$pendingTasks tâches",
                        onClick = { onNavigate(AppRoute.INVENTORY) },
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
                        title = "Suivi des tâches",
                        subtitle = "Répartition par avancement",
                        actionLabel = "Voir tout",
                        onAction = { onNavigate(AppRoute.OPERATIONS) }
                    )
                    val todo = state.tasks.count { it.status == "À FAIRE" }.toFloat()
                    val inProgress = state.tasks.count { it.status == "EN COURS" }.toFloat()
                    val done = state.tasks.count { it.status == "TERMINÉE" }.toFloat()
                    if (state.tasks.isEmpty()) {
                        Text(
                            text = "Aucune tâche enregistrée. Créez votre première tâche dans l'onglet Tâches.",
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
                        title = "Vue d'ensemble du parc",
                        subtitle = "Volumes enregistrés hors ligne"
                    )
                    BarSummaryChart(
                        bars = listOf(
                            ChartSegment("Pers.", state.employees.size.toFloat(), MaterialTheme.colorScheme.primary),
                            ChartSegment("Véhic.", state.vehicles.size.toFloat(), MaterialTheme.colorScheme.tertiary),
                            ChartSegment("Engins", state.equipment.size.toFloat(), Color(0xFF6366F1)),
                            ChartSegment("Contr.", state.contracts.size.toFloat(), sem.warning),
                            ChartSegment("Stock", state.stockItems.size.toFloat(), sem.success)
                        )
                    )
                }
            }
        }

        // Urgent Reminders Preview
        if (state.reminders.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Échéances & rappels",
                    subtitle = "${unreadReminders} notification(s) non lue(s)",
                    actionLabel = "Centre d'alertes",
                    onAction = { onNavigate(AppRoute.REMINDERS) }
                )
            }
            items(state.reminders.filter { !it.isSnoozed }.take(3)) { r ->
                GuardCard(onClick = { onNavigate(AppRoute.REMINDERS) }) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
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
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = r.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = r.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        StatusBadge(
                            text = if (r.dueAt != null) Formatters.expiryLabel(r.dueAt) else "Alerte",
                            tone = if (r.severity == "URGENT") BadgeTone.ERROR else BadgeTone.WARNING
                        )
                    }
                }
            }
        }

        // Recent Activity Timeline
        item {
            SectionHeader(
                title = "Activité récente",
                subtitle = "Journal d'audit local"
            )
        }
        if (state.auditLogs.isEmpty()) {
            item {
                GuardCard {
                    Text(
                        text = "Aucune activité récente enregistrée.",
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
                        Text(
                            text = "${log.action} • ${log.targetLabel}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${log.actorName} • ${Formatters.formatDateTime(log.createdAt)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
