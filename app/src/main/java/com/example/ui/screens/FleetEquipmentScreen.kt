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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Security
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
import com.example.data.local.EmployeeEntity
import com.example.data.local.EquipmentEntity
import com.example.data.local.VehicleEntity
import com.example.ui.components.BadgeTone
import com.example.ui.components.ConfirmDestructiveDialog
import com.example.ui.components.FormSection
import com.example.ui.components.GuardCard
import com.example.ui.components.GuardEmptyState
import com.example.ui.components.GuardSearchBar
import com.example.ui.components.InfoRow
import com.example.ui.components.ModuleTopHeader
import com.example.ui.components.RecordDetailDialog
import com.example.ui.components.SmartDatePickerField
import com.example.ui.components.SmartDropdownField
import com.example.ui.components.SmartFormDialog
import com.example.ui.components.SmartSegmentedField
import com.example.ui.components.SmartTextField
import com.example.ui.components.StatusBadge
import com.example.ui.components.UniversalViewSwitcher
import com.example.ui.components.ViewModeOption
import com.example.util.FormValidators
import com.example.util.Formatters
import com.example.util.StructuredMeta

private val vehicleCategories = listOf("Berline", "Utilitaire", "Camion", "4x4 / SUV", "Engin roulant", "Moto")
private val fuelTypes = listOf("Diesel", "Essence", "GPL", "Hybride", "Électrique")
private val equipmentCategories = listOf("Atelier", "BTP / Chantier", "Électrique", "Informatique", "Levage", "Sécurité", "Outillage")

@Composable
fun FleetEquipmentScreen(
    companyId: String,
    currency: String,
    vehicles: List<VehicleEntity>,
    equipment: List<EquipmentEntity>,
    employees: List<EmployeeEntity> = emptyList(),
    preferredVehicleView: String = "cards",
    preferredEquipView: String = "cards",
    onChangeVehicleView: (String) -> Unit = {},
    onChangeEquipView: (String) -> Unit = {},
    onBack: () -> Unit,
    onSaveVehicle: (VehicleEntity, Boolean) -> Unit,
    onDeleteVehicle: (VehicleEntity) -> Unit,
    onSaveEquipment: (EquipmentEntity, Boolean) -> Unit,
    onDeleteEquipment: (EquipmentEntity) -> Unit
) {
    BackHandler(onBack = onBack)

    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }

    var viewingVehicle by remember { mutableStateOf<VehicleEntity?>(null) }
    var editingVehicle by remember { mutableStateOf<VehicleEntity?>(null) }
    var showVehicleDialog by remember { mutableStateOf(false) }
    var deleteVehicleCandidate by remember { mutableStateOf<VehicleEntity?>(null) }

    var viewingEquip by remember { mutableStateOf<EquipmentEntity?>(null) }
    var editingEquip by remember { mutableStateOf<EquipmentEntity?>(null) }
    var showEquipDialog by remember { mutableStateOf(false) }
    var deleteEquipCandidate by remember { mutableStateOf<EquipmentEntity?>(null) }

    val employeeNames = remember(employees) { listOf("Non assigné") + employees.map { it.fullName } }

    val filteredVehicles = remember(vehicles, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) vehicles else vehicles.filter {
            it.brand.lowercase().contains(q) || it.model.lowercase().contains(q) ||
                it.registrationNumber.lowercase().contains(q) || it.assignedEmployee.lowercase().contains(q)
        }
    }
    val filteredEquip = remember(equipment, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) equipment else equipment.filter {
            it.name.lowercase().contains(q) || it.category.lowercase().contains(q) ||
                it.serialNumber.lowercase().contains(q) || it.location.lowercase().contains(q)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { if (selectedTab == 0) showVehicleDialog = true else showEquipDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("add_fleet_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.cd_add))
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            ModuleTopHeader(
                title = "Flotte & Équipements",
                subtitle = "${vehicles.size} véhicule(s) • ${equipment.size} machine(s)",
                onBack = onBack
            )
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Véhicules (${vehicles.size})") },
                    icon = { Icon(Icons.Default.DirectionsCar, contentDescription = null) }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Machines (${equipment.size})") },
                    icon = { Icon(Icons.Default.Build, contentDescription = null) }
                )
            }
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GuardSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = if (selectedTab == 0) "Rechercher matricule, marque, chauffeur..." else "Rechercher nom, catégorie, n° de série..."
                )
                UniversalViewSwitcher(
                    options = listOf(
                        ViewModeOption("cards", "Cartes", Icons.Default.GridView),
                        ViewModeOption("list", "Liste compacte", Icons.AutoMirrored.Filled.ViewList)
                    ),
                    selectedKey = if (selectedTab == 0) preferredVehicleView else preferredEquipView,
                    onSelect = { if (selectedTab == 0) onChangeVehicleView(it) else onChangeEquipView(it) }
                )
            }

            if (selectedTab == 0) {
                if (filteredVehicles.isEmpty()) {
                    GuardEmptyState("Aucun véhicule", "Ajoutez votre flotte via le formulaire complet pour suivre kilométrage, assurances et contrôles techniques.", "Ajouter un véhicule", onAction = { showVehicleDialog = true })
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(if (preferredVehicleView == "list") 6.dp else 10.dp)
                    ) {
                        items(filteredVehicles, key = { it.id }) { v ->
                            val insDays = Formatters.daysUntil(v.insuranceExpiryAt)
                            val ctDays = Formatters.daysUntil(v.inspectionExpiryAt)
                            if (preferredVehicleView == "list") {
                                GuardCard(onClick = { viewingVehicle = v }) {
                                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${v.brand} ${v.model} (${v.year})", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${v.registrationNumber} • ${v.mileageKm} km", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        }
                                        StatusBadge(v.status, when (v.status) { "OPÉRATIONNEL" -> BadgeTone.SUCCESS; "MAINTENANCE" -> BadgeTone.WARNING; else -> BadgeTone.ERROR })
                                    }
                                }
                            } else {
                                GuardCard(onClick = { viewingVehicle = v }) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("${v.brand} ${v.model} (${v.year})", style = MaterialTheme.typography.titleMedium)
                                                Text(v.registrationNumber, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                            }
                                            IconButton(onClick = { editingVehicle = v }) {
                                                Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.cd_edit))
                                            }
                                            IconButton(onClick = { deleteVehicleCandidate = v }) {
                                                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            StatusBadge(v.status, when (v.status) { "OPÉRATIONNEL" -> BadgeTone.SUCCESS; "MAINTENANCE" -> BadgeTone.WARNING; else -> BadgeTone.ERROR })
                                            if (insDays != null && insDays <= 30) {
                                                StatusBadge("Assur. ${Formatters.expiryLabel(v.insuranceExpiryAt)}", if (insDays <= 7) BadgeTone.ERROR else BadgeTone.WARNING)
                                            }
                                            if (ctDays != null && ctDays <= 30) {
                                                StatusBadge("CT ${Formatters.expiryLabel(v.inspectionExpiryAt)}", if (ctDays <= 7) BadgeTone.ERROR else BadgeTone.WARNING)
                                            }
                                        }
                                        InfoRow("Kilométrage", "${v.mileageKm} km")
                                        InfoRow("Assigné à", v.assignedEmployee.ifBlank { "Non assigné" })
                                        InfoRow("Dépenses cumulées", Formatters.formatCurrency(v.totalExpenses, currency))
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (filteredEquip.isEmpty()) {
                    GuardEmptyState("Aucun équipement", "Enregistrez vos machines, numéros de série, état et échéances de révision.", "Ajouter une machine", onAction = { showEquipDialog = true })
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(if (preferredEquipView == "list") 6.dp else 10.dp)
                    ) {
                        items(filteredEquip, key = { it.id }) { eq ->
                            if (preferredEquipView == "list") {
                                GuardCard(onClick = { viewingEquip = eq }) {
                                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(eq.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${eq.category} • N° ${eq.serialNumber.ifBlank { "—" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        StatusBadge(eq.conditionStatus, when (eq.conditionStatus) { "BON ÉTAT" -> BadgeTone.SUCCESS; "À VÉRIFIER" -> BadgeTone.WARNING; else -> BadgeTone.ERROR })
                                    }
                                }
                            } else {
                                GuardCard(onClick = { viewingEquip = eq }) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(eq.name, style = MaterialTheme.typography.titleMedium)
                                                Text("${eq.category} • N° ${eq.serialNumber.ifBlank { "—" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            IconButton(onClick = { editingEquip = eq }) {
                                                Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.cd_edit))
                                            }
                                            IconButton(onClick = { deleteEquipCandidate = eq }) {
                                                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                        StatusBadge(eq.conditionStatus, when (eq.conditionStatus) { "BON ÉTAT" -> BadgeTone.SUCCESS; "À VÉRIFIER" -> BadgeTone.WARNING; else -> BadgeTone.ERROR })
                                        InfoRow("Emplacement", eq.location.ifBlank { "—" })
                                        InfoRow("Responsable", eq.assignedEmployee.ifBlank { "—" })
                                        InfoRow("Prochaine révision", Formatters.expiryLabel(eq.nextMaintenanceAt))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    viewingVehicle?.let { v ->
        val parsed = remember(v.notes) { StructuredMeta.parse(v.notes) }
        RecordDetailDialog(
            title = "${v.brand} ${v.model}",
            subtitle = "${v.registrationNumber} • ${v.year}",
            badgeText = v.status,
            badgeTone = when (v.status) { "OPÉRATIONNEL" -> BadgeTone.SUCCESS; "MAINTENANCE" -> BadgeTone.WARNING; else -> BadgeTone.ERROR },
            onEdit = { viewingVehicle = null; editingVehicle = v },
            onDelete = { viewingVehicle = null; deleteVehicleCandidate = v },
            onDismiss = { viewingVehicle = null }
        ) {
            FormSection(title = "Identification & technique", icon = Icons.Default.DirectionsCar) {
                InfoRow("Immatriculation", v.registrationNumber, mono = true)
                InfoRow("Catégorie", parsed.fields["categorie"] ?: "—")
                InfoRow("Carburant", parsed.fields["carburant"] ?: "—")
                InfoRow("Année", v.year.toString())
                InfoRow("Kilométrage", "${v.mileageKm} km")
                InfoRow("Date d'achat", parsed.fields["achat"] ?: "—")
                InfoRow("Assigné à", v.assignedEmployee.ifBlank { "Non assigné" })
                InfoRow("Dépenses cumulées", Formatters.formatCurrency(v.totalExpenses, currency))
            }
            FormSection(title = "Échéances réglementaires & entretien", icon = Icons.Default.Security) {
                InfoRow("Assurance", Formatters.expiryLabel(v.insuranceExpiryAt))
                InfoRow("Contrôle technique", Formatters.expiryLabel(v.inspectionExpiryAt))
                InfoRow("Prochaine maintenance", Formatters.expiryLabel(v.nextMaintenanceAt))
            }
            if (parsed.freeText.isNotBlank()) {
                FormSection(title = "Notes", icon = Icons.AutoMirrored.Filled.Notes) {
                    Text(parsed.freeText, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    viewingEquip?.let { eq ->
        val parsed = remember(eq.notes) { StructuredMeta.parse(eq.notes) }
        RecordDetailDialog(
            title = eq.name,
            subtitle = "${eq.category} • N° ${eq.serialNumber.ifBlank { "—" }}",
            badgeText = eq.conditionStatus,
            badgeTone = when (eq.conditionStatus) { "BON ÉTAT" -> BadgeTone.SUCCESS; "À VÉRIFIER" -> BadgeTone.WARNING; else -> BadgeTone.ERROR },
            onEdit = { viewingEquip = null; editingEquip = eq },
            onDelete = { viewingEquip = null; deleteEquipCandidate = eq },
            onDismiss = { viewingEquip = null }
        ) {
            FormSection(title = "Fiche technique", icon = Icons.Default.Build) {
                InfoRow("Marque / Modèle", listOfNotNull(parsed.fields["marque"], parsed.fields["modele"]).joinToString(" ").ifBlank { "—" })
                InfoRow("N° de série", eq.serialNumber.ifBlank { "—" }, mono = true)
                InfoRow("Catégorie", eq.category)
                InfoRow("Emplacement", eq.location.ifBlank { "—" })
                InfoRow("Responsable", eq.assignedEmployee.ifBlank { "Non assigné" })
                InfoRow("Date d'achat", parsed.fields["achat"] ?: "—")
                InfoRow("Prix d'achat", parsed.fields["prix"]?.let { "$it $currency" } ?: "—")
            }
            FormSection(title = "Maintenance", icon = Icons.Default.Security) {
                InfoRow("Dernière maintenance", parsed.fields["derniere_maint"] ?: "—")
                InfoRow("Prochaine révision", Formatters.expiryLabel(eq.nextMaintenanceAt))
            }
            if (parsed.freeText.isNotBlank()) {
                FormSection(title = "Notes", icon = Icons.AutoMirrored.Filled.Notes) {
                    Text(parsed.freeText, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    if (showVehicleDialog || editingVehicle != null) {
        val current = editingVehicle
        VehicleSmartFormDialog(
            initial = current,
            companyId = companyId,
            currency = currency,
            employeeOptions = employeeNames,
            onDismiss = { showVehicleDialog = false; editingVehicle = null },
            onSave = { onSaveVehicle(it, current == null); showVehicleDialog = false; editingVehicle = null }
        )
    }

    if (showEquipDialog || editingEquip != null) {
        val current = editingEquip
        EquipmentSmartFormDialog(
            initial = current,
            companyId = companyId,
            currency = currency,
            employeeOptions = employeeNames,
            onDismiss = { showEquipDialog = false; editingEquip = null },
            onSave = { onSaveEquipment(it, current == null); showEquipDialog = false; editingEquip = null }
        )
    }

    deleteVehicleCandidate?.let { v ->
        ConfirmDestructiveDialog("Mettre le véhicule à la corbeille ?", "« ${v.brand} ${v.model} » pourra être restauré.", "Déplacer",
            { onDeleteVehicle(v); deleteVehicleCandidate = null }, { deleteVehicleCandidate = null })
    }
    deleteEquipCandidate?.let { e ->
        ConfirmDestructiveDialog("Mettre l'équipement à la corbeille ?", "« ${e.name} » pourra être restauré.", "Déplacer",
            { onDeleteEquipment(e); deleteEquipCandidate = null }, { deleteEquipCandidate = null })
    }
}

@Composable
private fun VehicleSmartFormDialog(
    initial: VehicleEntity?,
    companyId: String,
    currency: String,
    employeeOptions: List<String>,
    onDismiss: () -> Unit,
    onSave: (VehicleEntity) -> Unit
) {
    val parsed = remember(initial) { StructuredMeta.parse(initial?.notes ?: "") }
    var reg by remember { mutableStateOf(initial?.registrationNumber ?: "") }
    var brand by remember { mutableStateOf(initial?.brand ?: "") }
    var model by remember { mutableStateOf(initial?.model ?: "") }
    var category by remember { mutableStateOf(parsed.fields["categorie"] ?: "Utilitaire") }
    var fuel by remember { mutableStateOf(parsed.fields["carburant"] ?: "Diesel") }
    var year by remember { mutableStateOf((initial?.year ?: 2024).toString()) }
    var mileage by remember { mutableStateOf((initial?.mileageKm ?: 0).toString()) }
    var purchaseDateMs by remember { mutableStateOf(parsed.fields["achat"]?.let { Formatters.parseFrenchOrIsoDate(it) }) }
    var assignee by remember { mutableStateOf(initial?.assignedEmployee?.ifBlank { "Non assigné" } ?: "Non assigné") }
    var status by remember { mutableStateOf(initial?.status ?: "OPÉRATIONNEL") }
    var insMs by remember { mutableStateOf(initial?.insuranceExpiryAt) }
    var ctMs by remember { mutableStateOf(initial?.inspectionExpiryAt) }
    var nextMaintMs by remember { mutableStateOf(initial?.nextMaintenanceAt) }
    var expenses by remember { mutableStateOf(if ((initial?.totalExpenses ?: 0.0) > 0) initial!!.totalExpenses.toString() else "0") }
    var notes by remember { mutableStateOf(parsed.freeText) }
    var showErrors by remember { mutableStateOf(false) }

    val errReg = if (showErrors) FormValidators.required(reg, "Immatriculation") else null
    val errBrand = if (showErrors) FormValidators.required(brand, "Marque") else null
    val errModel = if (showErrors) FormValidators.required(model, "Modèle") else null
    val errYear = if (showErrors) FormValidators.year(year) else null
    val errKm = if (showErrors) FormValidators.nonNegativeInt(mileage, "Kilométrage") else null
    val errExp = if (showErrors) FormValidators.nonNegativeDecimal(expenses, "Dépenses") else null

    val isDirty = reg != (initial?.registrationNumber ?: "") || brand != (initial?.brand ?: "") ||
        model != (initial?.model ?: "") || notes != parsed.freeText

    SmartFormDialog(
        title = if (initial == null) "Nouveau véhicule" else "Modifier ${initial.registrationNumber}",
        subtitle = "Parc automobile & suivi des échéances",
        saveLabel = if (initial == null) "Ajouter le véhicule" else "Enregistrer",
        isDirty = isDirty,
        errorBanner = if (showErrors && listOf(errReg, errBrand, errModel, errYear, errKm, errExp).any { it != null }) "Veuillez corriger les erreurs signalées." else null,
        saveTestTag = "save_vehicle_button",
        onDismiss = onDismiss,
        onSave = {
            showErrors = true
            val ok = listOf(
                FormValidators.required(reg, "Immatriculation"),
                FormValidators.required(brand, "Marque"),
                FormValidators.required(model, "Modèle"),
                FormValidators.year(year),
                FormValidators.nonNegativeInt(mileage, "Kilométrage"),
                FormValidators.nonNegativeDecimal(expenses, "Dépenses")
            ).all { it == null }
            if (!ok) return@SmartFormDialog

            val encodedNotes = StructuredMeta.encode(
                notes,
                mapOf(
                    "categorie" to category,
                    "carburant" to fuel,
                    "achat" to (purchaseDateMs?.let { Formatters.formatDate(it) } ?: "")
                )
            )
            onSave(
                VehicleEntity(
                    id = initial?.id ?: Formatters.newUuid(),
                    companyId = companyId,
                    registrationNumber = reg.trim().uppercase(),
                    brand = brand.trim(),
                    model = model.trim(),
                    year = FormValidators.parseIntOrDefault(year, 2024),
                    mileageKm = FormValidators.parseIntOrDefault(mileage, 0),
                    assignedEmployee = if (assignee == "Non assigné") "" else assignee.trim(),
                    status = status,
                    insuranceExpiryAt = insMs,
                    inspectionExpiryAt = ctMs,
                    nextMaintenanceAt = nextMaintMs,
                    totalExpenses = FormValidators.parseDoubleOrZero(expenses),
                    notes = encodedNotes,
                    version = initial?.version ?: 1
                )
            )
        }
    ) {
        FormSection(title = "Identification du véhicule", icon = Icons.Default.DirectionsCar) {
            SmartTextField(reg, { reg = it }, "Immatriculation", "Ex. 00123-124-16", errorText = errReg, required = true)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmartTextField(brand, { brand = it }, "Marque", "Ex. Renault", errorText = errBrand, required = true, modifier = Modifier.weight(1f))
                SmartTextField(model, { model = it }, "Modèle", "Ex. Kangoo", errorText = errModel, required = true, modifier = Modifier.weight(1f))
            }
            SmartDropdownField("Catégorie", category, vehicleCategories, { category = it }, allowCustom = true)
            SmartSegmentedField("Carburant", fuelTypes, fuel) { fuel = it }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmartTextField(year, { year = it }, "Année", "2024", errorText = errYear, keyboardType = KeyboardType.Number, modifier = Modifier.weight(1f))
                SmartTextField(mileage, { mileage = it }, "Kilométrage", "45000", errorText = errKm, keyboardType = KeyboardType.Number, trailingSuffix = "km", modifier = Modifier.weight(1f))
            }
        }
        FormSection(title = "Affectation & statut", icon = Icons.Default.Security) {
            SmartDropdownField("Employé / Chauffeur assigné", assignee, employeeOptions, { assignee = it })
            SmartSegmentedField("Statut opérationnel", listOf("OPÉRATIONNEL", "MAINTENANCE", "IMMOBILISÉ"), status) { status = it }
            SmartDatePickerField("Date d'achat", purchaseDateMs, { purchaseDateMs = it })
            SmartTextField(expenses, { expenses = it }, "Dépenses cumulées", "0", errorText = errExp, keyboardType = KeyboardType.Decimal, trailingSuffix = currency)
        }
        FormSection(title = "Assurance, contrôle & entretien", icon = Icons.Default.Build) {
            SmartDatePickerField("Expiration assurance", insMs, { insMs = it }, helperText = "Alerte automatique 30 jours avant")
            SmartDatePickerField("Expiration contrôle technique", ctMs, { ctMs = it })
            SmartDatePickerField("Prochaine maintenance", nextMaintMs, { nextMaintMs = it })
            SmartTextField(notes, { notes = it }, "Notes", "Entretien effectué, remarques...", singleLine = false, minLines = 3)
        }
    }
}

@Composable
private fun EquipmentSmartFormDialog(
    initial: EquipmentEntity?,
    companyId: String,
    currency: String,
    employeeOptions: List<String>,
    onDismiss: () -> Unit,
    onSave: (EquipmentEntity) -> Unit
) {
    val parsed = remember(initial) { StructuredMeta.parse(initial?.notes ?: "") }
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var category by remember { mutableStateOf(initial?.category ?: "Atelier") }
    var brand by remember { mutableStateOf(parsed.fields["marque"] ?: "") }
    var model by remember { mutableStateOf(parsed.fields["modele"] ?: "") }
    var serial by remember { mutableStateOf(initial?.serialNumber ?: "") }
    var location by remember { mutableStateOf(initial?.location ?: "") }
    var purchaseDateMs by remember { mutableStateOf(parsed.fields["achat"]?.let { Formatters.parseFrenchOrIsoDate(it) }) }
    var purchasePrice by remember { mutableStateOf(parsed.fields["prix"] ?: "") }
    var lastMaintMs by remember { mutableStateOf(parsed.fields["derniere_maint"]?.let { Formatters.parseFrenchOrIsoDate(it) }) }
    var nextMaintMs by remember { mutableStateOf(initial?.nextMaintenanceAt) }
    var assignee by remember { mutableStateOf(initial?.assignedEmployee?.ifBlank { "Non assigné" } ?: "Non assigné") }
    var condition by remember { mutableStateOf(initial?.conditionStatus ?: "BON ÉTAT") }
    var notes by remember { mutableStateOf(parsed.freeText) }
    var showErrors by remember { mutableStateOf(false) }

    val errName = if (showErrors) FormValidators.required(name, "Nom de l'équipement") else null
    val errPrice = if (showErrors) FormValidators.nonNegativeDecimal(purchasePrice, "Prix d'achat") else null
    val isDirty = name != (initial?.name ?: "") || serial != (initial?.serialNumber ?: "") || notes != parsed.freeText

    SmartFormDialog(
        title = if (initial == null) "Nouvel équipement" else "Modifier ${initial.name}",
        subtitle = "Matériel, machines et calendrier de maintenance",
        saveLabel = if (initial == null) "Ajouter l'équipement" else "Enregistrer",
        isDirty = isDirty,
        errorBanner = if (showErrors && (errName != null || errPrice != null)) "Veuillez corriger les champs signalés." else null,
        saveTestTag = "save_equipment_button",
        onDismiss = onDismiss,
        onSave = {
            showErrors = true
            if (FormValidators.required(name, "Nom") != null || FormValidators.nonNegativeDecimal(purchasePrice, "Prix d'achat") != null) return@SmartFormDialog
            val encodedNotes = StructuredMeta.encode(
                notes,
                mapOf(
                    "marque" to brand.trim(),
                    "modele" to model.trim(),
                    "achat" to (purchaseDateMs?.let { Formatters.formatDate(it) } ?: ""),
                    "prix" to purchasePrice.trim(),
                    "derniere_maint" to (lastMaintMs?.let { Formatters.formatDate(it) } ?: "")
                )
            )
            onSave(
                EquipmentEntity(
                    id = initial?.id ?: Formatters.newUuid(),
                    companyId = companyId,
                    name = name.trim(),
                    category = category.trim().ifBlank { "Général" },
                    serialNumber = serial.trim(),
                    location = location.trim(),
                    assignedEmployee = if (assignee == "Non assigné") "" else assignee.trim(),
                    conditionStatus = condition,
                    nextMaintenanceAt = nextMaintMs,
                    notes = encodedNotes,
                    version = initial?.version ?: 1
                )
            )
        }
    ) {
        FormSection(title = "Identification machine", icon = Icons.Default.Build) {
            SmartTextField(name, { name = it }, "Nom de l'équipement", "Ex. Compresseur Atlas 500L", errorText = errName, required = true)
            SmartDropdownField("Catégorie", category, equipmentCategories, { category = it }, allowCustom = true)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmartTextField(brand, { brand = it }, "Marque", "Ex. Bosch", modifier = Modifier.weight(1f))
                SmartTextField(model, { model = it }, "Modèle", "Ex. GWS-2000", modifier = Modifier.weight(1f))
            }
            SmartTextField(serial, { serial = it }, "N° de série", "SN-2026-00412")
            SmartTextField(location, { location = it }, "Emplacement / Site", "Atelier principal")
        }
        FormSection(title = "État, acquisition & maintenance", icon = Icons.Default.Security) {
            SmartSegmentedField("État actuel", listOf("BON ÉTAT", "À VÉRIFIER", "EN PANNE"), condition) { condition = it }
            SmartDropdownField("Responsable assigné", assignee, employeeOptions, { assignee = it })
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmartDatePickerField("Date d'achat", purchaseDateMs, { purchaseDateMs = it }, modifier = Modifier.weight(1f))
                SmartTextField(purchasePrice, { purchasePrice = it }, "Prix d'achat", "0", errorText = errPrice, keyboardType = KeyboardType.Decimal, trailingSuffix = currency, modifier = Modifier.weight(1f))
            }
            SmartDatePickerField("Dernière maintenance", lastMaintMs, { lastMaintMs = it })
            SmartDatePickerField("Prochaine maintenance", nextMaintMs, { nextMaintMs = it })
            SmartTextField(notes, { notes = it }, "Notes techniques", "Pièces remplacées, garantie...", singleLine = false, minLines = 3)
        }
    }
}
