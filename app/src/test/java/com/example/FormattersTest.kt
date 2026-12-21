package com.example

import com.example.util.Formatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class FormattersTest {
    @Test
    fun calculateInvoiceTotals_withDiscountAndVat_isExact() {
        val totals = Formatters.calculateInvoiceTotals(
            lineItems = listOf(
                BigDecimal("2") to BigDecimal("10000.00"),
                BigDecimal("1") to BigDecimal("5000.00")
            ),
            discountPercent = BigDecimal("10.0"),
            vatRatePercent = BigDecimal("19.0")
        )
        assertEquals(BigDecimal("25000.00"), totals.subtotalHt)
        assertEquals(BigDecimal("2500.00"), totals.discountAmount)
        assertEquals(BigDecimal("22500.00"), totals.taxableHt)
        assertEquals(BigDecimal("4275.00"), totals.vatAmount)
        assertEquals(BigDecimal("26775.00"), totals.totalTtc)
    }

    @Test
    fun formatCurrency_dzd_usesDA() {
        val formatted = Formatters.formatCurrency(BigDecimal("12500.5"), "DZD")
        assertTrue(formatted.endsWith("DA"))
        assertTrue(formatted.contains(",50"))
    }

    @Test
    fun parseFrenchDate_validAndInvalid() {
        assertNotNull(Formatters.parseFrenchOrIsoDate("25/12/2026"))
        assertNotNull(Formatters.parseFrenchOrIsoDate("2026-12-25"))
        assertNull(Formatters.parseFrenchOrIsoDate("32/13/2026"))
        assertNull(Formatters.parseFrenchOrIsoDate(""))
    }

    @Test
    fun calculateInvoiceTotals_roundingAndVatRates_areExact() {
        // Fractional HALF_UP rounding + 19% VAT
        val t19 = Formatters.calculateInvoiceTotals(
            lineItems = listOf(BigDecimal("3") to BigDecimal("333.335")),
            discountPercent = BigDecimal("7.5"),
            vatRatePercent = BigDecimal("19.0")
        )
        assertEquals(BigDecimal("1000.01"), t19.subtotalHt)
        assertEquals(BigDecimal("75.00"), t19.discountAmount)
        assertEquals(BigDecimal("925.01"), t19.taxableHt)
        assertEquals(BigDecimal("175.75"), t19.vatAmount)
        assertEquals(BigDecimal("1100.76"), t19.totalTtc)

        // Reduced 9% VAT
        val t9 = Formatters.calculateInvoiceTotals(
            lineItems = listOf(BigDecimal("1") to BigDecimal("1000.00")),
            discountPercent = BigDecimal.ZERO,
            vatRatePercent = BigDecimal("9.0")
        )
        assertEquals(BigDecimal("90.00"), t9.vatAmount)
        assertEquals(BigDecimal("1090.00"), t9.totalTtc)

        // Zero VAT and 100% discount clamp
        val t0 = Formatters.calculateInvoiceTotals(
            lineItems = listOf(BigDecimal("2") to BigDecimal("4500.00")),
            discountPercent = BigDecimal("150.0"),
            vatRatePercent = BigDecimal.ZERO
        )
        assertEquals(BigDecimal("0.00"), t0.taxableHt)
        assertEquals(BigDecimal("0.00"), t0.totalTtc)
    }
}
