package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsCar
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
import com.example.data.local.EquipmentEntity
import com.example.data.local.VehicleEntity
import com.example.ui.components.BadgeTone
import com.example.ui.components.ConfirmDestructiveDialog
import com.example.ui.components.GuardCard
import com.example.ui.components.GuardEmptyState
import com.example.ui.components.InfoRow
import com.example.ui.components.ModuleTopHeader
import com.example.ui.components.StatusBadge
import com.example.util.Formatters

@Composable
fun FleetEquipmentScreen(
    companyId: String,
    currency: String,
    vehicles: List<VehicleEntity>,
    equipment: List<EquipmentEntity>,
    onBack: () -> Unit,
    onSaveVehicle: (VehicleEntity, Boolean) -> Unit,
    onDeleteVehicle: (VehicleEntity) -> Unit,
    onSaveEquipment: (EquipmentEntity, Boolean) -> Unit,
    onDeleteEquipment: (EquipmentEntity) -> Unit
) {
    BackHandler(onBack = onBack)

    var selectedTab by remember { mutableIntStateOf(0) }
    var editingVehicle by remember { mutableStateOf<VehicleEntity?>(null) }
    var showVehicleDialog by remember { mutableStateOf(false) }
    var deleteVehicleCandidate by remember { mutableStateOf<VehicleEntity?>(null) }

    var editingEquip by remember { mutableStateOf<EquipmentEntity?>(null) }
    var showEquipDialog by remember { mutableStateOf(false) }
    var deleteEquipCandidate by remember { mutableStateOf<EquipmentEntity?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { if (selectedTab == 0) showVehicleDialog = true else showEquipDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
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

            if (selectedTab == 0) {
                if (vehicles.isEmpty()) {
                    GuardEmptyState("Aucun véhicule", "Ajoutez votre flotte pour suivre kilométrage, assurances et contrôles techniques.", "Ajouter un véhicule", onAction = { showVehicleDialog = true })
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(vehicles, key = { it.id }) { v ->
                            GuardCard(onClick = { editingVehicle = v }) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${v.brand} ${v.model} (${v.year})", style = MaterialTheme.typography.titleMedium)
                                            Text(v.registrationNumber, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        }
                                        StatusBadge(
                                            text = v.status,
                                            tone = when (v.status) {
                                                "OPÉRATIONNEL" -> BadgeTone.SUCCESS
                                                "MAINTENANCE" -> BadgeTone.WARNING
                                                else -> BadgeTone.ERROR
                                            }
                                        )
                                        IconButton(onClick = { deleteVehicleCandidate = v }) {
                                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                    InfoRow("Kilométrage", "${v.mileageKm} km")
                                    InfoRow("Assigné à", v.assignedEmployee.ifBlank { "Non assigné" })
                                    InfoRow("Assurance", Formatters.expiryLabel(v.insuranceExpiryAt))
                                    InfoRow("Contrôle technique", Formatters.expiryLabel(v.inspectionExpiryAt))
                                    InfoRow("Dépenses cumulées", Formatters.formatCurrency(v.totalExpenses, currency))
                                }
                            }
                        }
                    }
                }
            } else {
                if (equipment.isEmpty()) {
                    GuardEmptyState("Aucun équipement", "Enregistrez vos machines, numéros de série et échéances de révision.", "Ajouter une machine", onAction = { showEquipDialog = true })
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(equipment, key = { it.id }) { eq ->
                            GuardCard(onClick = { editingEquip = eq }) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(eq.name, style = MaterialTheme.typography.titleMedium)
                                            Text("${eq.category} • N° ${eq.serialNumber.ifBlank { "—" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        StatusBadge(
                                            text = eq.conditionStatus,
                                            tone = when (eq.conditionStatus) {
                                                "BON ÉTAT" -> BadgeTone.SUCCESS
                                                "À VÉRIFIER" -> BadgeTone.WARNING
                                                else -> BadgeTone.ERROR
                                            }
                                        )
                                        IconButton(onClick = { deleteEquipCandidate = eq }) {
                                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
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

    if (showVehicleDialog || editingVehicle != null) {
        val current = editingVehicle
        VehicleFormDialog(current, companyId, { showVehicleDialog = false; editingVehicle = null }) {
            onSaveVehicle(it, current == null)
            showVehicleDialog = false
            editingVehicle = null
        }
    }

    if (showEquipDialog || editingEquip != null) {
        val current = editingEquip
        EquipmentFormDialog(current, companyId, { showEquipDialog = false; editingEquip = null }) {
            onSaveEquipment(it, current == null)
            showEquipDialog = false
            editingEquip = null
        }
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
private fun VehicleFormDialog(initial: VehicleEntity?, companyId: String, onDismiss: () -> Unit, onSave: (VehicleEntity) -> Unit) {
    var reg by remember { mutableStateOf(initial?.registrationNumber ?: "") }
    var brand by remember { mutableStateOf(initial?.brand ?: "") }
    var model by remember { mutableStateOf(initial?.model ?: "") }
    var year by remember { mutableStateOf((initial?.year ?: 2024).toString()) }
    var mileage by remember { mutableStateOf((initial?.mileageKm ?: 0).toString()) }
    var assignee by remember { mutableStateOf(initial?.assignedEmployee ?: "") }
    var status by remember { mutableStateOf(initial?.status ?: "OPÉRATIONNEL") }
    var ins by remember { mutableStateOf(initial?.insuranceExpiryAt?.let { Formatters.formatDate(it) } ?: "") }
    var ct by remember { mutableStateOf(initial?.inspectionExpiryAt?.let { Formatters.formatDate(it) } ?: "") }
    var expenses by remember { mutableStateOf((initial?.totalExpenses ?: 0.0).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(if (initial == null) "Nouveau véhicule" else "Modifier véhicule") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(reg, { reg = it }, label = { Text("Immatriculation *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(brand, { brand = it }, label = { Text("Marque *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(model, { model = it }, label = { Text("Modèle *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(year, { year = it }, label = { Text("Année") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    OutlinedTextField(mileage, { mileage = it }, label = { Text("Km") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                }
                OutlinedTextField(assignee, { assignee = it }, label = { Text("Employé assigné") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(ins, { ins = it }, label = { Text("Échéance assurance (JJ/MM/AAAA)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(ct, { ct = it }, label = { Text("Contrôle technique (JJ/MM/AAAA)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(expenses, { expenses = it }, label = { Text("Dépenses cumulées") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("OPÉRATIONNEL", "MAINTENANCE", "IMMOBILISÉ").forEach { s ->
                        FilterChip(selected = status == s, onClick = { status = s }, label = { Text(s.take(8)) })
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = reg.isNotBlank() && brand.isNotBlank() && model.isNotBlank(), onClick = {
                onSave(
                    VehicleEntity(
                        id = initial?.id ?: Formatters.newUuid(),
                        companyId = companyId,
                        registrationNumber = reg.trim(),
                        brand = brand.trim(),
                        model = model.trim(),
                        year = year.toIntOrNull() ?: 2024,
                        mileageKm = mileage.toIntOrNull() ?: 0,
                        assignedEmployee = assignee.trim(),
                        status = status,
                        insuranceExpiryAt = Formatters.parseFrenchOrIsoDate(ins),
                        inspectionExpiryAt = Formatters.parseFrenchOrIsoDate(ct),
                        totalExpenses = expenses.replace(",", ".").toDoubleOrNull() ?: 0.0,
                        version = initial?.version ?: 1
                    )
                )
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } }
    )
}

@Composable
private fun EquipmentFormDialog(initial: EquipmentEntity?, companyId: String, onDismiss: () -> Unit, onSave: (EquipmentEntity) -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var category by remember { mutableStateOf(initial?.category ?: "Atelier") }
    var serial by remember { mutableStateOf(initial?.serialNumber ?: "") }
    var location by remember { mutableStateOf(initial?.location ?: "") }
    var assignee by remember { mutableStateOf(initial?.assignedEmployee ?: "") }
    var condition by remember { mutableStateOf(initial?.conditionStatus ?: "BON ÉTAT") }
    var nextMaint by remember { mutableStateOf(initial?.nextMaintenanceAt?.let { Formatters.formatDate(it) } ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(if (initial == null) "Nouvel équipement" else "Modifier équipement") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Nom / Désignation *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(category, { category = it }, label = { Text("Catégorie") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(serial, { serial = it }, label = { Text("N° de série") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(location, { location = it }, label = { Text("Emplacement") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(assignee, { assignee = it }, label = { Text("Responsable") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(nextMaint, { nextMaint = it }, label = { Text("Prochaine maintenance (JJ/MM/AAAA)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("BON ÉTAT", "À VÉRIFIER", "EN PANNE").forEach { st ->
                        FilterChip(selected = condition == st, onClick = { condition = st }, label = { Text(st) })
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = {
                onSave(
                    EquipmentEntity(
                        id = initial?.id ?: Formatters.newUuid(),
                        companyId = companyId,
                        name = name.trim(),
                        category = category.trim().ifBlank { "Général" },
                        serialNumber = serial.trim(),
                        location = location.trim(),
                        assignedEmployee = assignee.trim(),
                        conditionStatus = condition,
                        nextMaintenanceAt = Formatters.parseFrenchOrIsoDate(nextMaint),
                        version = initial?.version ?: 1
                    )
                )
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } }
    )
}
