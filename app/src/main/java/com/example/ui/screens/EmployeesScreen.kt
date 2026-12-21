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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.example.data.local.DocAttachmentEntity
import com.example.data.local.EmployeeEntity
import com.example.data.local.TaskEntity
import com.example.ui.components.AvatarInitials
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

private val employeeDepartments = listOf("Direction", "Opérations", "Ressources humaines", "Finance & Comptabilité", "Logistique", "Technique / Maintenance", "Commercial", "Informatique")

@Composable
fun EmployeesScreen(
    companyId: String,
    currency: String = "DZD",
    employees: List<EmployeeEntity>,
    tasks: List<TaskEntity> = emptyList(),
    documents: List<DocAttachmentEntity> = emptyList(),
    preferredView: String = "cards",
    onChangeView: (String) -> Unit = {},
    onBack: () -> Unit,
    onSave: (EmployeeEntity, Boolean) -> Unit,
    onMoveToTrash: (EmployeeEntity) -> Unit
) {
    BackHandler(onBack = onBack)

    var searchQuery by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("TOUS") }
    var viewingEmployee by remember { mutableStateOf<EmployeeEntity?>(null) }
    var editingEmployee by remember { mutableStateOf<EmployeeEntity?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var deleteCandidate by remember { mutableStateOf<EmployeeEntity?>(null) }

    val filtered = remember(employees, searchQuery, statusFilter) {
        employees.filter { emp ->
            val matchesStatus = statusFilter == "TOUS" || emp.status == statusFilter
            val q = searchQuery.trim().lowercase()
            val matchesQuery = q.isEmpty() || emp.fullName.lowercase().contains(q) ||
                emp.jobTitle.lowercase().contains(q) || emp.department.lowercase().contains(q) ||
                emp.phone.lowercase().contains(q) || emp.email.lowercase().contains(q)
            matchesStatus && matchesQuery
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreateDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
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
                title = "Employés & RH",
                subtitle = "${employees.size} dossier(s) • ${employees.count { it.status == "ACTIF" }} actif(s)",
                onBack = onBack
            )
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GuardSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "Rechercher nom, poste, téléphone, département..."
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(listOf("TOUS", "ACTIF", "CONGÉ", "INACTIF")) { st ->
                            FilterChip(
                                selected = statusFilter == st,
                                onClick = { statusFilter = st },
                                label = { Text(st) }
                            )
                        }
                    }
                }
                UniversalViewSwitcher(
                    options = listOf(
                        ViewModeOption("cards", "Cartes", Icons.Default.GridView),
                        ViewModeOption("list", "Liste compacte", Icons.AutoMirrored.Filled.ViewList)
                    ),
                    selectedKey = preferredView,
                    onSelect = onChangeView
                )
            }
            if (filtered.isEmpty()) {
                GuardEmptyState(
                    title = "Aucun employé trouvé",
                    message = "Ajoutez vos collaborateurs via le formulaire guidé pour centraliser coordonnées, salaires, tâches et échéances.",
                    actionLabel = "Ajouter un employé",
                    onAction = { showCreateDialog = true }
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(if (preferredView == "list") 6.dp else 10.dp)
                ) {
                    items(filtered, key = { it.id }) { emp ->
                        val meta = remember(emp.notes) { StructuredMeta.parse(emp.notes).fields }
                        if (preferredView == "list") {
                            GuardCard(onClick = { viewingEmployee = emp }) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    AvatarInitials(name = emp.fullName)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(emp.fullName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${emp.jobTitle} • ${emp.department}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    StatusBadge(
                                        text = emp.status,
                                        tone = when (emp.status) {
                                            "ACTIF" -> BadgeTone.SUCCESS
                                            "CONGÉ" -> BadgeTone.WARNING
                                            else -> BadgeTone.NEUTRAL
                                        }
                                    )
                                }
                            }
                        } else {
                            GuardCard(onClick = { viewingEmployee = emp }) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        AvatarInitials(name = emp.fullName)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(emp.fullName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${emp.jobTitle} • ${emp.department}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        IconButton(onClick = { editingEmployee = emp }) {
                                            Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.cd_edit))
                                        }
                                        IconButton(onClick = { deleteCandidate = emp }) {
                                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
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
                                    if (emp.phone.isNotBlank() || emp.email.isNotBlank()) {
                                        InfoRow("Contact", listOf(emp.phone, emp.email).filter { it.isNotBlank() }.joinToString(" • "))
                                    }
                                    meta["salaire"]?.let { sal ->
                                        InfoRow("Salaire mensuel", "${sal} $currency")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    viewingEmployee?.let { emp ->
        EmployeeDetailView(
            employee = emp,
            currency = currency,
            assignedTasks = tasks.filter { it.assigneeName.equals(emp.fullName, ignoreCase = true) },
            relatedDocs = documents.filter { it.linkedEntityName.equals(emp.fullName, ignoreCase = true) },
            onEdit = { viewingEmployee = null; editingEmployee = emp },
            onDelete = { viewingEmployee = null; deleteCandidate = emp },
            onDismiss = { viewingEmployee = null }
        )
    }

    if (showCreateDialog || editingEmployee != null) {
        val current = editingEmployee
        EmployeeSmartFormDialog(
            initial = current,
            companyId = companyId,
            currency = currency,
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
            message = "Le dossier de « ${emp.fullName} » sera déplacé vers la corbeille et pourra être restauré.",
            confirmLabel = "Déplacer",
            onConfirm = { onMoveToTrash(emp); deleteCandidate = null },
            onDismiss = { deleteCandidate = null }
        )
    }
}

@Composable
private fun EmployeeDetailView(
    employee: EmployeeEntity,
    currency: String,
    assignedTasks: List<TaskEntity>,
    relatedDocs: List<DocAttachmentEntity>,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val parsed = remember(employee.notes) { StructuredMeta.parse(employee.notes) }
    val (first, last) = remember(employee.fullName) { StructuredMeta.splitFullName(employee.fullName) }

    RecordDetailDialog(
        title = employee.fullName,
        subtitle = "${employee.jobTitle} • ${employee.department}",
        badgeText = employee.status,
        badgeTone = when (employee.status) {
            "ACTIF" -> BadgeTone.SUCCESS
            "CONGÉ" -> BadgeTone.WARNING
            else -> BadgeTone.NEUTRAL
        },
        onEdit = onEdit,
        onDelete = onDelete,
        onDismiss = onDismiss
    ) {
        FormSection(title = "Informations personnelles", icon = Icons.Default.Person) {
            InfoRow("Prénom", first.ifBlank { "—" })
            InfoRow("Nom", last.ifBlank { "—" })
            InfoRow("Téléphone", employee.phone.ifBlank { "—" })
            InfoRow("E-mail", employee.email.ifBlank { "—" })
            InfoRow("Adresse", parsed.fields["adresse"] ?: "—")
        }
        FormSection(title = "Informations d'emploi", icon = Icons.Default.Work) {
            InfoRow("Poste", employee.jobTitle)
            InfoRow("Département", employee.department)
            InfoRow("Type de contrat", employee.contractType)
            InfoRow("Date d'embauche", parsed.fields["embauche"] ?: "—")
            InfoRow("Salaire mensuel", parsed.fields["salaire"]?.let { "$it $currency" } ?: "—")
            InfoRow("Expiration document", Formatters.expiryLabel(employee.documentExpiryAt))
        }
        FormSection(title = "Tâches assignées (${assignedTasks.size})", icon = Icons.Default.TaskAlt) {
            if (assignedTasks.isEmpty()) {
                Text("Aucune tâche assignée à cet employé.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                assignedTasks.forEach { t ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(t.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        StatusBadge(t.status, if (t.status == "TERMINÉE") BadgeTone.SUCCESS else BadgeTone.PRIMARY)
                    }
                }
            }
        }
        FormSection(title = "Documents liés (${relatedDocs.size})", icon = Icons.Default.Description) {
            if (relatedDocs.isEmpty()) {
                Text("Aucun document rattaché. Importez un fichier dans Contrats & Documents.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                relatedDocs.forEach { d ->
                    InfoRow(d.title, "${d.fileType} • ${Formatters.formatFileSize(d.sizeBytes)}")
                }
            }
        }
        if (parsed.freeText.isNotBlank()) {
            FormSection(title = "Notes", icon = Icons.AutoMirrored.Filled.Notes) {
                Text(parsed.freeText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun EmployeeSmartFormDialog(
    initial: EmployeeEntity?,
    companyId: String,
    currency: String,
    onDismiss: () -> Unit,
    onConfirm: (EmployeeEntity) -> Unit
) {
    val parsed = remember(initial) { StructuredMeta.parse(initial?.notes ?: "") }
    val (initFirst, initLast) = remember(initial) { StructuredMeta.splitFullName(initial?.fullName ?: "") }

    var firstName by remember { mutableStateOf(initFirst) }
    var lastName by remember { mutableStateOf(initLast) }
    var jobTitle by remember { mutableStateOf(initial?.jobTitle ?: "") }
    var department by remember { mutableStateOf(initial?.department ?: "Opérations") }
    var phone by remember { mutableStateOf(initial?.phone ?: "") }
    var email by remember { mutableStateOf(initial?.email ?: "") }
    var address by remember { mutableStateOf(parsed.fields["adresse"] ?: "") }
    var hireDateMs by remember { mutableStateOf(parsed.fields["embauche"]?.let { Formatters.parseFrenchOrIsoDate(it) }) }
    var salary by remember { mutableStateOf(parsed.fields["salaire"] ?: "") }
    var contractType by remember { mutableStateOf(initial?.contractType ?: "CDI") }
    var status by remember { mutableStateOf(initial?.status ?: "ACTIF") }
    var docExpiryMs by remember { mutableStateOf(initial?.documentExpiryAt) }
    var notes by remember { mutableStateOf(parsed.freeText) }

    var showErrors by remember { mutableStateOf(false) }

    val errFirst = if (showErrors) FormValidators.required(firstName, "Prénom") else null
    val errJob = if (showErrors) FormValidators.required(jobTitle, "Poste") else null
    val errPhone = if (showErrors) FormValidators.phone(phone) else null
    val errEmail = if (showErrors) FormValidators.email(email) else null
    val errSalary = if (showErrors) FormValidators.nonNegativeDecimal(salary, "Salaire") else null

    val isDirty = firstName != initFirst || lastName != initLast ||
        jobTitle != (initial?.jobTitle ?: "") ||
        phone != (initial?.phone ?: "") ||
        email != (initial?.email ?: "") ||
        notes != parsed.freeText ||
        salary != (parsed.fields["salaire"] ?: "") ||
        address != (parsed.fields["adresse"] ?: "")

    val errorBanner = if (showErrors && listOf(errFirst, errJob, errPhone, errEmail, errSalary).any { it != null }) {
        "Veuillez corriger les champs signalés en rouge avant d'enregistrer."
    } else null

    SmartFormDialog(
        title = if (initial == null) "Nouvel employé" else "Modifier ${initial.fullName}",
        subtitle = "Fiche RH complète enregistrée localement",
        saveLabel = if (initial == null) "Ajouter l'employé" else "Enregistrer",
        isDirty = isDirty,
        errorBanner = errorBanner,
        saveTestTag = "save_employee_button",
        onDismiss = onDismiss,
        onSave = {
            showErrors = true
            val valid = listOf(
                FormValidators.required(firstName, "Prénom"),
                FormValidators.required(jobTitle, "Poste"),
                FormValidators.phone(phone),
                FormValidators.email(email),
                FormValidators.nonNegativeDecimal(salary, "Salaire")
            ).all { it == null }
            if (!valid) return@SmartFormDialog

            val combinedName = listOf(firstName.trim(), lastName.trim()).filter { it.isNotBlank() }.joinToString(" ")
            val encodedNotes = StructuredMeta.encode(
                notes,
                mapOf(
                    "adresse" to address.trim(),
                    "embauche" to (hireDateMs?.let { Formatters.formatDate(it) } ?: ""),
                    "salaire" to salary.trim()
                )
            )
            onConfirm(
                EmployeeEntity(
                    id = initial?.id ?: Formatters.newUuid(),
                    companyId = companyId,
                    fullName = combinedName,
                    jobTitle = jobTitle.trim(),
                    department = department.trim().ifBlank { "Opérations" },
                    phone = phone.trim(),
                    email = email.trim(),
                    contractType = contractType,
                    status = status,
                    documentExpiryAt = docExpiryMs,
                    notes = encodedNotes,
                    version = initial?.version ?: 1
                )
            )
        }
    ) {
        FormSection(title = "Identité & coordonnées", icon = Icons.Default.Person) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmartTextField(firstName, { firstName = it }, "Prénom", "Ex. Karim", errorText = errFirst, required = true, modifier = Modifier.weight(1f), testTag = "emp_first_name")
                SmartTextField(lastName, { lastName = it }, "Nom", "Ex. Benali", modifier = Modifier.weight(1f), testTag = "emp_last_name")
            }
            SmartTextField(phone, { phone = it }, "Téléphone", "+213 550 12 34 56", errorText = errPhone, keyboardType = KeyboardType.Phone, leadingIcon = Icons.Default.Phone)
            SmartTextField(email, { email = it }, "Adresse e-mail", "k.benali@entreprise.dz", errorText = errEmail, keyboardType = KeyboardType.Email, leadingIcon = Icons.Default.Email)
            SmartTextField(address, { address = it }, "Adresse postale", "Rue, commune, wilaya", singleLine = false, minLines = 2)
        }
        FormSection(title = "Emploi & rémunération", icon = Icons.Default.Badge) {
            SmartTextField(jobTitle, { jobTitle = it }, "Poste / Fonction", "Ex. Technicien maintenance", errorText = errJob, required = true, testTag = "emp_job_title")
            SmartDropdownField("Département", department, employeeDepartments, { department = it }, allowCustom = true)
            SmartSegmentedField("Type de contrat", listOf("CDI", "CDD", "STAGE", "PRESTATAIRE"), contractType) { contractType = it }
            SmartSegmentedField("Statut", listOf("ACTIF", "CONGÉ", "INACTIF"), status) { status = it }
            SmartDatePickerField("Date d'embauche", hireDateMs, { hireDateMs = it })
            SmartTextField(salary, { salary = it }, "Salaire mensuel", "Ex. 65000", errorText = errSalary, keyboardType = KeyboardType.Decimal, trailingSuffix = currency)
        }
        FormSection(title = "Échéances & notes", icon = Icons.AutoMirrored.Filled.Notes) {
            SmartDatePickerField("Expiration pièce / habilitation", docExpiryMs, { docExpiryMs = it }, helperText = "Alerte automatique 30 jours avant expiration")
            SmartTextField(notes, { notes = it }, "Notes internes", "Observations, compétences, permets...", singleLine = false, minLines = 3)
        }
    }
}
