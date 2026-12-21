package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.ContractEntity
import com.example.data.local.InvoiceEntity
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
import com.example.ui.components.SmartTextField
import com.example.ui.components.StatusBadge
import com.example.ui.theme.LocalSemanticColors
import com.example.util.FormValidators
import com.example.util.Formatters
import com.example.util.StructuredMeta
import java.math.BigDecimal

@Composable
fun InvoicesScreen(
    currency: String,
    defaultVatRate: Double,
    invoices: List<InvoiceEntity>,
    contracts: List<ContractEntity> = emptyList(),
    onBack: () -> Unit,
    onSaveInvoice: (existing: InvoiceEntity?, customer: String, summary: String, ht: Double, discount: Double, vat: Double, status: String, dueAt: Long?) -> Unit,
    onExportPdf: (InvoiceEntity) -> Unit,
    onDelete: (InvoiceEntity) -> Unit
) {
    BackHandler(onBack = onBack)
    val sem = LocalSemanticColors.current

    var searchQuery by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("TOUTES") }
    var showDialog by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<InvoiceEntity?>(null) }
    var viewing by remember { mutableStateOf<InvoiceEntity?>(null) }
    var deleteCandidate by remember { mutableStateOf<InvoiceEntity?>(null) }

    val filtered = remember(invoices, searchQuery, statusFilter) {
        invoices.filter { inv ->
            val q = searchQuery.trim().lowercase()
            val matchQ = q.isEmpty() || inv.invoiceNumber.lowercase().contains(q) || inv.customerName.lowercase().contains(q)
            val matchS = statusFilter == "TOUTES" || inv.status == statusFilter
            matchQ && matchS
        }
    }

    val totalTtc = invoices.sumOf { it.totalTtc }
    val paidTtc = invoices.filter { it.status == "PAYÉE" }.sumOf { it.totalTtc }
    val pendingTtc = invoices.filter { it.status == "EN ATTENTE" || it.status == "EN RETARD" }.sumOf { it.totalTtc }
    val ratio = if (totalTtc > 0) (paidTtc / totalTtc).toFloat() else 0f

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("add_invoice_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.cd_add))
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            ModuleTopHeader(
                title = "Facturation",
                subtitle = "TVA configurable ($defaultVatRate %) • Devise $currency",
                onBack = onBack
            )

            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.72f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("Total facturé TTC", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(Formatters.formatCurrency(totalTtc, currency), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Reste à encaisser", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(Formatters.formatCurrency(pendingTtc, currency), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        ProgressMetricBar(
                            progress = ratio,
                            color = sem.success,
                            label = "Encaissé : ${Formatters.formatCurrency(paidTtc, currency)}",
                            trailing = "${(ratio * 100).toInt()} %"
                        )
                    }
                }
                GuardSearchBar(searchQuery, { searchQuery = it }, "Rechercher n° facture ou client...")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listOf("TOUTES", "BROUILLON", "EN ATTENTE", "PAYÉE", "EN RETARD")) { st ->
                        FilterChip(selected = statusFilter == st, onClick = { statusFilter = st }, label = { Text(st) })
                    }
                }
            }

            if (filtered.isEmpty()) {
                GuardEmptyState("Aucune facture", "Créez des factures avec lignes dynamiques, calcul exact HT/TVA/TTC (BigDecimal) et export PDF.", "Créer une facture", onAction = { showDialog = true })
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filtered, key = { it.id }) { inv ->
                        GuardCard(onClick = { viewing = inv }) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(inv.invoiceNumber, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                        Text(inv.customerName, style = MaterialTheme.typography.titleMedium)
                                    }
                                    StatusBadge(
                                        inv.status,
                                        when (inv.status) {
                                            "PAYÉE" -> BadgeTone.SUCCESS
                                            "EN RETARD" -> BadgeTone.ERROR
                                            "EN ATTENTE" -> BadgeTone.WARNING
                                            else -> BadgeTone.NEUTRAL
                                        }
                                    )
                                    IconButton(onClick = { onExportPdf(inv) }) {
                                        Icon(Icons.Default.PictureAsPdf, contentDescription = "Exporter PDF", tint = MaterialTheme.colorScheme.tertiary)
                                    }
                                    IconButton(onClick = { deleteCandidate = inv }) {
                                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete), tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                                InfoRow("HT (remise ${inv.discountPercent} %)", Formatters.formatCurrency(inv.subtotalHt, inv.currency))
                                InfoRow("TVA (${inv.vatRatePercent} %)", Formatters.formatCurrency(inv.vatAmount, inv.currency))
                                InfoRow("TOTAL TTC", Formatters.formatCurrency(inv.totalTtc, inv.currency))
                                InfoRow("Échéance", Formatters.formatDate(inv.dueDateAt))
                            }
                        }
                    }
                }
            }
        }
    }

    viewing?.let { inv ->
        val (lines, extra, _) = remember(inv) { StructuredMeta.parseInvoiceLines(inv.itemsSummary, inv.subtotalHt) }
        RecordDetailDialog(
            title = inv.invoiceNumber,
            subtitle = "Client : ${inv.customerName}",
            badgeText = inv.status,
            badgeTone = when (inv.status) { "PAYÉE" -> BadgeTone.SUCCESS; "EN RETARD" -> BadgeTone.ERROR; "EN ATTENTE" -> BadgeTone.WARNING; else -> BadgeTone.NEUTRAL },
            onEdit = { viewing = null; editing = inv },
            onDelete = { viewing = null; deleteCandidate = inv },
            onDismiss = { viewing = null }
        ) {
            FormSection(title = "Informations générales", icon = Icons.AutoMirrored.Filled.ReceiptLong) {
                InfoRow("Numéro", inv.invoiceNumber, mono = true)
                InfoRow("Client", inv.customerName)
                InfoRow("Contrat lié", extra["contrat"] ?: "—")
                InfoRow("Date d'émission", Formatters.formatDate(inv.issueDateAt))
                InfoRow("Échéance", Formatters.formatDate(inv.dueDateAt))
                InfoRow("Mode de paiement", extra["paiement"] ?: "—")
            }
            FormSection(title = "Lignes de facturation", icon = Icons.Default.Edit) {
                lines.forEach { line ->
                    InfoRow("${line.description} (${line.quantity} × ${line.unitPrice})", Formatters.formatCurrency(line.lineTotalHt, inv.currency))
                }
            }
            FormSection(title = "Récapitulatif financier", icon = Icons.Default.PictureAsPdf) {
                InfoRow("Total HT net (remise ${inv.discountPercent} %)", Formatters.formatCurrency(inv.subtotalHt, inv.currency))
                InfoRow("TVA (${inv.vatRatePercent} %)", Formatters.formatCurrency(inv.vatAmount, inv.currency))
                InfoRow("TOTAL TTC", Formatters.formatCurrency(inv.totalTtc, inv.currency))
                androidx.compose.material3.Button(onClick = { onExportPdf(inv) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Exporter en PDF")
                }
            }
            extra["notes"]?.let { n ->
                FormSection(title = "Notes", icon = Icons.AutoMirrored.Filled.Notes) {
                    Text(n, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    if (showDialog || editing != null) {
        val current = editing
        InvoiceSmartFormDialog(
            initial = current,
            currency = currency,
            defaultVatRate = defaultVatRate,
            contractTitles = remember(contracts) { listOf("Aucun") + contracts.map { it.title } },
            onDismiss = { showDialog = false; editing = null },
            onSave = { customer, summary, ht, discount, vat, status, dueAt ->
                onSaveInvoice(current, customer, summary, ht, discount, vat, status, dueAt)
                showDialog = false
                editing = null
            }
        )
    }

    deleteCandidate?.let { inv ->
        ConfirmDestructiveDialog("Mettre la facture à la corbeille ?", "La facture ${inv.invoiceNumber} pourra être restaurée.", "Déplacer",
            { onDelete(inv); deleteCandidate = null }, { deleteCandidate = null })
    }
}

@Composable
private fun InvoiceSmartFormDialog(
    initial: InvoiceEntity?,
    currency: String,
    defaultVatRate: Double,
    contractTitles: List<String>,
    onDismiss: () -> Unit,
    onSave: (customer: String, summary: String, ht: Double, discount: Double, vat: Double, status: String, dueAt: Long?) -> Unit
) {
    val parsed = remember(initial) {
        if (initial != null) StructuredMeta.parseInvoiceLines(initial.itemsSummary, initial.subtotalHt)
        else Triple(listOf(StructuredMeta.InvoiceLineItem(description = "", quantity = "1", unitPrice = "0")), emptyMap(), true)
    }
    var customer by remember { mutableStateOf(initial?.customerName ?: "") }
    var contractRef by remember { mutableStateOf(parsed.second["contrat"] ?: "Aucun") }
    var paymentMethod by remember { mutableStateOf(parsed.second["paiement"] ?: "Virement bancaire") }
    var notes by remember { mutableStateOf(parsed.second["notes"] ?: "") }
    var discountText by remember { mutableStateOf((initial?.discountPercent ?: 0.0).toString()) }
    var vatText by remember { mutableStateOf((initial?.vatRatePercent ?: defaultVatRate).toString()) }
    var status by remember { mutableStateOf(initial?.status ?: "EN ATTENTE") }
    var dueDateMs by remember { mutableStateOf(initial?.dueDateAt) }
    val lines = remember { mutableStateListOf<StructuredMeta.InvoiceLineItem>().apply { addAll(parsed.first) } }
    var showErrors by remember { mutableStateOf(false) }

    val discVal = FormValidators.parseDoubleOrZero(discountText)
    val vatVal = vatText.replace(" ", "").replace(",", ".").toDoubleOrNull() ?: defaultVatRate
    val linePairs = lines.map { it.qtyDecimal to it.priceDecimal }
    val preview = Formatters.calculateInvoiceTotals(linePairs, BigDecimal.valueOf(discVal), BigDecimal.valueOf(vatVal))

    val errCustomer = if (showErrors) FormValidators.required(customer, "Client") else null
    val errDisc = if (showErrors) FormValidators.percentage(discountText, "Remise", 100.0) else null
    val errVat = if (showErrors) FormValidators.percentage(vatText, "TVA", 50.0) else null
    val errTotal = if (showErrors && preview.subtotalHt <= BigDecimal.ZERO) "Ajoutez au moins une ligne avec un montant positif." else null

    val isDirty = customer != (initial?.customerName ?: "") || notes.isNotBlank() || lines.any { it.description.isNotBlank() }

    SmartFormDialog(
        title = if (initial == null) "Nouvelle facture" else "Modifier ${initial.invoiceNumber}",
        subtitle = "Lignes dynamiques • Calcul exact BigDecimal ($currency)",
        saveLabel = if (initial == null) "Créer la facture" else "Enregistrer",
        isDirty = isDirty,
        errorBanner = if (showErrors && listOf(errCustomer, errDisc, errVat, errTotal).any { it != null }) errTotal ?: "Veuillez corriger les champs signalés." else null,
        saveTestTag = "save_invoice_button",
        onDismiss = onDismiss,
        onSave = {
            showErrors = true
            val ok = FormValidators.required(customer, "Client") == null &&
                FormValidators.percentage(discountText, "Remise", 100.0) == null &&
                FormValidators.percentage(vatText, "TVA", 50.0) == null &&
                preview.subtotalHt > BigDecimal.ZERO
            if (!ok) return@SmartFormDialog

            val summary = StructuredMeta.serializeInvoiceLines(
                lines = lines,
                notes = notes.trim(),
                paymentMethod = paymentMethod,
                contractRef = if (contractRef == "Aucun") "" else contractRef
            )
            onSave(customer.trim(), summary, preview.subtotalHt.toDouble(), discVal, vatVal, status, dueDateMs)
        }
    ) {
        FormSection(title = "Client & échéance", icon = Icons.AutoMirrored.Filled.ReceiptLong) {
            SmartTextField(customer, { customer = it }, "Client", "Ex. SARL Atlas Distribution", errorText = errCustomer, required = true)
            SmartDropdownField("Contrat associé (optionnel)", contractRef, contractTitles, { contractRef = it })
            SmartDatePickerField("Date d'échéance", dueDateMs, { dueDateMs = it })
            SmartSegmentedField("Statut de paiement", listOf("BROUILLON", "EN ATTENTE", "PAYÉE", "EN RETARD"), status) { status = it }
            SmartDropdownField("Mode de paiement", paymentMethod, listOf("Virement bancaire", "Chèque", "Espèces", "Carte bancaire", "Traite"), { paymentMethod = it }, allowCustom = true)
        }

        FormSection(title = "Lignes de la facture", icon = Icons.Default.Edit, subtitle = "Ajoutez ou supprimez des prestations librement") {
            lines.forEachIndexed { index, item ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Ligne ${index + 1}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            if (lines.size > 1) {
                                IconButton(onClick = { lines.removeAt(index) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Supprimer la ligne", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        SmartTextField(
                            value = item.description,
                            onValueChange = { lines[index] = item.copy(description = it) },
                            label = "Désignation",
                            placeholder = "Ex. Prestation maintenance mensuelle"
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmartTextField(
                                value = item.quantity,
                                onValueChange = { lines[index] = item.copy(quantity = it) },
                                label = "Qté",
                                keyboardType = KeyboardType.Decimal,
                                modifier = Modifier.weight(0.35f)
                            )
                            SmartTextField(
                                value = item.unitPrice,
                                onValueChange = { lines[index] = item.copy(unitPrice = it) },
                                label = "Prix unitaire HT",
                                keyboardType = KeyboardType.Decimal,
                                trailingSuffix = currency,
                                modifier = Modifier.weight(0.65f)
                            )
                        }
                        Text(
                            "Sous-total ligne : ${Formatters.formatCurrency(item.lineTotalHt, currency)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            OutlinedButton(
                onClick = { lines.add(StructuredMeta.InvoiceLineItem(description = "", quantity = "1", unitPrice = "0")) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.size(6.dp))
                Text("Ajouter une ligne")
            }
        }

        FormSection(title = "Remise, TVA & totaux", icon = Icons.Default.PictureAsPdf) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmartTextField(discountText, { discountText = it }, "Remise", "0", errorText = errDisc, keyboardType = KeyboardType.Decimal, trailingSuffix = "%", modifier = Modifier.weight(1f))
                SmartTextField(vatText, { vatText = it }, "TVA configurable", defaultVatRate.toString(), errorText = errVat, keyboardType = KeyboardType.Decimal, trailingSuffix = "%", modifier = Modifier.weight(1f))
            }
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    InfoRow("Sous-total HT", Formatters.formatCurrency(preview.subtotalHt, currency))
                    InfoRow("HT net (après remise)", Formatters.formatCurrency(preview.taxableHt, currency))
                    InfoRow("TVA ($vatVal %)", Formatters.formatCurrency(preview.vatAmount, currency))
                    InfoRow("TOTAL TTC", Formatters.formatCurrency(preview.totalTtc, currency))
                }
            }
            SmartTextField(notes, { notes = it }, "Notes / Conditions", "Mentions complémentaires...", singleLine = false, minLines = 2)
        }
    }
}
