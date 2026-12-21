package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.security.SecurityManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun passwordHash_usesVersioned210k_andVerifiesLegacy100k() {
        val pwd = "MonMotDePasse!2026".toCharArray()
        val hashed = SecurityManager.hashPassword(pwd)
        // Vérifie l'effacement du CharArray en mémoire
        assertTrue(pwd.all { it == '\u0000' })
        assertTrue(hashed.saltBase64.startsWith("v2$210000$"))
        assertFalse(SecurityManager.needsPasswordRehash(hashed.saltBase64))
        assertTrue(SecurityManager.verifyPassword("MonMotDePasse!2026".toCharArray(), hashed.hashBase64, hashed.saltBase64))
        assertFalse(SecurityManager.verifyPassword("MauvaisMotDePasse".toCharArray(), hashed.hashBase64, hashed.saltBase64))

        // Rétrocompatibilité compte legacy 100 000 itérations
        val legacy = SecurityManager.hashPassword(
            "AncienPass2025".toCharArray(),
            existingSalt = ByteArray(16) { it.toByte() },
            iterations = SecurityManager.LEGACY_PBKDF2_ITERATIONS
        )
        assertTrue(SecurityManager.needsPasswordRehash(legacy.saltBase64))
        assertTrue(SecurityManager.verifyPassword("AncienPass2025".toCharArray(), legacy.hashBase64, legacy.saltBase64))
    }

    @Test
    fun portableBackupCrypto_rejectsLegacyFormatAndShortPasswords() {
        assertTrue(
            SecurityManager.encryptPortableBackup("{}", "short".toCharArray(), "c1").isFailure
        )
        assertTrue(
            SecurityManager.decryptPortableBackup("AESGCM:old".toByteArray(), "ValidPassword1!".toCharArray()).isFailure
        )
        val enc = SecurityManager.encryptPortableBackup(
            """{"ok":true}""", "StrongBackup#2026".toCharArray(), "cmp-99", 1700000000000L
        ).getOrThrow()
        val dec = SecurityManager.decryptPortableBackup(enc, "StrongBackup#2026".toCharArray()).getOrThrow()
        assertEquals("""{"ok":true}""", dec.plainJson)
        assertEquals("cmp-99", dec.companyId)
        assertEquals(210_000, dec.iterations)
    }

    @Test
    fun sessionLifecycle_expiresAndRefreshesCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val now = 1_700_000_000_000L
        SecurityManager.saveSessionSecurely(context, "u-1", "c-1", ttlMs = 10_000L, nowMs = now)
        assertNotNull(SecurityManager.loadSessionInfo(context, nowMs = now + 5_000L))
        // Expirée
        assertNull(SecurityManager.loadSessionInfo(context, nowMs = now + 11_000L))

        // Refresh prolonge le TTL
        SecurityManager.saveSessionSecurely(context, "u-1", "c-1", ttlMs = 10_000L, nowMs = now)
        val refreshed = SecurityManager.refreshSessionIfValid(context, nowMs = now + 8_000L)
        assertNotNull(refreshed)
        assertTrue(refreshed!!.expiresAtMs > now + 10_000L)
        SecurityManager.clearSession(context)
        assertNull(SecurityManager.loadSessionInfo(context, nowMs = now + 8_000L))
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
