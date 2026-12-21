package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.ContractEntity
import com.example.data.local.DocAttachmentEntity
import com.example.data.local.EmployeeEntity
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
import com.example.ui.components.SmartDatePickerField
import com.example.ui.components.SmartDropdownField
import com.example.ui.components.SmartFormDialog
import com.example.ui.components.SmartSegmentedField
import com.example.ui.components.SmartSwitchField
import com.example.ui.components.SmartTextField
import com.example.ui.components.StatusBadge
import com.example.ui.components.UniversalViewSwitcher
import com.example.ui.components.ViewModeOption
import com.example.ui.theme.LocalSemanticColors
import com.example.util.FormValidators
import com.example.util.Formatters
import com.example.util.StructuredMeta

private val docCategories = listOf("Administratif", "RH", "Flotte", "Contrat", "Facturation", "Sécurité", "Technique")

@Composable
fun ContractsDocumentsScreen(
    companyId: String,
    currency: String,
    contracts: List<ContractEntity>,
    documents: List<DocAttachmentEntity>,
    employees: List<EmployeeEntity> = emptyList(),
    preferredContractView: String = "cards",
    preferredDocView: String = "list",
    onChangeContractView: (String) -> Unit = {},
    onChangeDocView: (String) -> Unit = {},
    onBack: () -> Unit,
    onSaveContract: (ContractEntity, Boolean) -> Unit,
    onDeleteContract: (ContractEntity) -> Unit,
    onImportDocument: (title: String, category: String, linkedType: String, linkedName: String, uri: Uri) -> Unit,
    onVerifyDocument: (DocAttachmentEntity) -> Unit,
    onDeleteDocument: (DocAttachmentEntity) -> Unit
) {
    BackHandler(onBack = onBack)
    val sem = LocalSemanticColors.current

    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var viewingContract by remember { mutableStateOf<ContractEntity?>(null) }
    var editingContract by remember { mutableStateOf<ContractEntity?>(null) }
    var showContractDialog by remember { mutableStateOf(false) }
    var deleteContractCandidate by remember { mutableStateOf<ContractEntity?>(null) }
    var viewingDoc by remember { mutableStateOf<DocAttachmentEntity?>(null) }
    var deleteDocCandidate by remember { mutableStateOf<DocAttachmentEntity?>(null) }
    var showDocMetaDialog by remember { mutableStateOf<Uri?>(null) }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) showDocMetaDialog = uri
    }

    val filteredContracts = remember(contracts, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) contracts else contracts.filter {
            it.title.lowercase().contains(q) || it.partyName.lowercase().contains(q) || it.contractType.lowercase().contains(q)
        }
    }
    val filteredDocs = remember(documents, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) documents else documents.filter {
            it.title.lowercase().contains(q) || it.fileName.lowercase().contains(q) ||
                it.category.lowercase().contains(q) || it.linkedEntityName.lowercase().contains(q)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (selectedTab == 0) showContractDialog = true
                    else documentPicker.launch(arrayOf("*/*"))
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("add_contract_doc_fab")
            ) {
                Icon(if (selectedTab == 0) Icons.Default.Add else Icons.Default.AttachFile, contentDescription = stringResource(R.string.cd_add))
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            ModuleTopHeader(
                title = "Contrats & Documents",
                subtitle = "Échéances contractuelles & coffre vérifié SHA-256",
                onBack = onBack
            )
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Contrats (${contracts.size})") }, icon = { Icon(Icons.Default.Description, contentDescription = null) })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Documents (${documents.size})") }, icon = { Icon(Icons.Default.FolderShared, contentDescription = null) })
            }

            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GuardSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = if (selectedTab == 0) "Rechercher intitulé, client, fournisseur..." else "Rechercher document, catégorie, lien..."
                )
                UniversalViewSwitcher(
                    options = if (selectedTab == 0) listOf(
                        ViewModeOption("cards", "Cartes", Icons.Default.GridView),
                        ViewModeOption("list", "Liste compacte", Icons.AutoMirrored.Filled.ViewList)
                    ) else listOf(
                        ViewModeOption("list", "Liste", Icons.AutoMirrored.Filled.ViewList),
                        ViewModeOption("grid", "Grille", Icons.Default.GridView)
                    ),
                    selectedKey = if (selectedTab == 0) preferredContractView else preferredDocView,
                    onSelect = { if (selectedTab == 0) onChangeContractView(it) else onChangeDocView(it) }
                )
            }

            if (selectedTab == 0) {
                if (filteredContracts.isEmpty()) {
                    GuardEmptyState("Aucun contrat", "Suivez vos contrats clients, fournisseurs et employés avec frise de durée et alertes d'expiration.", "Nouveau contrat", onAction = { showContractDialog = true })
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(if (preferredContractView == "list") 6.dp else 10.dp)
                    ) {
                        items(filteredContracts, key = { it.id }) { c ->
                            val days = Formatters.daysUntil(c.endDateAt)
                            val meta = remember(c.notes) { StructuredMeta.parse(c.notes).fields }
                            val durationProgress = if (c.endDateAt != null && c.endDateAt > c.startDateAt) {
                                val elapsed = (System.currentTimeMillis() - c.startDateAt).toFloat()
                                (elapsed / (c.endDateAt - c.startDateAt).toFloat()).coerceIn(0f, 1f)
                            } else 0f
                            val statusText = if (days != null && days < 0) "EXPIRÉ" else if (days != null && days <= 30) "EXPIRANT" else c.status
                            val statusTone = if (days != null && days < 0) BadgeTone.ERROR else if (days != null && days <= 30) BadgeTone.WARNING else BadgeTone.SUCCESS

                            if (preferredContractView == "list") {
                                GuardCard(onClick = { viewingContract = c }) {
                                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(c.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${c.contractType} • ${c.partyName} • ${Formatters.formatCurrency(c.valueAmount, currency)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        StatusBadge(statusText, statusTone)
                                    }
                                }
                            } else {
                                GuardCard(onClick = { viewingContract = c }) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                meta["reference"]?.let { ref ->
                                                    Text(ref, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                                }
                                                Text(c.title, style = MaterialTheme.typography.titleMedium)
                                                Text("${c.contractType} • ${c.partyName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            IconButton(onClick = { editingContract = c }) {
                                                Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.cd_edit))
                                            }
                                            IconButton(onClick = { deleteContractCandidate = c }) {
                                                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            StatusBadge(statusText, statusTone)
                                            if (c.autoRenew) StatusBadge("Renouv. auto", BadgeTone.INFO)
                                        }
                                        if (c.endDateAt != null) {
                                            ProgressMetricBar(
                                                progress = durationProgress,
                                                color = when {
                                                    days != null && days < 0 -> MaterialTheme.colorScheme.error
                                                    days != null && days <= 30 -> sem.warning
                                                    else -> sem.success
                                                },
                                                label = "Début : ${Formatters.formatDate(c.startDateAt)}",
                                                trailing = "Échéance : ${Formatters.expiryLabel(c.endDateAt)}"
                                            )
                                        }
                                        InfoRow("Valeur", Formatters.formatCurrency(c.valueAmount, currency))
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (filteredDocs.isEmpty()) {
                    GuardEmptyState(
                        title = "Coffre documentaire vide",
                        message = "Importez des fichiers PDF, images ou Office (contrôlés par octets magiques, max 15 Mo, empreinte SHA-256).",
                        actionLabel = "Importer un fichier",
                        onAction = { documentPicker.launch(arrayOf("*/*")) }
                    )
                } else if (preferredDocView == "grid") {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 156.dp),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(filteredDocs, key = { it.id }) { doc ->
                            GuardCard(onClick = { viewingDoc = doc }) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(sem.infoContainer),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Default.Description, contentDescription = null, tint = sem.info, modifier = Modifier.size(18.dp))
                                        }
                                        StatusBadge(doc.fileType, BadgeTone.INFO)
                                    }
                                    Text(doc.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text("${doc.category} • ${Formatters.formatFileSize(doc.sizeBytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredDocs, key = { it.id }) { doc ->
                            GuardCard(onClick = { viewingDoc = doc }) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(sem.infoContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Description, contentDescription = null, tint = sem.info, modifier = Modifier.size(20.dp))
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(doc.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${doc.category} • ${Formatters.formatFileSize(doc.sizeBytes)}${if (doc.linkedEntityName.isNotBlank()) " • ${doc.linkedEntityName}" else ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(onClick = { onVerifyDocument(doc) }) {
                                        Icon(Icons.Default.VerifiedUser, contentDescription = "Vérifier SHA-256", tint = MaterialTheme.colorScheme.primary)
                                    }
                                    IconButton(onClick = { deleteDocCandidate = doc }) {
                                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    viewingContract?.let { c ->
        val parsed = remember(c.notes) { StructuredMeta.parse(c.notes) }
        val days = Formatters.daysUntil(c.endDateAt)
        RecordDetailDialog(
            title = c.title,
            subtitle = "${c.contractType} • ${c.partyName}",
            badgeText = if (days != null && days < 0) "EXPIRÉ" else c.status,
            badgeTone = if (days != null && days < 0) BadgeTone.ERROR else BadgeTone.SUCCESS,
            onEdit = { viewingContract = null; editingContract = c },
            onDelete = { viewingContract = null; deleteContractCandidate = c },
            onDismiss = { viewingContract = null }
        ) {
            FormSection(title = "Détails du contrat", icon = Icons.Default.Description) {
                InfoRow("Référence", parsed.fields["reference"] ?: "—", mono = true)
                InfoRow("Type", c.contractType)
                InfoRow("Partie associée", c.partyName)
                InfoRow("Date de début", Formatters.formatDate(c.startDateAt))
                InfoRow("Date de fin", Formatters.expiryLabel(c.endDateAt))
                InfoRow("Valeur", Formatters.formatCurrency(c.valueAmount, currency))
                InfoRow("Conditions paiement", parsed.fields["paiement"] ?: "—")
                InfoRow("Renouvellement auto", if (c.autoRenew) "Oui" else "Non")
            }
            if (parsed.freeText.isNotBlank()) {
                FormSection(title = "Notes", icon = Icons.AutoMirrored.Filled.Notes) {
                    Text(parsed.freeText, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    viewingDoc?.let { doc ->
        RecordDetailDialog(
            title = doc.title,
            subtitle = doc.fileName,
            badgeText = doc.fileType,
            badgeTone = BadgeTone.INFO,
            onDelete = { viewingDoc = null; deleteDocCandidate = doc },
            onDismiss = { viewingDoc = null }
        ) {
            FormSection(title = "Propriétés du fichier", icon = Icons.Default.FolderShared) {
                InfoRow("Catégorie", doc.category)
                InfoRow("Taille", Formatters.formatFileSize(doc.sizeBytes))
                InfoRow("Entité liée", if (doc.linkedEntityName.isBlank()) "Général" else "${doc.linkedEntityType} : ${doc.linkedEntityName}")
                InfoRow("Ajouté le", Formatters.formatDateTime(doc.createdAt))
            }
            FormSection(title = "Vérification d'intégrité", icon = Icons.Default.Security) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(doc.sha256Hash, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(10.dp))
                }
                androidx.compose.material3.Button(
                    onClick = { onVerifyDocument(doc) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Vérifier l'empreinte SHA-256 maintenant")
                }
            }
        }
    }

    if (showContractDialog || editingContract != null) {
        val current = editingContract
        ContractSmartFormDialog(current, companyId, currency, { showContractDialog = false; editingContract = null }) {
            onSaveContract(it, current == null)
            showContractDialog = false
            editingContract = null
        }
    }

    showDocMetaDialog?.let { uri ->
        var title by remember { mutableStateOf("") }
        var category by remember { mutableStateOf("Administratif") }
        var linkedName by remember { mutableStateOf("") }
        var showErr by remember { mutableStateOf(false) }
        val employeeNames = remember(employees) { employees.map { it.fullName } }

        SmartFormDialog(
            title = "Importer un document",
            subtitle = "Contrôle binaire (octets magiques) + SHA-256",
            saveLabel = "Valider & importer",
            isDirty = title.isNotBlank() || linkedName.isNotBlank(),
            onDismiss = { showDocMetaDialog = null },
            onSave = {
                showErr = true
                if (title.isBlank()) return@SmartFormDialog
                onImportDocument(title.trim(), category, category.uppercase(), linkedName.trim(), uri)
                showDocMetaDialog = null
            }
        ) {
            FormSection(title = "Informations du document", icon = Icons.Default.FolderShared) {
                SmartTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = "Titre du document",
                    placeholder = "Ex. Contrat prestation Atlas 2026",
                    errorText = if (showErr && title.isBlank()) "Le titre est obligatoire." else null,
                    required = true
                )
                SmartDropdownField("Catégorie", category, docCategories, { category = it }, allowCustom = true)
                SmartDropdownField(
                    label = "Entité associée (optionnel)",
                    selectedValue = linkedName,
                    options = employeeNames,
                    onOptionSelected = { linkedName = it },
                    placeholder = "Nom d'employé, véhicule ou contrat...",
                    allowCustom = true
                )
            }
        }
    }

    deleteContractCandidate?.let { c ->
        ConfirmDestructiveDialog("Mettre le contrat à la corbeille ?", "« ${c.title} » pourra être restauré.", "Déplacer",
            { onDeleteContract(c); deleteContractCandidate = null }, { deleteContractCandidate = null })
    }
    deleteDocCandidate?.let { d ->
        ConfirmDestructiveDialog("Mettre le document à la corbeille ?", "« ${d.title} » pourra être restauré.", "Déplacer",
            { onDeleteDocument(d); deleteDocCandidate = null }, { deleteDocCandidate = null })
    }
}

@Composable
private fun ContractSmartFormDialog(
    initial: ContractEntity?,
    companyId: String,
    currency: String,
    onDismiss: () -> Unit,
    onSave: (ContractEntity) -> Unit
) {
    val parsed = remember(initial) { StructuredMeta.parse(initial?.notes ?: "") }
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var ref by remember { mutableStateOf(parsed.fields["reference"] ?: "") }
    var party by remember { mutableStateOf(initial?.partyName ?: "") }
    var type by remember { mutableStateOf(initial?.contractType ?: "CLIENT") }
    var status by remember { mutableStateOf(initial?.status ?: "ACTIF") }
    var startDateMs by remember { mutableStateOf<Long?>(initial?.startDateAt ?: System.currentTimeMillis()) }
    var endDateMs by remember { mutableStateOf(initial?.endDateAt) }
    var amount by remember { mutableStateOf(if ((initial?.valueAmount ?: 0.0) > 0) initial!!.valueAmount.toString() else "0") }
    var paymentTerms by remember { mutableStateOf(parsed.fields["paiement"] ?: "") }
    var autoRenew by remember { mutableStateOf(initial?.autoRenew ?: false) }
    var notes by remember { mutableStateOf(parsed.freeText) }
    var showErrors by remember { mutableStateOf(false) }

    val errTitle = if (showErrors) FormValidators.required(title, "Intitulé du contrat") else null
    val errParty = if (showErrors) FormValidators.required(party, "Client / Fournisseur / Employé") else null
    val errAmount = if (showErrors) FormValidators.nonNegativeDecimal(amount, "Montant") else null
    val errDates = if (showErrors) FormValidators.dateRange(startDateMs, endDateMs, "date de début", "date de fin") else null
    val isDirty = title != (initial?.title ?: "") || party != (initial?.partyName ?: "") || notes != parsed.freeText

    SmartFormDialog(
        title = if (initial == null) "Nouveau contrat" else "Modifier ${initial.title}",
        subtitle = "Engagement commercial, fournisseur ou RH",
        saveLabel = if (initial == null) "Créer le contrat" else "Enregistrer",
        isDirty = isDirty,
        errorBanner = if (showErrors && listOf(errTitle, errParty, errAmount, errDates).any { it != null }) "Veuillez corriger les champs signalés." else null,
        saveTestTag = "save_contract_button",
        onDismiss = onDismiss,
        onSave = {
            showErrors = true
            val ok = listOf(
                FormValidators.required(title, "Intitulé"),
                FormValidators.required(party, "Partie associée"),
                FormValidators.nonNegativeDecimal(amount, "Montant"),
                FormValidators.dateRange(startDateMs, endDateMs)
            ).all { it == null }
            if (!ok) return@SmartFormDialog

            val encodedNotes = StructuredMeta.encode(
                notes,
                mapOf("reference" to ref.trim(), "paiement" to paymentTerms.trim())
            )
            onSave(
                ContractEntity(
                    id = initial?.id ?: Formatters.newUuid(),
                    companyId = companyId,
                    title = title.trim(),
                    partyName = party.trim(),
                    contractType = type,
                    startDateAt = startDateMs ?: System.currentTimeMillis(),
                    endDateAt = endDateMs,
                    autoRenew = autoRenew,
                    status = status,
                    valueAmount = FormValidators.parseDoubleOrZero(amount),
                    notes = encodedNotes,
                    version = initial?.version ?: 1
                )
            )
        }
    ) {
        FormSection(title = "Identification du contrat", icon = Icons.Default.Description) {
            SmartTextField(title, { title = it }, "Intitulé du contrat", "Ex. Maintenance parc informatique", errorText = errTitle, required = true)
            SmartTextField(ref, { ref = it }, "Référence / N° contrat", "Ex. CTR-2026-014")
            SmartSegmentedField("Type de contrat", listOf("CLIENT", "FOURNISSEUR", "EMPLOYÉ"), type) { type = it }
            SmartTextField(party, { party = it }, "Partie associée ($type)", "Ex. SPA Sonatrach / Nom employé", errorText = errParty, required = true)
            SmartSegmentedField("Statut", listOf("ACTIF", "EXPIRANT", "EXPIRÉ", "RÉSILIÉ"), status) { status = it }
        }
        FormSection(title = "Durée & conditions financières", icon = Icons.Default.Security) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmartDatePickerField("Date de début", startDateMs, { startDateMs = it }, modifier = Modifier.weight(1f))
                SmartDatePickerField("Date de fin", endDateMs, { endDateMs = it }, errorText = errDates, modifier = Modifier.weight(1f))
            }
            SmartTextField(amount, { amount = it }, "Montant du contrat", "0", errorText = errAmount, keyboardType = KeyboardType.Decimal, trailingSuffix = currency)
            SmartDropdownField("Conditions de paiement", paymentTerms, listOf("À réception", "30 jours fin de mois", "60 jours", "Mensuel", "Trimestriel", "Annuel"), { paymentTerms = it }, allowCustom = true)
            SmartSwitchField("Renouvellement automatique", "Signale la reconduction tacite avant l'échéance", autoRenew) { autoRenew = it }
        }
        FormSection(title = "Clauses & notes", icon = Icons.AutoMirrored.Filled.Notes) {
            SmartTextField(notes, { notes = it }, "Notes", "Conditions particulières, préavis...", singleLine = false, minLines = 3)
        }
    }
}
