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
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.StockItemEntity
import com.example.data.local.StockMovementEntity
import com.example.ui.components.BadgeTone
import com.example.ui.components.ConfirmDestructiveDialog
import com.example.ui.components.FormSection
import com.example.ui.components.GuardCard
import com.example.ui.components.GuardEmptyState
import com.example.ui.components.GuardSearchBar
import com.example.ui.components.InfoRow
import com.example.ui.components.ModuleTopHeader
import com.example.ui.components.ProgressMetricBar
import com.example.ui.components.RecordDetailDialog
import com.example.ui.components.SmartDropdownField
import com.example.ui.components.SmartFormDialog
import com.example.ui.components.SmartSegmentedField
import com.example.ui.components.SmartTextField
import com.example.ui.components.StatusBadge
import com.example.ui.components.UniversalViewSwitcher
import com.example.ui.components.ViewModeOption
import com.example.ui.theme.LocalSemanticColors
import com.example.util.FormValidators
import com.example.util.Formatters

private val stockCategories = listOf("Général", "Consommables", "Pièces détachées", "Outillage", "Informatique", "Sécurité / EPI", "Matières premières")
private val stockUnits = listOf("unité", "pièce", "kg", "g", "L", "m", "carton", "lot", "boîte")

@Composable
fun InventoryScreen(
    companyId: String,
    currency: String,
    stockItems: List<StockItemEntity>,
    movements: List<StockMovementEntity>,
    preferredView: String = "cards",
    onChangeView: (String) -> Unit = {},
    onBack: () -> Unit,
    onSaveItem: (StockItemEntity, Boolean) -> Unit,
    onRecordMovement: (itemId: String, type: String, qty: Double, reason: String) -> Unit,
    onDeleteItem: (StockItemEntity) -> Unit
) {
    BackHandler(onBack = onBack)
    val sem = LocalSemanticColors.current

    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf("TOUS") }
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<StockItemEntity?>(null) }
    var viewingItem by remember { mutableStateOf<StockItemEntity?>(null) }
    var movementTarget by remember { mutableStateOf<StockItemEntity?>(null) }
    var deleteCandidate by remember { mutableStateOf<StockItemEntity?>(null) }

    val filteredItems = remember(stockItems, searchQuery, filterMode) {
        stockItems.filter { item ->
            val q = searchQuery.trim().lowercase()
            val matchesQ = q.isEmpty() || item.name.lowercase().contains(q) ||
                item.sku.lowercase().contains(q) || item.category.lowercase().contains(q) ||
                item.supplierName.lowercase().contains(q)
            val matchesF = when (filterMode) {
                "SEUIL BAS" -> item.quantity <= item.minThreshold
                "DISPO" -> item.quantity > item.minThreshold
                else -> true
            }
            matchesQ && matchesF
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            if (selectedTab == 0) {
                FloatingActionButton(
                    onClick = { showCreateDialog = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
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
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GuardSearchBar(searchQuery, { searchQuery = it }, "Rechercher article, SKU, fournisseur...")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("TOUS", "SEUIL BAS", "DISPO")) { mode ->
                            FilterChip(selected = filterMode == mode, onClick = { filterMode = mode }, label = { Text(mode) })
                        }
                    }
                    UniversalViewSwitcher(
                        options = listOf(
                            ViewModeOption("cards", "Cartes visuelles", Icons.Default.GridView),
                            ViewModeOption("list", "Liste compacte", Icons.AutoMirrored.Filled.ViewList)
                        ),
                        selectedKey = preferredView,
                        onSelect = onChangeView
                    )
                }

                if (filteredItems.isEmpty()) {
                    GuardEmptyState("Aucun article trouvé", "Ajoutez vos articles et suivez les niveaux, seuils et mouvements transactionnels.", "Ajouter un article", onAction = { showCreateDialog = true })
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(if (preferredView == "list") 6.dp else 10.dp)
                    ) {
                        items(filteredItems, key = { it.id }) { item ->
                            val isLow = item.quantity <= item.minThreshold
                            val barMax = (item.minThreshold * 3.0).coerceAtLeast(item.quantity.coerceAtLeast(1.0))
                            val ratio = (item.quantity / barMax).toFloat().coerceIn(0f, 1f)
                            if (preferredView == "list") {
                                GuardCard(onClick = { viewingItem = item }) {
                                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${item.sku.ifBlank { "SKU —" }} • ${item.quantity} ${item.unit}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        StatusBadge(if (isLow) "SEUIL BAS" else "DISPO", if (isLow) BadgeTone.ERROR else BadgeTone.SUCCESS)
                                    }
                                }
                            } else {
                                GuardCard(onClick = { viewingItem = item }) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(item.name, style = MaterialTheme.typography.titleMedium)
                                                Text("${item.sku.ifBlank { "SKU —" }} • ${item.category} • ${item.location}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            IconButton(onClick = { movementTarget = item }) {
                                                Icon(Icons.Default.SwapVert, contentDescription = "Mouvement stock", tint = MaterialTheme.colorScheme.primary)
                                            }
                                            IconButton(onClick = { editingItem = item }) {
                                                Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.cd_edit))
                                            }
                                            IconButton(onClick = { deleteCandidate = item }) {
                                                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                        ProgressMetricBar(
                                            progress = ratio,
                                            color = if (isLow) MaterialTheme.colorScheme.error else sem.success,
                                            label = "Disponible : ${item.quantity} ${item.unit}",
                                            trailing = "Seuil min : ${item.minThreshold}"
                                        )
                                        InfoRow("Prix unitaire", Formatters.formatCurrency(item.unitPrice, currency))
                                    }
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

    viewingItem?.let { item ->
        val isLow = item.quantity <= item.minThreshold
        RecordDetailDialog(
            title = item.name,
            subtitle = "${item.category} • ${item.sku.ifBlank { "Sans SKU" }}",
            badgeText = if (isLow) "SEUIL BAS" else "DISPONIBLE",
            badgeTone = if (isLow) BadgeTone.ERROR else BadgeTone.SUCCESS,
            onEdit = { viewingItem = null; editingItem = item },
            onDelete = { viewingItem = null; deleteCandidate = item },
            onDismiss = { viewingItem = null }
        ) {
            FormSection(title = "Stock & emplacement", icon = Icons.Default.Inventory2) {
                InfoRow("Quantité actuelle", "${item.quantity} ${item.unit}")
                InfoRow("Seuil d'alerte", "${item.minThreshold} ${item.unit}")
                InfoRow("Emplacement", item.location)
                InfoRow("Prix unitaire", Formatters.formatCurrency(item.unitPrice, currency))
                InfoRow("Valeur totale estimée", Formatters.formatCurrency(item.quantity * item.unitPrice, currency))
                InfoRow("Fournisseur", item.supplierName.ifBlank { "—" })
            }
            androidx.compose.material3.Button(
                onClick = { viewingItem = null; movementTarget = item },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Enregistrer une entrée / sortie")
            }
        }
    }

    if (showCreateDialog || editingItem != null) {
        val current = editingItem
        StockSmartFormDialog(
            initial = current,
            companyId = companyId,
            currency = currency,
            onDismiss = { showCreateDialog = false; editingItem = null },
            onSave = { onSaveItem(it, current == null); showCreateDialog = false; editingItem = null }
        )
    }

    movementTarget?.let { item ->
        var type by remember { mutableStateOf("ENTRÉE") }
        var qty by remember { mutableStateOf("1") }
        var reason by remember { mutableStateOf("") }
        var showErr by remember { mutableStateOf(false) }
        val errQty = if (showErr) FormValidators.positiveDecimal(qty, "Quantité") else null

        SmartFormDialog(
            title = "Mouvement de stock",
            subtitle = "${item.name} • Dispo : ${item.quantity} ${item.unit}",
            saveLabel = "Appliquer le mouvement",
            isDirty = reason.isNotBlank() || qty != "1",
            errorBanner = errQty,
            onDismiss = { movementTarget = null },
            onSave = {
                showErr = true
                if (FormValidators.positiveDecimal(qty, "Quantité") != null) return@SmartFormDialog
                onRecordMovement(item.id, type, FormValidators.parseDoubleOrZero(qty), reason.trim())
                movementTarget = null
            }
        ) {
            FormSection(title = "Opération transactionnelle", icon = Icons.Default.SwapVert) {
                SmartSegmentedField("Type de mouvement", listOf("ENTRÉE", "SORTIE", "AJUSTEMENT"), type) { type = it }
                SmartTextField(qty, { qty = it }, "Quantité", "Ex. 10", errorText = errQty, required = true, keyboardType = KeyboardType.Decimal, trailingSuffix = item.unit)
                SmartTextField(reason, { reason = it }, "Motif / N° bon", "Ex. Livraison fournisseur BL-104")
            }
        }
    }

    deleteCandidate?.let { item ->
        ConfirmDestructiveDialog("Mettre l'article à la corbeille ?", "« ${item.name} » pourra être restauré.", "Déplacer",
            { onDeleteItem(item); deleteCandidate = null }, { deleteCandidate = null })
    }
}

@Composable
private fun StockSmartFormDialog(
    initial: StockItemEntity?,
    companyId: String,
    currency: String,
    onDismiss: () -> Unit,
    onSave: (StockItemEntity) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var sku by remember { mutableStateOf(initial?.sku ?: "") }
    var category by remember { mutableStateOf(initial?.category ?: "Général") }
    var unit by remember { mutableStateOf(initial?.unit ?: "unité") }
    var qty by remember { mutableStateOf((initial?.quantity ?: 0.0).toString()) }
    var min by remember { mutableStateOf((initial?.minThreshold ?: 5.0).toString()) }
    var location by remember { mutableStateOf(initial?.location ?: "Dépôt principal") }
    var price by remember { mutableStateOf((initial?.unitPrice ?: 0.0).toString()) }
    var supplier by remember { mutableStateOf(initial?.supplierName ?: "") }
    var showErrors by remember { mutableStateOf(false) }

    val errName = if (showErrors) FormValidators.required(name, "Nom de l'article") else null
    val errQty = if (showErrors) FormValidators.nonNegativeDecimal(qty, "Quantité", isRequired = true) else null
    val errMin = if (showErrors) FormValidators.nonNegativeDecimal(min, "Seuil min") else null
    val errPrice = if (showErrors) FormValidators.nonNegativeDecimal(price, "Prix unitaire") else null
    val isDirty = name != (initial?.name ?: "") || sku != (initial?.sku ?: "") || supplier != (initial?.supplierName ?: "")

    SmartFormDialog(
        title = if (initial == null) "Nouvel article" else "Modifier ${initial.name}",
        subtitle = "Gestion des références et seuils d'alerte",
        saveLabel = if (initial == null) "Ajouter l'article" else "Enregistrer",
        isDirty = isDirty,
        errorBanner = if (showErrors && listOf(errName, errQty, errMin, errPrice).any { it != null }) "Veuillez corriger les champs signalés." else null,
        saveTestTag = "save_stock_button",
        onDismiss = onDismiss,
        onSave = {
            showErrors = true
            val ok = listOf(
                FormValidators.required(name, "Nom"),
                FormValidators.nonNegativeDecimal(qty, "Quantité", true),
                FormValidators.nonNegativeDecimal(min, "Seuil min"),
                FormValidators.nonNegativeDecimal(price, "Prix")
            ).all { it == null }
            if (!ok) return@SmartFormDialog

            onSave(
                StockItemEntity(
                    id = initial?.id ?: Formatters.newUuid(),
                    companyId = companyId,
                    name = name.trim(),
                    sku = sku.trim().uppercase(),
                    category = category.trim().ifBlank { "Général" },
                    unit = unit.trim().ifBlank { "unité" },
                    quantity = FormValidators.parseDoubleOrZero(qty),
                    minThreshold = FormValidators.parseDoubleOrZero(min),
                    location = location.trim().ifBlank { "Dépôt principal" },
                    supplierName = supplier.trim(),
                    unitPrice = FormValidators.parseDoubleOrZero(price),
                    version = initial?.version ?: 1
                )
            )
        }
    ) {
        FormSection(title = "Identification article", icon = Icons.Default.Inventory2) {
            SmartTextField(name, { name = it }, "Nom de l'article", "Ex. Filtre à huile Renault", errorText = errName, required = true)
            SmartTextField(sku, { sku = it }, "Référence / SKU", "Ex. FLT-0042")
            SmartDropdownField("Catégorie", category, stockCategories, { category = it }, allowCustom = true)
            SmartDropdownField("Unité de mesure", unit, stockUnits, { unit = it }, allowCustom = true)
        }
        FormSection(title = "Quantités, tarif & stockage", icon = Icons.Default.SwapVert) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmartTextField(qty, { qty = it }, "Quantité", "0", errorText = errQty, required = true, keyboardType = KeyboardType.Decimal, modifier = Modifier.weight(1f))
                SmartTextField(min, { min = it }, "Seuil d'alerte", "5", errorText = errMin, keyboardType = KeyboardType.Decimal, modifier = Modifier.weight(1f))
            }
            SmartTextField(price, { price = it }, "Prix d'achat unitaire", "0", errorText = errPrice, keyboardType = KeyboardType.Decimal, trailingSuffix = currency)
            SmartTextField(location, { location = it }, "Emplacement de stockage", "Dépôt principal • Rayon B")
            SmartTextField(supplier, { supplier = it }, "Fournisseur principal", "Ex. SARL Pièces Auto")
        }
    }
}
