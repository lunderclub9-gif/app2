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
}
