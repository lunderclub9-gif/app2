package com.example.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.components.BadgeTone
import com.example.ui.components.GuardCard
import com.example.ui.components.ModuleTopHeader
import com.example.ui.components.StatusBadge
import com.example.ui.theme.LocalSemanticColors
import com.example.viewmodel.AppRoute
import com.example.viewmodel.MainUiState

private data class ModuleMenuItem(
    val title: String,
    val subtitle: String,
    val badge: String,
    val tone: BadgeTone,
    val icon: ImageVector,
    val accent: Color,
    val route: AppRoute,
    val tag: String
)

@Composable
fun ModulesHubScreen(
    state: MainUiState,
    onNavigate: (AppRoute) -> Unit
) {
    val sem = LocalSemanticColors.current
    val itemsList = listOf(
        ModuleMenuItem("Employés & RH", "Fiches, contrats, contacts et expirations", "${state.employees.size}", BadgeTone.PRIMARY, Icons.Default.Groups, MaterialTheme.colorScheme.primary, AppRoute.EMPLOYEES, "module_employees"),
        ModuleMenuItem("Flotte & Équipements", "Véhicules, machines, assurances et maintenances", "${state.vehicles.size + state.equipment.size}", BadgeTone.INFO, Icons.Default.DirectionsCar, MaterialTheme.colorScheme.tertiary, AppRoute.FLEET_EQUIPMENT, "module_fleet"),
        ModuleMenuItem("Contrats & Documents", "Coffre local vérifié SHA-256 et échéances", "${state.contracts.size + state.documents.size}", BadgeTone.WARNING, Icons.Default.Description, sem.warning, AppRoute.CONTRACTS_DOCS, "module_contracts"),
        ModuleMenuItem("Tâches & Agenda", "Priorités, rendez-vous et récurrences", "${state.tasks.count { it.status != "TERMINÉE" }} actives", BadgeTone.PRIMARY, Icons.Default.CalendarMonth, Color(0xFF818CF8), AppRoute.OPERATIONS, "module_operations"),
        ModuleMenuItem("Stock & Inventaire", "Entrées, sorties atomiques et seuils d'alerte", "${state.stockItems.size} réf.", if (state.stockItems.any { it.quantity <= it.minThreshold }) BadgeTone.ERROR else BadgeTone.SUCCESS, Icons.Default.Inventory2, sem.success, AppRoute.INVENTORY, "module_inventory"),
        ModuleMenuItem("Facturation (${state.currentCompany?.currency ?: "DZD"})", "HT/TVA/TTC précis et export PDF", "${state.invoices.size}", BadgeTone.SUCCESS, Icons.AutoMirrored.Filled.ReceiptLong, Color(0xFF34D399), AppRoute.INVOICES, "module_invoices"),
        ModuleMenuItem("Recherche globale", "Rechercher dans tous les modules", "Instant.", BadgeTone.NEUTRAL, Icons.Default.Search, MaterialTheme.colorScheme.secondary, AppRoute.SEARCH, "module_search"),
        ModuleMenuItem("Rappels & Alertes", "Échéances locales sans internet", "${state.reminders.count { !it.isRead }}", if (state.reminders.any { it.severity == "URGENT" && !it.isRead }) BadgeTone.ERROR else BadgeTone.INFO, Icons.Default.NotificationsActive, sem.warning, AppRoute.REMINDERS, "module_reminders"),
        ModuleMenuItem("Corbeille", "Suppression réversible et restauration", "${state.trash.size}", BadgeTone.NEUTRAL, Icons.Default.DeleteSweep, MaterialTheme.colorScheme.error, AppRoute.TRASH, "module_trash"),
        ModuleMenuItem("Paramètres & Sync", "Serveur Supabase, QR, sauvegardes, thème", "Sécurisé", BadgeTone.INFO, Icons.Default.Settings, MaterialTheme.colorScheme.primary, AppRoute.SETTINGS_SYNC, "module_settings")
    )

    Column(modifier = Modifier.fillMaxSize()) {
        ModuleTopHeader(
            title = "Modules",
            subtitle = "Écosystème complet de gestion d'entreprise"
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(itemsList) { item ->
                GuardCard(
                    onClick = { onNavigate(item.route) },
                    modifier = Modifier.testTag(item.tag)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(item.accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(item.icon, contentDescription = item.title, tint = item.accent, modifier = Modifier.size(22.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = item.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusBadge(text = item.badge, tone = item.tone)
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}
