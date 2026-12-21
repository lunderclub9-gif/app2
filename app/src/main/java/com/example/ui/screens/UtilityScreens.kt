package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.repository.DerivedReminder
import com.example.ui.components.BadgeTone
import com.example.ui.components.ConfirmDestructiveDialog
import com.example.ui.components.GuardCard
import com.example.ui.components.GuardEmptyState
import com.example.ui.components.GuardSearchBar
import com.example.ui.components.ModuleTopHeader
import com.example.ui.components.StatusBadge
import com.example.util.Formatters
import com.example.viewmodel.AppRoute
import com.example.viewmodel.SearchResultItem
import com.example.viewmodel.TrashEntry

@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onQuery: (String) -> List<SearchResultItem>,
    onOpenRoute: (AppRoute) -> Unit
) {
    BackHandler(onBack = onBack)
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("TOUT") }
    val allResults = remember(query) { onQuery(query) }
    val categories = remember(allResults) { listOf("TOUT") + allResults.map { it.category }.distinct() }
    val filtered = if (selectedCategory == "TOUT") allResults else allResults.filter { it.category == selectedCategory }

    Column(modifier = Modifier.fillMaxSize()) {
        ModuleTopHeader("Recherche globale", "Employés, flotte, contrats, stock, factures", onBack = onBack)
        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GuardSearchBar(query = query, onQueryChange = { query = it; selectedCategory = "TOUT" }, placeholder = "Tapez un nom, matricule, facture, SKU...")
            if (categories.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(categories) { cat ->
                        FilterChip(selected = selectedCategory == cat, onClick = { selectedCategory = cat }, label = { Text(cat) })
                    }
                }
            }
        }
        if (query.isBlank()) {
            GuardEmptyState("Recherche instantanée", "Interrogez toute la base locale hors ligne en un seul champ.")
        } else if (filtered.isEmpty()) {
            GuardEmptyState("Aucun résultat", "Essayez un autre mot-clé ou vérifiez la corbeille.")
        } else {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { "${it.category}_${it.id}" }) { r ->
                    GuardCard(onClick = { onOpenRoute(r.targetRoute) }) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatusBadge(r.category, BadgeTone.INFO)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(r.title, style = MaterialTheme.typography.titleMedium)
                                Text(r.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RemindersNotificationsScreen(
    reminders: List<DerivedReminder>,
    onBack: () -> Unit,
    onMarkRead: (String) -> Unit,
    onSnooze: (String) -> Unit,
    onNotifyLocal: (DerivedReminder) -> Unit
) {
    BackHandler(onBack = onBack)

    Column(modifier = Modifier.fillMaxSize()) {
        ModuleTopHeader("Rappels & Alertes", "Calculés localement sans internet", onBack = onBack)
        if (reminders.isEmpty()) {
            GuardEmptyState("Tout est à jour", "Aucune échéance urgente ni seuil de stock bas détecté.")
        } else {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(reminders, key = { it.id }) { r ->
                    GuardCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                StatusBadge(r.category, BadgeTone.PRIMARY)
                                StatusBadge(
                                    text = if (r.isSnoozed) "REPORTÉ" else if (r.isRead) "LU" else r.severity,
                                    tone = when {
                                        r.isSnoozed || r.isRead -> BadgeTone.NEUTRAL
                                        r.severity == "URGENT" -> BadgeTone.ERROR
                                        else -> BadgeTone.WARNING
                                    }
                                )
                                if (r.dueAt != null) {
                                    Text(Formatters.expiryLabel(r.dueAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(r.title, style = MaterialTheme.typography.titleMedium)
                            Text(r.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                IconButton(onClick = { onNotifyLocal(r) }) {
                                    Icon(Icons.Default.NotificationsActive, contentDescription = "Tester notification locale", tint = MaterialTheme.colorScheme.tertiary)
                                }
                                IconButton(onClick = { onSnooze(r.id) }) {
                                    Icon(Icons.Default.Snooze, contentDescription = "Reporter 24h", tint = MaterialTheme.colorScheme.secondary)
                                }
                                if (!r.isRead) {
                                    IconButton(onClick = { onMarkRead(r.id) }) {
                                        Icon(Icons.Default.Check, contentDescription = "Marquer comme lu", tint = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TrashScreen(
    trash: List<TrashEntry>,
    onBack: () -> Unit,
    onRestore: (TrashEntry) -> Unit,
    onPermanentDelete: (TrashEntry) -> Unit
) {
    BackHandler(onBack = onBack)
    var candidate by remember { mutableStateOf<TrashEntry?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        ModuleTopHeader("Corbeille", "${trash.size} élément(s) récupérable(s)", onBack = onBack)
        if (trash.isEmpty()) {
            GuardEmptyState("Corbeille vide", "Les éléments supprimés sont conservés ici avant suppression définitive.")
        } else {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(trash, key = { "${it.entityType}_${it.id}" }) { entry ->
                    GuardCard {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                StatusBadge(entry.entityType, BadgeTone.NEUTRAL)
                                Text(entry.title, style = MaterialTheme.typography.titleMedium)
                                Text("${entry.subtitle} • Supprimé le ${Formatters.formatDateTime(entry.deletedAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { onRestore(entry) }) {
                                Icon(Icons.Default.RestoreFromTrash, contentDescription = "Restaurer", tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = { candidate = entry }) {
                                Icon(Icons.Default.DeleteForever, contentDescription = "Supprimer définitivement", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    candidate?.let { entry ->
        ConfirmDestructiveDialog(
            title = "Suppression définitive ?",
            message = "Cette action est irréversible. Voulez-vous supprimer « ${entry.title} » de façon permanente ?",
            confirmLabel = "Supprimer définitivement",
            onConfirm = { onPermanentDelete(entry); candidate = null },
            onDismiss = { candidate = null }
        )
    }
}
