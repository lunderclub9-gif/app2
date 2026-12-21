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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.StockItemEntity
import com.example.data.local.StockMovementEntity
import com.example.ui.components.BadgeTone
import com.example.ui.components.ConfirmDestructiveDialog
import com.example.ui.components.GuardCard
import com.example.ui.components.GuardEmptyState
import com.example.ui.components.InfoRow
import com.example.ui.components.ModuleTopHeader
import com.example.ui.components.StatusBadge
import com.example.util.Formatters

@Composable
fun InventoryScreen(
    companyId: String,
    currency: String,
    stockItems: List<StockItemEntity>,
    movements: List<StockMovementEntity>,
    onBack: () -> Unit,
    onSaveItem: (StockItemEntity, Boolean) -> Unit,
    onRecordMovement: (itemId: String, type: String, qty: Double, reason: String) -> Unit,
    onDeleteItem: (StockItemEntity) -> Unit
) {
    BackHandler(onBack = onBack)

    var selectedTab by remember { mutableIntStateOf(0) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var movementTarget by remember { mutableStateOf<StockItemEntity?>(null) }
    var deleteCandidate by remember { mutableStateOf<StockItemEntity?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            if (selectedTab == 0) {
                FloatingActionButton(
                    onClick = { showCreateDialog = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("add_stock_fab")
                ) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(R.string.cd_add))
                }
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            ModuleTopHeader(
                title = "Stock & Inventaire",
                subtitle = "${stockItems.count { it.quantity <= it.minThreshold }} alerte(s) seuil bas",
                onBack = onBack
            )
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Articles (${stockItems.size})") }, icon = { Icon(Icons.Default.Inventory2, contentDescription = null) })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Mouvements (${movements.size})") }, icon = { Icon(Icons.Default.History, contentDescription = null) })
            }

            if (selectedTab == 0) {
                if (stockItems.isEmpty()) {
                    GuardEmptyState("Stock vide", "Ajoutez vos articles et suivez les entrées/sorties de façon transactionnelle.", "Ajouter un article", onAction = { showCreateDialog = true })
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(stockItems, key = { it.id }) { item ->
                            val isLow = item.quantity <= item.minThreshold
                            GuardCard(onClick = { movementTarget = item }) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(item.name, style = MaterialTheme.typography.titleMedium)
                                            Text("${item.sku.ifBlank { "SKU —" }} • ${item.location}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        StatusBadge(
                                            text = if (isLow) "SEUIL BAS" else "DISPO",
                                            tone = if (isLow) BadgeTone.ERROR else BadgeTone.SUCCESS
                                        )
                                        IconButton(onClick = { movementTarget = item }) {
                                            Icon(Icons.Default.SwapVert, contentDescription = "Mouvement stock", tint = MaterialTheme.colorScheme.primary)
                                        }
                                        IconButton(onClick = { deleteCandidate = item }) {
                                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                    InfoRow("Quantité", "${item.quantity} ${item.unit} (min ${item.minThreshold})")
                                    InfoRow("Prix unitaire", Formatters.formatCurrency(item.unitPrice, currency))
                                    if (item.supplierName.isNotBlank()) InfoRow("Fournisseur", item.supplierName)
                                }
                            }
                        }
                    }
                }
            } else {
                if (movements.isEmpty()) {
                    GuardEmptyState("Aucun mouvement", "Toutes vos entrées, sorties et ajustements apparaîtront ici.")
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(movements, key = { it.id }) { m ->
                            GuardCard {
                                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    StatusBadge(
                                        m.movementType,
                                        when (m.movementType) {
                                            "ENTRÉE" -> BadgeTone.SUCCESS
                                            "SORTIE" -> BadgeTone.ERROR
                                            else -> BadgeTone.INFO
                                        }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(m.itemName, style = MaterialTheme.typography.titleSmall)
                                        Text("${m.reason.ifBlank { "Mouvement manuel" }} • ${Formatters.formatDateTime(m.createdAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(
                                        text = "${if (m.quantityDelta > 0) "+" else ""}${m.quantityDelta} → ${m.resultingQuantity}",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        var sku by remember { mutableStateOf("") }
        var unit by remember { mutableStateOf("unité") }
        var qty by remember { mutableStateOf("0") }
        var min by remember { mutableStateOf("5") }
        var location by remember { mutableStateOf("Dépôt principal") }
        var price by remember { mutableStateOf("0") }
        var supplier by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Nouvel article") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Nom *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(sku, { sku = it }, label = { Text("Référence / SKU") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(qty, { qty = it }, label = { Text("Quantité") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                        OutlinedTextField(min, { min = it }, label = { Text("Seuil min") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(unit, { unit = it }, label = { Text("Unité (pièce, kg, carton)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(price, { price = it }, label = { Text("Prix unitaire ($currency)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(location, { location = it }, label = { Text("Emplacement") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(supplier, { supplier = it }, label = { Text("Fournisseur") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(enabled = name.isNotBlank(), onClick = {
                    onSaveItem(
                        StockItemEntity(
                            Formatters.newUuid(), companyId, name.trim(), sku.trim(), "Général", unit.trim().ifBlank { "unité" },
                            qty.replace(",", ".").toDoubleOrNull() ?: 0.0,
                            min.replace(",", ".").toDoubleOrNull() ?: 5.0,
                            location.trim(), supplier.trim(),
                            price.replace(",", ".").toDoubleOrNull() ?: 0.0
                        ),
                        true
                    )
                    showCreateDialog = false
                }) { Text("Ajouter") }
            },
            dismissButton = { TextButton(onClick = { showCreateDialog = false }) { Text("Annuler") } }
        )
    }

    movementTarget?.let { item ->
        var type by remember { mutableStateOf("ENTRÉE") }
        var qty by remember { mutableStateOf("1") }
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { movementTarget = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Mouvement : ${item.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Disponible : ${item.quantity} ${item.unit}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("ENTRÉE", "SORTIE", "AJUSTEMENT").forEach { t ->
                            FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.take(6)) })
                        }
                    }
                    OutlinedTextField(qty, { qty = it }, label = { Text("Quantité") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(reason, { reason = it }, label = { Text("Motif / Bon") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    val value = qty.replace(",", ".").toDoubleOrNull() ?: 0.0
                    onRecordMovement(item.id, type, value, reason)
                    movementTarget = null
                }) { Text("Appliquer") }
            },
            dismissButton = { TextButton(onClick = { movementTarget = null }) { Text("Annuler") } }
        )
    }

    deleteCandidate?.let { item ->
        ConfirmDestructiveDialog("Mettre l'article à la corbeille ?", "« ${item.name} » pourra être restauré.", "Déplacer",
            { onDeleteItem(item); deleteCandidate = null }, { deleteCandidate = null })
    }
}
