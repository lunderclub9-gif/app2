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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.InvoiceEntity
import com.example.ui.components.BadgeTone
import com.example.ui.components.ConfirmDestructiveDialog
import com.example.ui.components.GuardCard
import com.example.ui.components.GuardEmptyState
import com.example.ui.components.InfoRow
import com.example.ui.components.ModuleTopHeader
import com.example.ui.components.StatusBadge
import com.example.util.Formatters
import java.math.BigDecimal

@Composable
fun InvoicesScreen(
    currency: String,
    defaultVatRate: Double,
    invoices: List<InvoiceEntity>,
    onBack: () -> Unit,
    onSaveInvoice: (existing: InvoiceEntity?, customer: String, summary: String, ht: Double, discount: Double, vat: Double, status: String, dueAt: Long?) -> Unit,
    onExportPdf: (InvoiceEntity) -> Unit,
    onDelete: (InvoiceEntity) -> Unit
) {
    BackHandler(onBack = onBack)

    var showDialog by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<InvoiceEntity?>(null) }
    var deleteCandidate by remember { mutableStateOf<InvoiceEntity?>(null) }

    val totalTtc = invoices.sumOf { it.totalTtc }
    val pendingTtc = invoices.filter { it.status == "EN ATTENTE" || it.status == "EN RETARD" }.sumOf { it.totalTtc }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("add_invoice_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.cd_add))
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            ModuleTopHeader(
                title = "Facturation",
                subtitle = "TVA $defaultVatRate% • Devise $currency (non certifié comptable)",
                onBack = onBack
            )

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                shape = MaterialTheme.shapes.medium
            ) {
                Row(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("Total facturé TTC", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(Formatters.formatCurrency(totalTtc, currency), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Reste à encaisser", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(Formatters.formatCurrency(pendingTtc, currency), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            if (invoices.isEmpty()) {
                GuardEmptyState("Aucune facture", "Créez vos factures avec calcul précis HT/TVA/TTC (BigDecimal) et export PDF.", "Créer une facture", onAction = { showDialog = true })
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(invoices, key = { it.id }) { inv ->
                        GuardCard(onClick = { editing = inv }) {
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
                                InfoRow("HT (après remise ${inv.discountPercent}%)", Formatters.formatCurrency(inv.subtotalHt, inv.currency))
                                InfoRow("TVA (${inv.vatRatePercent}%)", Formatters.formatCurrency(inv.vatAmount, inv.currency))
                                InfoRow("TOTAL TTC", Formatters.formatCurrency(inv.totalTtc, inv.currency))
                                InfoRow("Échéance", Formatters.formatDate(inv.dueDateAt))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDialog || editing != null) {
        val current = editing
        var customer by remember { mutableStateOf(current?.customerName ?: "") }
        var summary by remember { mutableStateOf(current?.itemsSummary ?: "") }
        var htText by remember { mutableStateOf((current?.subtotalHt ?: 0.0).toString()) }
        var discountText by remember { mutableStateOf((current?.discountPercent ?: 0.0).toString()) }
        var vatText by remember { mutableStateOf((current?.vatRatePercent ?: defaultVatRate).toString()) }
        var status by remember { mutableStateOf(current?.status ?: "EN ATTENTE") }
        var dueText by remember { mutableStateOf(current?.dueDateAt?.let { Formatters.formatDate(it) } ?: "") }

        val htVal = htText.replace(",", ".").toDoubleOrNull() ?: 0.0
        val discVal = discountText.replace(",", ".").toDoubleOrNull() ?: 0.0
        val vatVal = vatText.replace(",", ".").toDoubleOrNull() ?: defaultVatRate
        val preview = Formatters.calculateInvoiceTotals(
            listOf(BigDecimal.ONE to BigDecimal.valueOf(htVal)),
            BigDecimal.valueOf(discVal),
            BigDecimal.valueOf(vatVal)
        )

        AlertDialog(
            onDismissRequest = { showDialog = false; editing = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(if (current == null) "Nouvelle facture" else "Facture ${current.invoiceNumber}") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(customer, { customer = it }, label = { Text("Client *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(summary, { summary = it }, label = { Text("Désignation / lignes") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                    OutlinedTextField(htText, { htText = it }, label = { Text("Montant HT ($currency)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(discountText, { discountText = it }, label = { Text("Remise %") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                        OutlinedTextField(vatText, { vatText = it }, label = { Text("TVA %") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(dueText, { dueText = it }, label = { Text("Échéance (JJ/MM/AAAA)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("BROUILLON", "EN ATTENTE", "PAYÉE", "EN RETARD").forEach { st ->
                            FilterChip(selected = status == st, onClick = { status = st }, label = { Text(st.take(8)) })
                        }
                    }
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text("HT net : ${Formatters.formatCurrency(preview.taxableHt, currency)}", style = MaterialTheme.typography.bodySmall)
                            Text("TVA : ${Formatters.formatCurrency(preview.vatAmount, currency)}", style = MaterialTheme.typography.bodySmall)
                            Text("TTC : ${Formatters.formatCurrency(preview.totalTtc, currency)}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = customer.isNotBlank() && htVal > 0.0, onClick = {
                    onSaveInvoice(current, customer, summary.ifBlank { "Prestation de service" }, htVal, discVal, vatVal, status, Formatters.parseFrenchOrIsoDate(dueText))
                    showDialog = false
                    editing = null
                }) { Text("Enregistrer") }
            },
            dismissButton = { TextButton(onClick = { showDialog = false; editing = null }) { Text("Annuler") } }
        )
    }

    deleteCandidate?.let { inv ->
        ConfirmDestructiveDialog("Mettre la facture à la corbeille ?", "La facture ${inv.invoiceNumber} pourra être restaurée.", "Déplacer",
            { onDelete(inv); deleteCandidate = null }, { deleteCandidate = null })
    }
}
