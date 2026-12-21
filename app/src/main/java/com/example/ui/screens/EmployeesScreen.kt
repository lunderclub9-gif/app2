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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.EmployeeEntity
import com.example.ui.components.AvatarInitials
import com.example.ui.components.BadgeTone
import com.example.ui.components.ConfirmDestructiveDialog
import com.example.ui.components.GuardCard
import com.example.ui.components.GuardEmptyState
import com.example.ui.components.GuardSearchBar
import com.example.ui.components.ModuleTopHeader
import com.example.ui.components.StatusBadge
import com.example.util.Formatters

@Composable
fun EmployeesScreen(
    companyId: String,
    employees: List<EmployeeEntity>,
    onBack: () -> Unit,
    onSave: (EmployeeEntity, Boolean) -> Unit,
    onMoveToTrash: (EmployeeEntity) -> Unit
) {
    BackHandler(onBack = onBack)

    var searchQuery by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("TOUS") }
    var editingEmployee by remember { mutableStateOf<EmployeeEntity?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var deleteCandidate by remember { mutableStateOf<EmployeeEntity?>(null) }

    val filtered = remember(employees, searchQuery, statusFilter) {
        employees.filter { emp ->
            val matchesStatus = statusFilter == "TOUS" || emp.status == statusFilter
            val q = searchQuery.trim().lowercase()
            val matchesQuery = q.isEmpty() || emp.fullName.lowercase().contains(q) ||
                emp.jobTitle.lowercase().contains(q) || emp.department.lowercase().contains(q)
            matchesStatus && matchesQuery
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreateDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("add_employee_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.cd_add))
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            ModuleTopHeader(
                title = "Employés",
                subtitle = "${employees.size} dossier(s) actif(s)",
                onBack = onBack
            )
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GuardSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "Rechercher nom, poste, département..."
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("TOUS", "ACTIF", "CONGÉ", "INACTIF")) { st ->
                        FilterChip(
                            selected = statusFilter == st,
                            onClick = { statusFilter = st },
                            label = { Text(st) }
                        )
                    }
                }
            }
            if (filtered.isEmpty()) {
                GuardEmptyState(
                    title = "Aucun employé trouvé",
                    message = "Ajoutez vos collaborateurs pour centraliser leurs postes, contrats et échéances de documents.",
                    actionLabel = "Ajouter un employé",
                    onAction = { showCreateDialog = true }
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filtered, key = { it.id }) { emp ->
                        GuardCard(onClick = { editingEmployee = emp }) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                AvatarInitials(name = emp.fullName)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = emp.fullName,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${emp.jobTitle} • ${emp.department}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        StatusBadge(
                                            text = emp.status,
                                            tone = when (emp.status) {
                                                "ACTIF" -> BadgeTone.SUCCESS
                                                "CONGÉ" -> BadgeTone.WARNING
                                                else -> BadgeTone.NEUTRAL
                                            }
                                        )
                                        StatusBadge(text = emp.contractType, tone = BadgeTone.PRIMARY)
                                        val days = Formatters.daysUntil(emp.documentExpiryAt)
                                        if (days != null && days <= 30) {
                                            StatusBadge(
                                                text = Formatters.expiryLabel(emp.documentExpiryAt),
                                                tone = if (days <= 7) BadgeTone.ERROR else BadgeTone.WARNING
                                            )
                                        }
                                    }
                                }
                                Column {
                                    IconButton(onClick = { editingEmployee = emp }) {
                                        Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.cd_edit))
                                    }
                                    IconButton(onClick = { deleteCandidate = emp }) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = stringResource(R.string.cd_delete),
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog || editingEmployee != null) {
        val current = editingEmployee
        EmployeeFormDialog(
            initial = current,
            companyId = companyId,
            onDismiss = { showCreateDialog = false; editingEmployee = null },
            onConfirm = { entity ->
                onSave(entity, current == null)
                showCreateDialog = false
                editingEmployee = null
            }
        )
    }

    deleteCandidate?.let { emp ->
        ConfirmDestructiveDialog(
            title = "Mettre à la corbeille ?",
            message = "Le dossier de « ${emp.fullName} » pourra être restauré depuis la corbeille.",
            confirmLabel = "Déplacer",
            onConfirm = { onMoveToTrash(emp); deleteCandidate = null },
            onDismiss = { deleteCandidate = null }
        )
    }
}

@Composable
private fun EmployeeFormDialog(
    initial: EmployeeEntity?,
    companyId: String,
    onDismiss: () -> Unit,
    onConfirm: (EmployeeEntity) -> Unit
) {
    var fullName by remember { mutableStateOf(initial?.fullName ?: "") }
    var jobTitle by remember { mutableStateOf(initial?.jobTitle ?: "") }
    var department by remember { mutableStateOf(initial?.department ?: "Opérations") }
    var phone by remember { mutableStateOf(initial?.phone ?: "") }
    var email by remember { mutableStateOf(initial?.email ?: "") }
    var contractType by remember { mutableStateOf(initial?.contractType ?: "CDI") }
    var status by remember { mutableStateOf(initial?.status ?: "ACTIF") }
    var expiryText by remember { mutableStateOf(initial?.documentExpiryAt?.let { Formatters.formatDate(it) } ?: "") }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(if (initial == null) "Nouvel employé" else "Modifier l'employé") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(fullName, { fullName = it }, label = { Text("Nom complet *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(jobTitle, { jobTitle = it }, label = { Text("Poste *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(department, { department = it }, label = { Text("Département") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(phone, { phone = it }, label = { Text("Téléphone") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(email, { email = it }, label = { Text("E-mail") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(expiryText, { expiryText = it }, label = { Text("Expiration document (JJ/MM/AAAA)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("CDI", "CDD", "STAGE").forEach { ct ->
                        FilterChip(selected = contractType == ct, onClick = { contractType = ct }, label = { Text(ct) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ACTIF", "CONGÉ", "INACTIF").forEach { st ->
                        FilterChip(selected = status == st, onClick = { status = st }, label = { Text(st) })
                    }
                }
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            }
        },
        confirmButton = {
            Button(
                enabled = fullName.isNotBlank() && jobTitle.isNotBlank(),
                onClick = {
                    val saved = EmployeeEntity(
                        id = initial?.id ?: Formatters.newUuid(),
                        companyId = companyId,
                        fullName = fullName.trim(),
                        jobTitle = jobTitle.trim(),
                        department = department.trim().ifBlank { "Opérations" },
                        phone = phone.trim(),
                        email = email.trim(),
                        contractType = contractType,
                        status = status,
                        documentExpiryAt = Formatters.parseFrenchOrIsoDate(expiryText),
                        notes = notes.trim(),
                        version = initial?.version ?: 1
                    )
                    onConfirm(saved)
                }
            ) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } }
    )
}
