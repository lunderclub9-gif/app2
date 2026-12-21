package com.example.util

import java.math.BigDecimal

/**
 * Stockage structuré rétrocompatible des champs étendus dans `notes` / `itemsSummary`
 * sans casser le schéma Room v2, les sauvegardes COMPANY_GUARD_ENC_V3 ni la sync serveur.
 */
object StructuredMeta {
    private const val META_HEADER = "--- [MÉTADONNÉES] ---"

    data class ParsedNotes(
        val freeText: String,
        val fields: Map<String, String>
    )

    fun parse(raw: String): ParsedNotes {
        if (raw.isBlank()) return ParsedNotes("", emptyMap())
        val idx = raw.indexOf(META_HEADER)
        if (idx < 0) return ParsedNotes(raw.trim(), emptyMap())
        val free = raw.substring(0, idx).trim()
        val metaBlock = raw.substring(idx + META_HEADER.length).trim()
        val map = linkedMapOf<String, String>()
        metaBlock.lineSequence().forEach { line ->
            val sep = line.indexOf('=')
            if (sep > 0) {
                val key = line.substring(0, sep).trim()
                val value = line.substring(sep + 1).trim()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    map[key] = value
                }
            }
        }
        return ParsedNotes(free, map)
    }

    fun encode(freeText: String, fields: Map<String, String>): String {
        val cleanMeta = fields.filterValues { it.isNotBlank() }
        val cleanFree = freeText.trim()
        if (cleanMeta.isEmpty()) return cleanFree
        val metaText = cleanMeta.entries.joinToString("\n") { (k, v) -> "$k=${v.replace("\n", " ").trim()}" }
        return if (cleanFree.isEmpty()) "$META_HEADER\n$metaText"
        else "$cleanFree\n\n$META_HEADER\n$metaText"
    }

    fun splitFullName(fullName: String): Pair<String, String> {
        val parts = fullName.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        return when {
            parts.isEmpty() -> "" to ""
            parts.size == 1 -> parts[0] to ""
            else -> parts.first() to parts.drop(1).joinToString(" ")
        }
    }

    data class InvoiceLineItem(
        val id: String = Formatters.newUuid(),
        val description: String = "",
        val quantity: String = "1",
        val unitPrice: String = "0"
    ) {
        val qtyDecimal: BigDecimal
            get() = quantity.replace(" ", "").replace(",", ".").toBigDecimalOrNull()?.coerceAtLeast(BigDecimal.ZERO)
                ?: BigDecimal.ZERO
        val priceDecimal: BigDecimal
            get() = unitPrice.replace(" ", "").replace(",", ".").toBigDecimalOrNull()?.coerceAtLeast(BigDecimal.ZERO)
                ?: BigDecimal.ZERO
        val lineTotalHt: BigDecimal
            get() = qtyDecimal.multiply(priceDecimal)
    }

    fun serializeInvoiceLines(lines: List<InvoiceLineItem>, notes: String = "", paymentMethod: String = "", contractRef: String = ""): String {
        val encodedLines = lines
            .filter { it.description.isNotBlank() }
            .joinToString("\n") { line ->
                val cleanDesc = line.description.replace("|", "/").replace("\n", " ").trim()
                "• $cleanDesc | ${line.quantity.trim()} | ${line.unitPrice.trim()}"
            }
        val extra = linkedMapOf<String, String>()
        if (paymentMethod.isNotBlank()) extra["paiement"] = paymentMethod
        if (contractRef.isNotBlank()) extra["contrat"] = contractRef
        if (notes.isNotBlank()) extra["notes"] = notes
        return encode(encodedLines.ifBlank { "Prestation de service" }, extra)
    }

    fun parseInvoiceLines(summary: String, fallbackHt: Double): Triple<List<InvoiceLineItem>, Map<String, String>, Boolean> {
        val parsed = parse(summary)
        val lines = mutableListOf<InvoiceLineItem>()
        parsed.freeText.lineSequence().forEach { rawLine ->
            val trimmed = rawLine.trim().removePrefix("•").trim()
            val parts = trimmed.split("|").map { it.trim() }
            if (parts.size == 3 && parts[0].isNotBlank()) {
                lines.add(InvoiceLineItem(description = parts[0], quantity = parts[1], unitPrice = parts[2]))
            }
        }
        val hasStructuredLines = lines.isNotEmpty()
        if (!hasStructuredLines) {
            lines.add(
                InvoiceLineItem(
                    description = parsed.freeText.ifBlank { "Prestation de service" },
                    quantity = "1",
                    unitPrice = if (fallbackHt > 0) fallbackHt.toBigDecimal().stripTrailingZeros().toPlainString() else "0"
                )
            )
        }
        return Triple(lines, parsed.fields, hasStructuredLines)
    }
}
