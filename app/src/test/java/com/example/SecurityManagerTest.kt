package com.example

import com.example.security.SecurityManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecurityManagerTest {
    @Test
    fun passwordHash_verifiesCorrectAndRejectsWrong() {
        val hashed = SecurityManager.hashPassword("MonMotDePasse!2026".toCharArray())
        assertTrue(SecurityManager.verifyPassword("MonMotDePasse!2026".toCharArray(), hashed.hashBase64, hashed.saltBase64))
        assertFalse(SecurityManager.verifyPassword("MauvaisMotDePasse".toCharArray(), hashed.hashBase64, hashed.saltBase64))
    }

    @Test
    fun pairingToken_isUniqueAndExpiresInFiveMinutes() {
        val (t1, exp1) = SecurityManager.generateOneTimePairingToken()
        val (t2, _) = SecurityManager.generateOneTimePairingToken()
        assertNotEquals(t1, t2)
        val delta = exp1 - System.currentTimeMillis()
        assertTrue(delta in 290_000L..305_000L)
    }

    @Test
    fun attachmentValidation_checksMagicBytes() {
        val pdfBytes = "%PDF-1.7\ncontent".toByteArray()
        val okRes = SecurityManager.validateAttachment("contrat.pdf", pdfBytes.size.toLong(), ByteArrayInputStream(pdfBytes))
        assertTrue(okRes.valid)
        assertEquals("PDF", okRes.detectedType)

        val exeBytes = byteArrayOf(0x4D, 0x5A, 0x90.toByte(), 0x00)
        val badRes = SecurityManager.validateAttachment("faux.pdf", exeBytes.size.toLong(), ByteArrayInputStream(exeBytes))
        assertFalse(badRes.valid)
        assertEquals("BLOCKED", badRes.detectedType)
    }

    @Test
    fun safeHttpsUrl_blocksPlainPublicHttp() {
        assertTrue(SecurityManager.isSafeHttpsUrl("https://sync.mon-entreprise.dz"))
        assertTrue(SecurityManager.isSafeHttpsUrl("http://192.168.1.50:8000"))
        assertFalse(SecurityManager.isSafeHttpsUrl("http://public-server.com"))
    }
}
