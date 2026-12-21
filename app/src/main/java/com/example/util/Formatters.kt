package com.example.util

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

data class InvoiceTotals(
    val subtotalHt: BigDecimal,
    val discountAmount: BigDecimal,
    val taxableHt: BigDecimal,
    val vatAmount: BigDecimal,
    val totalTtc: BigDecimal
)

object Formatters {
    private val frenchLocale = Locale.FRENCH
    private val dateFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("dd/MM/yyyy", frenchLocale)
    }
    private val shortDateFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("dd MMM yyyy", frenchLocale)
    }
    private val dateTimeFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("dd/MM/yyyy HH:mm", frenchLocale)
    }

    private val numberFormatSymbols = DecimalFormatSymbols(frenchLocale).apply {
        groupingSeparator = ' '
        decimalSeparator = ','
    }

    fun newUuid(): String = UUID.randomUUID().toString()

    fun formatDate(timestamp: Long?): String {
        if (timestamp == null || timestamp <= 0L) return "—"
        return dateFormat.get()!!.format(Date(timestamp))
    }

    fun formatShortDate(timestamp: Long?): String {
        if (timestamp == null || timestamp <= 0L) return "—"
        return shortDateFormat.get()!!.format(Date(timestamp))
    }

    fun formatDateTime(timestamp: Long?): String {
        if (timestamp == null || timestamp <= 0L) return "—"
        return dateTimeFormat.get()!!.format(Date(timestamp))
    }

    fun formatCurrency(amount: BigDecimal, currencyCode: String = "DZD"): String {
        val symbol = when (currencyCode.uppercase()) {
            "DZD" -> "DA"
            "EUR" -> "€"
            "USD" -> "$"
            else -> currencyCode.uppercase()
        }
        val rounded = amount.setScale(2, RoundingMode.HALF_UP)
        val formatter = DecimalFormat("#,##0.00", numberFormatSymbols)
        return "${formatter.format(rounded)} $symbol"
    }

    fun formatCurrency(amountDouble: Double, currencyCode: String = "DZD"): String {
        return formatCurrency(BigDecimal.valueOf(amountDouble), currencyCode)
    }

    fun calculateInvoiceTotals(
        lineItems: List<Pair<BigDecimal, BigDecimal>>, // quantity to unitPriceHt
        discountPercent: BigDecimal = BigDecimal.ZERO,
        vatRatePercent: BigDecimal = BigDecimal("19.0")
    ): InvoiceTotals {
        val subtotal = lineItems.fold(BigDecimal.ZERO) { acc, (qty, price) ->
            acc.add(qty.multiply(price))
        }.setScale(2, RoundingMode.HALF_UP)

        val safeDiscount = discountPercent.coerceIn(BigDecimal.ZERO, BigDecimal("100"))
        val discountAmount = subtotal.multiply(safeDiscount)
            .divide(BigDecimal("100"), 2, RoundingMode.HALF_UP)
        val taxableHt = subtotal.subtract(discountAmount).max(BigDecimal.ZERO)
            .setScale(2, RoundingMode.HALF_UP)

        val safeVat = vatRatePercent.coerceIn(BigDecimal.ZERO, BigDecimal("50"))
        val vatAmount = taxableHt.multiply(safeVat)
            .divide(BigDecimal("100"), 2, RoundingMode.HALF_UP)
        val totalTtc = taxableHt.add(vatAmount).setScale(2, RoundingMode.HALF_UP)

        return InvoiceTotals(
            subtotalHt = subtotal,
            discountAmount = discountAmount,
            taxableHt = taxableHt,
            vatAmount = vatAmount,
            totalTtc = totalTtc
        )
    }

    fun daysUntil(timestamp: Long?): Long? {
        if (timestamp == null || timestamp <= 0L) return null
        val diff = timestamp - System.currentTimeMillis()
        return TimeUnit.MILLISECONDS.toDays(diff)
    }

    fun expiryLabel(timestamp: Long?): String {
        val days = daysUntil(timestamp) ?: return "Sans échéance"
        return when {
            days < 0 -> "Expiré (${-days} j)"
            days == 0L -> "Aujourd'hui"
            days == 1L -> "Demain"
            days <= 30 -> "Dans $days j"
            else -> formatDate(timestamp)
        }
    }

    fun parseFrenchOrIsoDate(input: String): Long? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val patterns = listOf("dd/MM/yyyy", "yyyy-MM-dd", "dd-MM-yyyy")
        for (p in patterns) {
            try {
                val sdf = SimpleDateFormat(p, frenchLocale).apply { isLenient = false }
                return sdf.parse(trimmed)?.time
            } catch (_: Exception) {
                continue
            }
        }
        return null
    }

    fun formatFileSize(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes o"
            bytes < 1024 * 1024 -> "${bytes / 1024} Ko"
            else -> "${"%.1f".format(frenchLocale, bytes / (1024.0 * 1024.0))} Mo"
        }
    }

    /**
     * Échappe un champ CSV (séparateur ;) et neutralise l'injection de formules tableur (=, +, -, @, tab, CR).
     */
    fun csvEscape(raw: String): String {
        val neutralized = if (raw.isNotEmpty() && raw[0] in charArrayOf('=', '+', '-', '@', '\t', '\r')) {
            "'$raw"
        } else raw
        val escaped = neutralized.replace("\"", "\"\"")
        return "\"$escaped\""
    }
}
