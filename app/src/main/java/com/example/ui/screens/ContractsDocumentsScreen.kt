package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.VerifiedUser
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
import com.example.data.local.ContractEntity
import com.example.data.local.DocAttachmentEntity
import com.example.ui.components.BadgeTone
import com.example.ui.components.ConfirmDestructiveDialog
import com.example.ui.components.GuardCard
import com.example.ui.components.GuardEmptyState
import com.example.ui.components.InfoRow
import com.example.ui.components.ModuleTopHeader
import com.example.ui.components.StatusBadge
import com.example.util.Formatters

@Composable
fun ContractsDocumentsScreen(
    companyId: String,
    currency: String,
    contracts: List<ContractEntity>,
    documents: List<DocAttachmentEntity>,
    onBack: () -> Unit,
    onSaveContract: (ContractEntity, Boolean) -> Unit,
    onDeleteContract: (ContractEntity) -> Unit,
    onImportDocument: (title: String, category: String, linkedType: String, linkedName: String, uri: Uri) -> Unit,
    onVerifyDocument: (DocAttachmentEntity) -> Unit,
    onDeleteDocument: (DocAttachmentEntity) -> Unit
) {
    BackHandler(onBack = onBack)

    var selectedTab by remember { mutableIntStateOf(0) }
    var editingContract by remember { mutableStateOf<ContractEntity?>(null) }
    var showContractDialog by remember { mutableStateOf(false) }
    var deleteContractCandidate by remember { mutableStateOf<ContractEntity?>(null) }
    var deleteDocCandidate by remember { mutableStateOf<DocAttachmentEntity?>(null) }
    var showDocMetaDialog by remember { mutableStateOf<Uri?>(null) }

    // Sélecteur SAF zéro-permission (Google Play Compliant)
    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) showDocMetaDialog = uri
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
                modifier = Modifier.testTag("add_contract_doc_fab")
            ) {
                Icon(
                    if (selectedTab == 0) Icons.Default.Add else Icons.Default.AttachFile,
                    contentDescription = stringResource(R.string.cd_add)
                )
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            ModuleTopHeader(
                title = "Contrats & Documents",
                subtitle = "Coffre local vérifié SHA-256",
                onBack = onBack
            )
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Contrats (${contracts.size})") },
                    icon = { Icon(Icons.Default.Description, contentDescription = null) }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Documents (${documents.size})") },
                    icon = { Icon(Icons.Default.FolderShared, contentDescription = null) }
                )
            }

            if (selectedTab == 0) {
                if (contracts.isEmpty()) {
                    GuardEmptyState("Aucun contrat", "Suivez vos contrats clients, fournisseurs et employés avec alertes d'expiration.", "Nouveau contrat", onAction = { showContractDialog = true })
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(contracts, key = { it.id }) { c ->
                            val days = Formatters.daysUntil(c.endDateAt)
                            GuardCard(onClick = { editingContract = c }) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(c.title, style = MaterialTheme.typography.titleMedium)
                                            Text("${c.contractType} • ${c.partyName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        StatusBadge(
                                            text = if (days != null && days < 0) "EXPIRÉ" else if (days != null && days <= 30) "EXPIRANT" else c.status,
                                            tone = if (days != null && days < 0) BadgeTone.ERROR else if (days != null && days <= 30) BadgeTone.WARNING else BadgeTone.SUCCESS
                                        )
                                        IconButton(onClick = { deleteContractCandidate = c }) {
                                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                    InfoRow("Échéance", Formatters.expiryLabel(c.endDateAt))
                                    InfoRow("Valeur", Formatters.formatCurrency(c.valueAmount, currency))
                                    InfoRow("Renouvellement", if (c.autoRenew) "Automatique" else "Manuel")
                                }
                            }
                        }
                    }
                }
            } else {
                if (documents.isEmpty()) {
                    GuardEmptyState(
                        title = "Coffre documentaire vide",
                        message = "Importez des fichiers PDF, images ou Office (contrôlés par signature binaire, max 15 Mo).",
                        actionLabel = "Importer un fichier",
                        onAction = { documentPicker.launch(arrayOf("*/*")) }
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(documents, key = { it.id }) { doc ->
                            GuardCard {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(doc.title, style = MaterialTheme.typography.titleMedium)
                                            Text("${doc.fileName} • ${Formatters.formatFileSize(doc.sizeBytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        StatusBadge(doc.fileType, BadgeTone.INFO)
                                        IconButton(onClick = { onVerifyDocument(doc) }) {
                                            Icon(Icons.Default.VerifiedUser, contentDescription = "Vérifier SHA-256", tint = MaterialTheme.colorScheme.primary)
                                        }
                                        IconButton(onClick = { deleteDocCandidate = doc }) {
                                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                    InfoRow("Catégorie", doc.category)
                                    if (doc.linkedEntityName.isNotBlank()) InfoRow("Lié à", "${doc.linkedEntityType} : ${doc.linkedEntityName}")
                                    InfoRow("SHA-256", doc.sha256Hash.take(24) + "…", mono = true)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showContractDialog || editingContract != null) {
        val current = editingContract
        ContractFormDialog(current, companyId, { showContractDialog = false; editingContract = null }) {
            onSaveContract(it, current == null)
            showContractDialog = false
            editingContract = null
        }
    }

    showDocMetaDialog?.let { uri ->
        var title by remember { mutableStateOf("") }
        var category by remember { mutableStateOf("Administratif") }
        var linkedName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showDocMetaDialog = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Importer le document") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Le fichier sera contrôlé par octets magiques (PDF, PNG, JPEG, Office, TXT/CSV) et haché SHA-256.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(title, { title = it }, label = { Text("Titre du document") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Administratif", "RH", "Flotte", "Contrat").forEach { cat ->
                            FilterChip(selected = category == cat, onClick = { category = cat }, label = { Text(cat) })
                        }
                    }
                    OutlinedTextField(linkedName, { linkedName = it }, label = { Text("Lié à (nom employé / véhicule / contrat)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    onImportDocument(title, category, category.uppercase(), linkedName, uri)
                    showDocMetaDialog = null
                }) { Text("Valider & importer") }
            },
            dismissButton = { TextButton(onClick = { showDocMetaDialog = null }) { Text("Annuler") } }
        )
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
private fun ContractFormDialog(initial: ContractEntity?, companyId: String, onDismiss: () -> Unit, onSave: (ContractEntity) -> Unit) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var party by remember { mutableStateOf(initial?.partyName ?: "") }
    var type by remember { mutableStateOf(initial?.contractType ?: "CLIENT") }
    var endDate by remember { mutableStateOf(initial?.endDateAt?.let { Formatters.formatDate(it) } ?: "") }
    var amount by remember { mutableStateOf((initial?.valueAmount ?: 0.0).toString()) }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(if (initial == null) "Nouveau contrat" else "Modifier contrat") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Intitulé du contrat *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(party, { party = it }, label = { Text("Client / Fournisseur / Employé *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("CLIENT", "FOURNISSEUR", "EMPLOYÉ").forEach { t ->
                        FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t) })
                    }
                }
                OutlinedTextField(endDate, { endDate = it }, label = { Text("Date d'expiration (JJ/MM/AAAA)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(amount, { amount = it }, label = { Text("Montant") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            }
        },
        confirmButton = {
            Button(enabled = title.isNotBlank() && party.isNotBlank(), onClick = {
                onSave(
                    ContractEntity(
                        id = initial?.id ?: Formatters.newUuid(),
                        companyId = companyId,
                        title = title.trim(),
                        partyName = party.trim(),
                        contractType = type,
                        endDateAt = Formatters.parseFrenchOrIsoDate(endDate),
                        valueAmount = amount.replace(",", ".").toDoubleOrNull() ?: 0.0,
                        notes = notes.trim(),
                        version = initial?.version ?: 1
                    )
                )
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } }
    )
}
