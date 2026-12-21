package com.example

import com.example.ui.theme.AppThemeMode
import com.example.util.FormValidators
import com.example.util.StructuredMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class FormValidatorsAndMetaTest {

    @Test
    fun validators_required_and_email_and_phone() {
        assertNotNull(FormValidators.required("   ", "Nom"))
        assertNull(FormValidators.required("Karim", "Nom"))

        assertNull(FormValidators.email("", isRequired = false))
        assertNotNull(FormValidators.email("", isRequired = true))
        assertNotNull(FormValidators.email("invalide@"))
        assertNull(FormValidators.email("contact@atlas-dz.com"))

        assertNull(FormValidators.phone("", isRequired = false))
        assertNotNull(FormValidators.phone("1234"))
        assertNull(FormValidators.phone("+213 550 12 34 56"))
    }

    @Test
    fun validators_numbers_percentages_year_and_dateRange() {
        assertNull(FormValidators.nonNegativeDecimal("12500,50", "Montant"))
        assertNotNull(FormValidators.nonNegativeDecimal("-5", "Montant"))
        assertNotNull(FormValidators.positiveDecimal("0", "Quantité"))
        assertNull(FormValidators.positiveDecimal("2,5", "Quantité"))

        assertNull(FormValidators.percentage("19", "TVA", max = 50.0))
        assertNotNull(FormValidators.percentage("60", "TVA", max = 50.0))
        assertNotNull(FormValidators.percentage("-1", "Remise"))

        assertNull(FormValidators.year("2025"))
        assertNotNull(FormValidators.year("1900"))
        assertNotNull(FormValidators.year("abc"))

        assertNull(FormValidators.nonNegativeInt("45000", "Kilométrage"))
        assertNotNull(FormValidators.nonNegativeInt("-10", "Kilométrage"))

        assertNull(FormValidators.dateRange(1000L, 2000L))
        assertNotNull(FormValidators.dateRange(3000L, 2000L))

        assertEquals(12500.5, FormValidators.parseDoubleOrZero("12 500,50"), 0.001)
        assertEquals(42, FormValidators.parseIntOrDefault("abc", 42))
    }

    @Test
    fun structuredMeta_roundtrip_and_splitFullName() {
        val encoded = StructuredMeta.encode(
            freeText = "Chauffeur expérimenté",
            fields = mapOf(
                "adresse" to "Alger Centre",
                "salaire" to "65000",
                "vide" to "   "
            )
        )
        val parsed = StructuredMeta.parse(encoded)
        assertEquals("Chauffeur expérimenté", parsed.freeText)
        assertEquals("Alger Centre", parsed.fields["adresse"])
        assertEquals("65000", parsed.fields["salaire"])
        assertFalse(parsed.fields.containsKey("vide"))

        assertEquals("Amine" to "Bensalem", StructuredMeta.splitFullName("  Amine   Bensalem "))
        assertEquals("Nadia" to "", StructuredMeta.splitFullName("Nadia"))
        assertEquals("" to "", StructuredMeta.splitFullName("   "))
    }

    @Test
    fun structuredMeta_invoiceLines_serialize_and_parse_and_fallback() {
        val lines = listOf(
            StructuredMeta.InvoiceLineItem(description = "Audit sécurité", quantity = "2", unitPrice = "15000"),
            StructuredMeta.InvoiceLineItem(description = "Formation équipe | N1", quantity = "1", unitPrice = "25000,50")
        )
        val raw = StructuredMeta.serializeInvoiceLines(
            lines = lines,
            notes = "Règlement à 30 jours",
            paymentMethod = "Virement",
            contractRef = "CTR-2026-01"
        )
        val (parsedLines, extra, hasStructured) = StructuredMeta.parseInvoiceLines(raw, fallbackHt = 9999.0)
        assertTrue(hasStructured)
        assertEquals(2, parsedLines.size)
        assertEquals("Audit sécurité", parsedLines[0].description)
        assertEquals(0, BigDecimal("30000").compareTo(parsedLines[0].lineTotalHt))
        assertEquals("Formation équipe / N1", parsedLines[1].description)
        assertEquals("Virement", extra["paiement"])
        assertEquals("CTR-2026-01", extra["contrat"])
        assertEquals("Règlement à 30 jours", extra["notes"])

        val (fallbackLines, _, hasStructuredFallback) = StructuredMeta.parseInvoiceLines("Ancien libellé libre", fallbackHt = 45000.0)
        assertFalse(hasStructuredFallback)
        assertEquals(1, fallbackLines.size)
        assertEquals("Ancien libellé libre", fallbackLines[0].description)
        assertEquals(0, BigDecimal("45000").compareTo(fallbackLines[0].lineTotalHt))
    }

    @Test
    fun appThemeMode_fromStorage_handles_modes_and_legacy_fallback() {
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromStorage("LIGHT", legacyDark = true))
        assertEquals(AppThemeMode.DARK, AppThemeMode.fromStorage("DARK", legacyDark = false))
        assertEquals(AppThemeMode.SYSTEM, AppThemeMode.fromStorage("SYSTEM", legacyDark = true))
        assertEquals(AppThemeMode.DARK, AppThemeMode.fromStorage(null, legacyDark = true))
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromStorage("UNKNOWN", legacyDark = false))
    }
}
