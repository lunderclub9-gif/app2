package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.ViewKanban
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AppointmentEntity
import com.example.data.local.ContractEntity
import com.example.data.local.EmployeeEntity
import com.example.data.local.EquipmentEntity
import com.example.data.local.TaskEntity
import com.example.data.local.VehicleEntity
import com.example.ui.components.BadgeTone
import com.example.ui.components.ConfirmDestructiveDialog
import com.example.ui.components.FormSection
import com.example.ui.components.GuardCard
import com.example.ui.components.GuardEmptyState
import com.example.ui.components.GuardSearchBar
import com.example.ui.components.InfoRow
import com.example.ui.components.ModuleTopHeader
import com.example.ui.components.SmartDatePickerField
import com.example.ui.components.SmartDropdownField
import com.example.ui.components.SmartFormDialog
import com.example.ui.components.SmartSegmentedField
import com.example.ui.components.SmartTextField
import com.example.ui.components.SmartTimePickerField
import com.example.ui.components.StatusBadge
import com.example.ui.components.UniversalViewSwitcher
import com.example.ui.components.ViewModeOption
import com.example.ui.components.combineDateAndTime
import com.example.ui.theme.LocalSemanticColors
import com.example.util.FormValidators
import com.example.util.Formatters
import java.util.Calendar

@Composable
fun OperationsScreen(
    companyId: String,
    tasks: List<TaskEntity>,
    appointments: List<AppointmentEntity>,
    employees: List<EmployeeEntity> = emptyList(),
    vehicles: List<VehicleEntity> = emptyList(),
    equipment: List<EquipmentEntity> = emptyList(),
    contracts: List<ContractEntity> = emptyList(),
    preferredTaskView: String = "list",
    preferredApptView: String = "timeline",
    onChangeTaskView: (String) -> Unit = {},
    onChangeApptView: (String) -> Unit = {},
    onSaveTask: (TaskEntity, Boolean) -> Unit,
    onDeleteTask: (TaskEntity) -> Unit,
    onSaveAppointment: (AppointmentEntity, Boolean) -> Unit,
    onDeleteAppointment: (AppointmentEntity) -> Unit
) {
    val sem = LocalSemanticColors.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }

    var editingTask by remember { mutableStateOf<TaskEntity?>(null) }
    var showTaskDialog by remember { mutableStateOf(false) }
    var editingAppt by remember { mutableStateOf<AppointmentEntity?>(null) }
    var showApptDialog by remember { mutableStateOf(false) }
    var deleteTaskCandidate by remember { mutableStateOf<TaskEntity?>(null) }
    var deleteApptCandidate by remember { mutableStateOf<AppointmentEntity?>(null) }

    val employeeOptions = remember(employees) { listOf("Non assigné") + employees.map { it.fullName } }

    val filteredTasks = remember(tasks, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) tasks else tasks.filter {
            it.title.lowercase().contains(q) || it.assigneeName.lowercase().contains(q) || it.description.lowercase().contains(q)
        }
    }
    val filteredAppts = remember(appointments, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) appointments else appointments.filter {
            it.title.lowercase().contains(q) || it.location.lowercase().contains(q) || it.assignedEmployee.lowercase().contains(q)
        }
    }

    val overlappingIds = remember(appointments) {
        val ids = mutableSetOf<String>()
        for (i in appointments.indices) {
            for (j in i + 1 until appointments.size) {
                val a = appointments[i]
                val b = appointments[j]
                val aEnd = a.startsAt + a.durationMinutes * 60_000L
                val bEnd = b.startsAt + b.durationMinutes * 60_000L
                if (a.startsAt < bEnd && b.startsAt < aEnd) {
                    ids.add(a.id); ids.add(b.id)
                }
            }
        }
        ids
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { if (selectedTab == 0) showTaskDialog = true else showApptDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("add_operation_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.cd_add))
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            ModuleTopHeader(
                title = "Tâches & Agenda",
                subtitle = "${tasks.count { it.status != "TERMINÉE" }} ouverte(s) • ${appointments.size} RDV"
            )
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Tâches (${tasks.size})") }, icon = { Icon(Icons.Default.TaskAlt, contentDescription = null) })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Agenda (${appointments.size})") }, icon = { Icon(Icons.Default.CalendarMonth, contentDescription = null) })
            }

            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GuardSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = if (selectedTab == 0) "Rechercher tâche ou responsable..." else "Rechercher rendez-vous ou lieu..."
                )
                UniversalViewSwitcher(
                    options = if (selectedTab == 0) listOf(
                        ViewModeOption("list", "Liste", Icons.AutoMirrored.Filled.ViewList),
                        ViewModeOption("kanban", "Kanban", Icons.Default.ViewKanban)
                    ) else listOf(
                        ViewModeOption("timeline", "Chronologie", Icons.Default.Timeline),
                        ViewModeOption("list", "Liste", Icons.AutoMirrored.Filled.ViewList)
                    ),
                    selectedKey = if (selectedTab == 0) preferredTaskView else preferredApptView,
                    onSelect = { if (selectedTab == 0) onChangeTaskView(it) else onChangeApptView(it) }
                )
            }

            if (selectedTab == 0) {
                if (filteredTasks.isEmpty()) {
                    GuardEmptyState("Aucune tâche", "Créez et organisez vos actions prioritaires en liste ou tableau Kanban.", "Nouvelle tâche", onAction = { showTaskDialog = true })
                } else if (preferredTaskView == "kanban") {
                    val columns = listOf("À FAIRE", "EN COURS", "TERMINÉE")
                    LazyRow(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(columns) { statusCol ->
                            val colTasks = filteredTasks.filter { it.status == statusCol }
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.width(268.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(statusCol, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                        StatusBadge(colTasks.size.toString(), if (statusCol == "TERMINÉE") BadgeTone.SUCCESS else BadgeTone.PRIMARY)
                                    }
                                    if (colTasks.isEmpty()) {
                                        Text("Aucune tâche", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
                                    } else {
                                        colTasks.forEach { t ->
                                            GuardCard(onClick = { editingTask = t }) {
                                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                    if (t.assigneeName.isNotBlank()) {
                                                        Text(t.assigneeName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    }
                                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        StatusBadge(t.priority, when (t.priority) { "HAUTE" -> BadgeTone.ERROR; "NORMALE" -> BadgeTone.PRIMARY; else -> BadgeTone.NEUTRAL })
                                                        if (t.dueDateAt != null) StatusBadge(Formatters.expiryLabel(t.dueDateAt), BadgeTone.INFO)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(filteredTasks, key = { it.id }) { t ->
                            val isDone = t.status == "TERMINÉE"
                            GuardCard(onClick = { editingTask = t }) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    IconButton(onClick = {
                                        val nextStatus = if (isDone) "À FAIRE" else "TERMINÉE"
                                        onSaveTask(t.copy(status = nextStatus), false)
                                    }) {
                                        Icon(
                                            if (isDone) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                            contentDescription = "Basculer statut",
                                            tint = if (isDone) sem.success else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = t.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            textDecoration = if (isDone) TextDecoration.LineThrough else TextDecoration.None
                                        )
                                        if (t.assigneeName.isNotBlank()) {
                                            Text("Assignée à : ${t.assigneeName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            StatusBadge(t.priority, when (t.priority) { "HAUTE" -> BadgeTone.ERROR; "NORMALE" -> BadgeTone.PRIMARY; else -> BadgeTone.NEUTRAL })
                                            StatusBadge(t.status, if (isDone) BadgeTone.SUCCESS else BadgeTone.INFO)
                                            if (t.dueDateAt != null) StatusBadge(Formatters.expiryLabel(t.dueDateAt), BadgeTone.WARNING)
                                        }
                                    }
                                    IconButton(onClick = { deleteTaskCandidate = t }) {
                                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (filteredAppts.isEmpty()) {
                    GuardEmptyState("Agenda vide", "Planifiez vos réunions, visites techniques et rendez-vous clients avec date et heure précises.", "Planifier un RDV", onAction = { showApptDialog = true })
                } else {
                    val sortedAppts = filteredAppts.sortedBy { it.startsAt }
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(sortedAppts, key = { it.id }) { a ->
                            val conflict = a.id in overlappingIds
                            GuardCard(onClick = { editingAppt = a }) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(Formatters.formatDateTime(a.startsAt), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                            Text(a.title, style = MaterialTheme.typography.titleMedium)
                                        }
                                        if (conflict) StatusBadge("CONFLIT", BadgeTone.ERROR)
                                        else if (a.recurrence != "AUCUNE") StatusBadge(a.recurrence, BadgeTone.INFO)
                                        IconButton(onClick = { editingAppt = a }) {
                                            Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.cd_edit))
                                        }
                                        IconButton(onClick = { deleteApptCandidate = a }) {
                                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                    InfoRow("Lieu", a.location.ifBlank { "Non précisé" })
                                    InfoRow("Durée", "${a.durationMinutes} min")
                                    if (a.assignedEmployee.isNotBlank()) InfoRow("Responsable", a.assignedEmployee)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showTaskDialog || editingTask != null) {
        val current = editingTask
        TaskSmartFormDialog(
            initial = current,
            companyId = companyId,
            employeeOptions = employeeOptions,
            onDismiss = { showTaskDialog = false; editingTask = null },
            onSave = { onSaveTask(it, current == null); showTaskDialog = false; editingTask = null }
        )
    }

    if (showApptDialog || editingAppt != null) {
        val current = editingAppt
        AppointmentSmartFormDialog(
            initial = current,
            companyId = companyId,
            employeeOptions = employeeOptions,
            onDismiss = { showApptDialog = false; editingAppt = null },
            onSave = { onSaveAppointment(it, current == null); showApptDialog = false; editingAppt = null }
        )
    }

    deleteTaskCandidate?.let { t ->
        ConfirmDestructiveDialog("Supprimer la tâche ?", "« ${t.title} » ira dans la corbeille.", "Déplacer",
            { onDeleteTask(t); deleteTaskCandidate = null }, { deleteTaskCandidate = null })
    }
    deleteApptCandidate?.let { a ->
        ConfirmDestructiveDialog("Supprimer le rendez-vous ?", "« ${a.title} » ira dans la corbeille.", "Déplacer",
            { onDeleteAppointment(a); deleteApptCandidate = null }, { deleteApptCandidate = null })
    }
}

@Composable
private fun TaskSmartFormDialog(
    initial: TaskEntity?,
    companyId: String,
    employeeOptions: List<String>,
    onDismiss: () -> Unit,
    onSave: (TaskEntity) -> Unit
) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var desc by remember { mutableStateOf(initial?.description ?: "") }
    var assignee by remember { mutableStateOf(initial?.assigneeName?.ifBlank { "Non assigné" } ?: "Non assigné") }
    var priority by remember { mutableStateOf(initial?.priority ?: "NORMALE") }
    var status by remember { mutableStateOf(initial?.status ?: "À FAIRE") }
    var dueMs by remember { mutableStateOf(initial?.dueDateAt) }
    var showErrors by remember { mutableStateOf(false) }

    val errTitle = if (showErrors) FormValidators.required(title, "Titre de la tâche") else null
    val isDirty = title != (initial?.title ?: "") || desc != (initial?.description ?: "")

    SmartFormDialog(
        title = if (initial == null) "Nouvelle tâche" else "Modifier la tâche",
        subtitle = "Action opérationnelle suivie dans le Kanban",
        saveLabel = if (initial == null) "Ajouter la tâche" else "Enregistrer",
        isDirty = isDirty,
        errorBanner = if (showErrors && errTitle != null) errTitle else null,
        saveTestTag = "save_task_button",
        onDismiss = onDismiss,
        onSave = {
            showErrors = true
            if (FormValidators.required(title, "Titre") != null) return@SmartFormDialog
            onSave(
                TaskEntity(
                    id = initial?.id ?: Formatters.newUuid(),
                    companyId = companyId,
                    title = title.trim(),
                    description = desc.trim(),
                    assigneeName = if (assignee == "Non assigné") "" else assignee.trim(),
                    priority = priority,
                    status = status,
                    dueDateAt = dueMs,
                    version = initial?.version ?: 1
                )
            )
        }
    ) {
        FormSection(title = "Détails de la tâche", icon = Icons.Default.TaskAlt) {
            SmartTextField(title, { title = it }, "Titre", "Ex. Renouveler assurance camion #2", errorText = errTitle, required = true)
            SmartTextField(desc, { desc = it }, "Description", "Étapes, consignes ou résultat attendu...", singleLine = false, minLines = 3)
        }
        FormSection(title = "Planification & assignation", icon = Icons.Default.CalendarMonth) {
            SmartDropdownField("Employé assigné", assignee, employeeOptions, { assignee = it })
            SmartDatePickerField("Date d'échéance", dueMs, { dueMs = it })
            SmartSegmentedField("Priorité", listOf("HAUTE", "NORMALE", "BASSE"), priority) { priority = it }
            SmartSegmentedField("Statut", listOf("À FAIRE", "EN COURS", "TERMINÉE"), status) { status = it }
        }
    }
}

@Composable
private fun AppointmentSmartFormDialog(
    initial: AppointmentEntity?,
    companyId: String,
    employeeOptions: List<String>,
    onDismiss: () -> Unit,
    onSave: (AppointmentEntity) -> Unit
) {
    val calInit = remember(initial) {
        Calendar.getInstance().apply {
            timeInMillis = initial?.startsAt ?: (System.currentTimeMillis() + 86_400_000L)
        }
    }
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var location by remember { mutableStateOf(initial?.location ?: "") }
    var assignee by remember { mutableStateOf(initial?.assignedEmployee?.ifBlank { "Non assigné" } ?: "Non assigné") }
    var dateMs by remember { mutableStateOf<Long?>(calInit.timeInMillis) }
    var hour by remember { mutableIntStateOf(if (initial != null) calInit.get(Calendar.HOUR_OF_DAY) else 9) }
    var minute by remember { mutableIntStateOf(if (initial != null) calInit.get(Calendar.MINUTE) else 0) }
    var duration by remember { mutableStateOf((initial?.durationMinutes ?: 60).toString()) }
    var recurrence by remember { mutableStateOf(initial?.recurrence ?: "AUCUNE") }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }
    var showErrors by remember { mutableStateOf(false) }

    val errTitle = if (showErrors) FormValidators.required(title, "Objet du rendez-vous") else null
    val isDirty = title != (initial?.title ?: "") || location != (initial?.location ?: "") || notes != (initial?.notes ?: "")

    SmartFormDialog(
        title = if (initial == null) "Nouveau rendez-vous" else "Modifier le rendez-vous",
        subtitle = "Planification avec date, heure et détection de conflits",
        saveLabel = if (initial == null) "Planifier" else "Enregistrer",
        isDirty = isDirty,
        errorBanner = if (showErrors && errTitle != null) errTitle else null,
        saveTestTag = "save_appointment_button",
        onDismiss = onDismiss,
        onSave = {
            showErrors = true
            if (FormValidators.required(title, "Objet") != null) return@SmartFormDialog
            val combinedStart = combineDateAndTime(dateMs ?: (System.currentTimeMillis() + 86_400_000L), hour, minute)
            onSave(
                AppointmentEntity(
                    id = initial?.id ?: Formatters.newUuid(),
                    companyId = companyId,
                    title = title.trim(),
                    location = location.trim(),
                    assignedEmployee = if (assignee == "Non assigné") "" else assignee.trim(),
                    startsAt = combinedStart,
                    durationMinutes = FormValidators.parseIntOrDefault(duration.filter { it.isDigit() }, 60).coerceIn(15, 720),
                    recurrence = recurrence,
                    notes = notes.trim(),
                    version = initial?.version ?: 1
                )
            )
        }
    ) {
        FormSection(title = "Objet & lieu", icon = Icons.Default.CalendarMonth) {
            SmartTextField(title, { title = it }, "Objet du rendez-vous", "Ex. Visite chantier client", errorText = errTitle, required = true)
            SmartTextField(location, { location = it }, "Lieu / Salle / Lien", "Ex. Bureau direction / Alger Centre")
            SmartDropdownField("Responsable", assignee, employeeOptions, { assignee = it })
        }
        FormSection(title = "Date, heure & récurrence", icon = Icons.Default.Timeline) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmartDatePickerField("Date", dateMs, { dateMs = it }, required = true, modifier = Modifier.weight(1.3f))
                SmartTimePickerField("Heure", hour, minute, { h, m -> hour = h; minute = m }, modifier = Modifier.weight(0.9f))
            }
            SmartDropdownField("Durée", "$duration min", listOf("30 min", "45 min", "60 min", "90 min", "120 min", "180 min"), { duration = it.filter { ch -> ch.isDigit() }.ifBlank { "60" } })
            SmartSegmentedField("Récurrence", listOf("AUCUNE", "HEBDO", "MENSUEL"), recurrence) { recurrence = it }
            SmartTextField(notes, { notes = it }, "Notes de préparation", "Ordre du jour, documents à apporter...", singleLine = false, minLines = 3)
        }
    }
}
