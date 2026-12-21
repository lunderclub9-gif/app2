package com.example.ui.screens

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.TaskAlt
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AppointmentEntity
import com.example.data.local.TaskEntity
import com.example.ui.components.BadgeTone
import com.example.ui.components.ConfirmDestructiveDialog
import com.example.ui.components.GuardCard
import com.example.ui.components.GuardEmptyState
import com.example.ui.components.InfoRow
import com.example.ui.components.ModuleTopHeader
import com.example.ui.components.StatusBadge
import com.example.ui.theme.LocalSemanticColors
import com.example.util.Formatters

@Composable
fun OperationsScreen(
    companyId: String,
    tasks: List<TaskEntity>,
    appointments: List<AppointmentEntity>,
    onSaveTask: (TaskEntity, Boolean) -> Unit,
    onDeleteTask: (TaskEntity) -> Unit,
    onSaveAppointment: (AppointmentEntity, Boolean) -> Unit,
    onDeleteAppointment: (AppointmentEntity) -> Unit
) {
    val sem = LocalSemanticColors.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var showTaskDialog by remember { mutableStateOf(false) }
    var showApptDialog by remember { mutableStateOf(false) }
    var deleteTaskCandidate by remember { mutableStateOf<TaskEntity?>(null) }
    var deleteApptCandidate by remember { mutableStateOf<AppointmentEntity?>(null) }

    // Détection simple de chevauchements d'agenda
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

            if (selectedTab == 0) {
                if (tasks.isEmpty()) {
                    GuardEmptyState("Aucune tâche", "Créez et suivez vos actions prioritaires hors ligne.", "Nouvelle tâche", onAction = { showTaskDialog = true })
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(tasks, key = { it.id }) { t ->
                            val isDone = t.status == "TERMINÉE"
                            GuardCard {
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
                                        if (t.description.isNotBlank()) {
                                            Text(t.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            StatusBadge(
                                                t.priority,
                                                when (t.priority) {
                                                    "HAUTE" -> BadgeTone.ERROR
                                                    "NORMALE" -> BadgeTone.PRIMARY
                                                    else -> BadgeTone.NEUTRAL
                                                }
                                            )
                                            if (t.dueDateAt != null) {
                                                StatusBadge(Formatters.expiryLabel(t.dueDateAt), BadgeTone.INFO)
                                            }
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
                if (appointments.isEmpty()) {
                    GuardEmptyState("Agenda vide", "Planifiez vos réunions, visites techniques et rendez-vous clients.", "Planifier un RDV", onAction = { showApptDialog = true })
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(appointments, key = { it.id }) { a ->
                            val conflict = a.id in overlappingIds
                            GuardCard {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(a.title, style = MaterialTheme.typography.titleMedium)
                                            Text(Formatters.formatDateTime(a.startsAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                        }
                                        if (conflict) {
                                            StatusBadge("CONFLIT", BadgeTone.ERROR)
                                        } else if (a.recurrence != "AUCUNE") {
                                            StatusBadge(a.recurrence, BadgeTone.INFO)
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

    if (showTaskDialog) {
        var title by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        var assignee by remember { mutableStateOf("") }
        var priority by remember { mutableStateOf("NORMALE") }
        var due by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showTaskDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Nouvelle tâche") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it }, label = { Text("Titre *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(desc, { desc = it }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                    OutlinedTextField(assignee, { assignee = it }, label = { Text("Assignée à") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(due, { due = it }, label = { Text("Échéance (JJ/MM/AAAA)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("HAUTE", "NORMALE", "BASSE").forEach { p ->
                            FilterChip(selected = priority == p, onClick = { priority = p }, label = { Text(p) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = title.isNotBlank(), onClick = {
                    onSaveTask(
                        TaskEntity(Formatters.newUuid(), companyId, title.trim(), desc.trim(), assignee.trim(), priority, "À FAIRE", Formatters.parseFrenchOrIsoDate(due)),
                        true
                    )
                    showTaskDialog = false
                }) { Text("Ajouter") }
            },
            dismissButton = { TextButton(onClick = { showTaskDialog = false }) { Text("Annuler") } }
        )
    }

    if (showApptDialog) {
        var title by remember { mutableStateOf("") }
        var location by remember { mutableStateOf("") }
        var dateText by remember { mutableStateOf(Formatters.formatDate(System.currentTimeMillis() + 86_400_000L)) }
        var recurrence by remember { mutableStateOf("AUCUNE") }
        AlertDialog(
            onDismissRequest = { showApptDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Nouveau rendez-vous") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it }, label = { Text("Objet *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(location, { location = it }, label = { Text("Lieu") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(dateText, { dateText = it }, label = { Text("Date (JJ/MM/AAAA)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("AUCUNE", "HEBDO", "MENSUEL").forEach { r ->
                            FilterChip(selected = recurrence == r, onClick = { recurrence = r }, label = { Text(r) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = title.isNotBlank(), onClick = {
                    val ts = Formatters.parseFrenchOrIsoDate(dateText) ?: (System.currentTimeMillis() + 86_400_000L)
                    onSaveAppointment(
                        AppointmentEntity(Formatters.newUuid(), companyId, title.trim(), location.trim(), "", ts + 9 * 3600_000L, 60, recurrence),
                        true
                    )
                    showApptDialog = false
                }) { Text("Planifier") }
            },
            dismissButton = { TextButton(onClick = { showApptDialog = false }) { Text("Annuler") } }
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
