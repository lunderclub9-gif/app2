package com.example.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.InputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

object SecurityManager {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val MASTER_KEY_ALIAS = "company_guard_master_aes256"
    private const val PBKDF2_ALGO = "PBKDF2WithHmacSHA256"
    private const val PBKDF2_ITERATIONS = 100_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    const val MAX_ATTACHMENT_BYTES = 15L * 1024L * 1024L

    private val secureRandom = SecureRandom()

    data class PasswordHashResult(val hashBase64: String, val saltBase64: String)

    fun hashPassword(password: CharArray, existingSalt: ByteArray? = null): PasswordHashResult {
        val salt = existingSalt ?: ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val spec = PBEKeySpec(password, salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        val factory = SecretKeyFactory.getInstance(PBKDF2_ALGO)
        val derived = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return PasswordHashResult(
            hashBase64 = Base64.encodeToString(derived, Base64.NO_WRAP),
            saltBase64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        )
    }

    fun verifyPassword(password: CharArray, storedHashBase64: String, storedSaltBase64: String): Boolean {
        return try {
            val salt = Base64.decode(storedSaltBase64, Base64.NO_WRAP)
            val expected = Base64.decode(storedHashBase64, Base64.NO_WRAP)
            val actual = Base64.decode(hashPassword(password, salt).hashBase64, Base64.NO_WRAP)
            MessageDigest.isEqual(expected, actual)
        } catch (_: Exception) {
            false
        }
    }

    data class PairingTokenState(
        val token: String,
        val expiresAt: Long,
        val companyId: String,
        val consumed: Boolean = false,
        val revoked: Boolean = false
    ) {
        fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs >= expiresAt
        fun isUsable(nowMs: Long = System.currentTimeMillis()): Boolean = !consumed && !revoked && !isExpired(nowMs)
    }

    object RolePermissions {
        fun canManageDevices(role: String): Boolean = role == "PROPRIÉTAIRE" || role == "ADMIN"
        fun canPermanentlyDelete(role: String): Boolean = role == "PROPRIÉTAIRE" || role == "ADMIN"
        fun canRestoreBackup(role: String): Boolean = role == "PROPRIÉTAIRE" || role == "ADMIN"
        fun canEditServerSettings(role: String): Boolean = role == "PROPRIÉTAIRE" || role == "ADMIN"
        fun canWriteBusinessRecords(role: String): Boolean = role != "LECTEUR"
    }

    fun generateOneTimePairingToken(): Pair<String, Long> {
        val bytes = ByteArray(24)
        secureRandom.nextBytes(bytes)
        val token = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val expiresAt = System.currentTimeMillis() + 5L * 60L * 1000L // 5 minutes
        return token to expiresAt
    }

    fun validatePairingToken(
        session: PairingTokenState?,
        candidateToken: String,
        nowMs: Long = System.currentTimeMillis()
    ): Result<PairingTokenState> {
        if (session == null) return Result.failure(IllegalStateException("Aucun jeton d'appairage actif."))
        if (session.revoked) return Result.failure(SecurityException("Ce jeton d'appairage a été révoqué."))
        if (session.consumed) return Result.failure(SecurityException("Ce jeton d'appairage a déjà été utilisé (usage unique)."))
        if (session.isExpired(nowMs)) return Result.failure(SecurityException("Ce jeton d'appairage a expiré (validité 5 minutes)."))
        val expected = session.token.toByteArray(Charsets.UTF_8)
        val actual = candidateToken.trim().toByteArray(Charsets.UTF_8)
        if (!MessageDigest.isEqual(expected, actual)) {
            return Result.failure(SecurityException("Jeton d'appairage invalide."))
        }
        return Result.success(session.copy(consumed = true))
    }

    fun isKeystoreAvailable(): Boolean {
        return try {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun generateDeviceCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return buildString {
            repeat(8) {
                if (it == 4) append('-')
                append(chars[secureRandom.nextInt(chars.length)])
            }
        }
    }

    fun sha256Hex(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(MASTER_KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            MASTER_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    fun encryptWithKeystore(plainText: String): String {
        val key = getOrCreateMasterKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + cipherBytes.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    fun decryptWithKeystore(encryptedBase64: String): String? {
        return try {
            val combined = Base64.decode(encryptedBase64, Base64.NO_WRAP)
            if (combined.size <= GCM_IV_BYTES) return null
            val iv = combined.copyOfRange(0, GCM_IV_BYTES)
            val payload = combined.copyOfRange(GCM_IV_BYTES, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val spec = GCMParameterSpec(GCM_TAG_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), spec)
            String(cipher.doFinal(payload), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun saveSessionSecurely(context: Context, userId: String, companyId: String) {
        val prefs = context.getSharedPreferences("cg_secure_session", Context.MODE_PRIVATE)
        val raw = "$userId|$companyId|${System.currentTimeMillis()}"
        val stored = try {
            "KS:" + encryptWithKeystore(raw)
        } catch (_: Exception) {
            // Uniquement en secours si Keystore indisponible sur un environnement de test JVM
            "PLAIN_TEST:" + Base64.encodeToString(raw.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }
        prefs.edit().putString("active_session", stored).apply()
    }

    fun loadSessionSecurely(context: Context): Pair<String, String>? {
        val prefs = context.getSharedPreferences("cg_secure_session", Context.MODE_PRIVATE)
        val stored = prefs.getString("active_session", null) ?: return null
        val raw = when {
            stored.startsWith("KS:") -> decryptWithKeystore(stored.removePrefix("KS:"))
            stored.startsWith("PLAIN_TEST:") -> try {
                String(Base64.decode(stored.removePrefix("PLAIN_TEST:"), Base64.NO_WRAP), Charsets.UTF_8)
            } catch (_: Exception) {
                null
            }
            else -> null
        } ?: return null
        val parts = raw.split("|")
        return if (parts.size >= 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
            parts[0] to parts[1]
        } else null
    }

    fun clearSession(context: Context) {
        val prefs = context.getSharedPreferences("cg_secure_session", Context.MODE_PRIVATE)
        prefs.edit().remove("active_session").apply()
    }

    data class FileValidationResult(
        val valid: Boolean,
        val detectedType: String,
        val errorMessage: String? = null
    )

    /**
     * Valide un fichier via ses octets magiques (signature binaire) et sa taille,
     * sans faire confiance uniquement à l'extension du fichier.
     */
    fun validateAttachment(fileName: String, sizeBytes: Long, inputStream: InputStream?): FileValidationResult {
        if (sizeBytes > MAX_ATTACHMENT_BYTES) {
            return FileValidationResult(false, "UNKNOWN", "Fichier trop volumineux (max 15 Mo).")
        }
        val header = ByteArray(16)
        val read = try {
            inputStream?.read(header) ?: 0
        } catch (_: Exception) {
            return FileValidationResult(false, "UNKNOWN", "Impossible de lire l'en-tête du fichier.")
        }
        if (read <= 0) {
            return FileValidationResult(false, "UNKNOWN", "Fichier vide ou illisible.")
        }
        val lowerName = fileName.lowercase()
        val isPdf = read >= 4 && header[0] == 0x25.toByte() && header[1] == 0x50.toByte() &&
            header[2] == 0x44.toByte() && header[3] == 0x46.toByte()
        val isPng = read >= 8 && header[0] == 0x89.toByte() && header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() && header[3] == 0x47.toByte()
        val isJpeg = read >= 3 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() &&
            header[2] == 0xFF.toByte()
        val isZipOffice = read >= 4 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() && header[3] == 0x04.toByte()
        val isLegacyExe = read >= 2 && header[0] == 0x4D.toByte() && header[1] == 0x5A.toByte()
        val isElf = read >= 4 && header[0] == 0x7F.toByte() && header[1] == 0x45.toByte() &&
            header[2] == 0x4C.toByte() && header[3] == 0x46.toByte()

        if (isLegacyExe || isElf || lowerName.endsWith(".apk") || lowerName.endsWith(".dex") || lowerName.endsWith(".sh")) {
            return FileValidationResult(false, "BLOCKED", "Format exécutable interdit pour des raisons de sécurité.")
        }

        return when {
            isPdf -> FileValidationResult(true, "PDF")
            isPng -> FileValidationResult(true, "PNG")
            isJpeg -> FileValidationResult(true, "JPEG")
            isZipOffice -> FileValidationResult(true, "OFFICE")
            lowerName.endsWith(".txt") || lowerName.endsWith(".csv") -> FileValidationResult(true, "TEXTE")
            else -> FileValidationResult(false, "UNKNOWN", "Type non autorisé. Utilisez PDF, PNG, JPEG, DOCX/XLSX, TXT ou CSV.")
        }
    }

    fun isSafeHttpsUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("https://") ||
            trimmed.startsWith("http://192.168.") ||
            trimmed.startsWith("http://10.") ||
            trimmed.startsWith("http://127.0.0.1") ||
            trimmed.startsWith("http://localhost")
    }
}
