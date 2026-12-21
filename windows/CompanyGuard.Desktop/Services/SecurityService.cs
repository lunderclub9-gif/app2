using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using CompanyGuard.Desktop.Models;

namespace CompanyGuard.Desktop.Services;

/// <summary>
/// Services cryptographiques compatibles octet par octet avec SecurityManager.kt (Android).
/// - Hachage mots de passe : PBKDF2-HMAC-SHA256 (210 000 itérations, format v2$210000$&lt;salt&gt;)
/// - Sauvegarde portable : COMPANY_GUARD_ENC_V3 (PBKDF2-HMAC-SHA256 210k + sel 32 octets + AES-256-GCM + AAD)
/// - Contrôle fichier : empreinte SHA-256 + validation octets magiques
/// </summary>
public static class SecurityService
{
    public const int Pbkdf2Iterations = 210_000;
    public const int LegacyPbkdf2Iterations = 100_000;
    private const string SaltVersionPrefix = "v2$";
    private const int KeyBytes = 32;
    private const int SaltBytes = 16;

    public const string BackupEnvelopeFormat = "COMPANY_GUARD_ENC_V3";
    public const int BackupSchemaVersion = 3;
    public const string BackupKdfAlgo = "PBKDF2WithHmacSHA256";
    public const int BackupKdfIterations = 210_000;
    public const int BackupSaltBytes = 32;
    public const int GcmIvBytes = 12;
    public const int GcmTagBytes = 16;
    public const int BackupMinPasswordLen = 8;
    public const long MaxBackupEnvelopeBytes = 64L * 1024L * 1024L;
    public const long MaxAttachmentBytes = 15L * 1024L * 1024L;
    public const long PairingTokenTtlMs = 5L * 60L * 1000L;

    public sealed record PasswordHashResult(string HashBase64, string SaltStored, int Iterations);

    public sealed record DecryptedBackupEnvelope(
        string PlainJson,
        string CompanyId,
        long CreatedAtMs,
        int SchemaVersion,
        string Kdf,
        int Iterations,
        string Cipher
    );

    public sealed record FileValidationResult(bool Valid, string DetectedType, string? ErrorMessage = null);

    public static PasswordHashResult HashPassword(string password, byte[]? existingSalt = null, int iterations = Pbkdf2Iterations)
    {
        var salt = existingSalt ?? RandomNumberGenerator.GetBytes(SaltBytes);
        var passwordBytes = Encoding.UTF8.GetBytes(password);
        byte[]? derived = null;
        try
        {
            derived = Rfc2898DeriveBytes.Pbkdf2(passwordBytes, salt, iterations, HashAlgorithmName.SHA256, KeyBytes);
            var saltB64 = Convert.ToBase64String(salt);
            var storedSalt = existingSalt is null ? $"{SaltVersionPrefix}{iterations}${saltB64}" : saltB64;
            return new PasswordHashResult(Convert.ToBase64String(derived), storedSalt, iterations);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(passwordBytes);
            if (derived is not null) CryptographicOperations.ZeroMemory(derived);
        }
    }

    public static bool VerifyPassword(string password, string storedHashBase64, string storedSalt)
    {
        try
        {
            var (salt, iterations) = ParseStoredSalt(storedSalt);
            var expected = Convert.FromBase64String(storedHashBase64);
            var actualResult = HashPassword(password, salt, iterations);
            var actual = Convert.FromBase64String(actualResult.HashBase64);
            return CryptographicOperations.FixedTimeEquals(expected, actual);
        }
        catch
        {
            return false;
        }
    }

    public static (byte[] Salt, int Iterations) ParseStoredSalt(string storedSalt)
    {
        if (storedSalt.StartsWith(SaltVersionPrefix, StringComparison.Ordinal))
        {
            var parts = storedSalt[SaltVersionPrefix.Length..].Split('$', 2);
            if (parts.Length != 2) throw new FormatException("Format de sel invalide.");
            var iterations = int.Parse(parts[0]);
            if (iterations is < 50_000 or > 1_000_000) throw new ArgumentOutOfRangeException(nameof(storedSalt));
            return (Convert.FromBase64String(parts[1]), iterations);
        }
        return (Convert.FromBase64String(storedSalt), LegacyPbkdf2Iterations);
    }

    public static bool NeedsPasswordRehash(string storedSalt)
    {
        try { return ParseStoredSalt(storedSalt).Iterations < Pbkdf2Iterations; }
        catch { return true; }
    }

    public static string Sha256Hex(byte[] data)
    {
        var hash = SHA256.HashData(data);
        return Convert.ToHexString(hash).ToLowerInvariant();
    }

    public static string Sha256Hex(string text) => Sha256Hex(Encoding.UTF8.GetBytes(text));

    public static (string Token, long ExpiresAtMs) GenerateOneTimePairingToken()
    {
        var bytes = RandomNumberGenerator.GetBytes(24);
        var token = Convert.ToBase64String(bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');
        return (token, Formatters.NowMs() + PairingTokenTtlMs);
    }

    public static (bool Ok, string Message, PairingTokenState? Updated) ValidatePairingToken(
        PairingTokenState? session,
        string candidateToken,
        long? nowMs = null)
    {
        var now = nowMs ?? Formatters.NowMs();
        if (session is null) return (false, "Aucun jeton d'appairage actif.", null);
        if (session.Revoked) return (false, "Ce jeton d'appairage a été révoqué.", null);
        if (session.Consumed) return (false, "Ce jeton d'appairage a déjà été utilisé (usage unique).", null);
        if (session.IsExpired(now)) return (false, "Ce jeton d'appairage a expiré (validité 5 minutes).", null);

        var expected = Encoding.UTF8.GetBytes(session.Token);
        var actual = Encoding.UTF8.GetBytes((candidateToken ?? "").Trim());
        if (!CryptographicOperations.FixedTimeEquals(expected, actual))
            return (false, "Jeton d'appairage invalide.", null);

        return (true, "Jeton validé (usage unique).", session with { Consumed = true });
    }

    public static string GenerateDeviceCode()
    {
        const string chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        var sb = new StringBuilder(9);
        for (var i = 0; i < 8; i++)
        {
            if (i == 4) sb.Append('-');
            sb.Append(chars[RandomNumberGenerator.GetInt32(chars.Length)]);
        }
        return sb.ToString();
    }

    private static byte[] BuildBackupAad(string companyId, long createdAtMs)
        => Encoding.UTF8.GetBytes($"COMPANY_GUARD_V3|{companyId}|{createdAtMs}");

    public static byte[] EncryptPortableBackup(
        string plainJson,
        string password,
        string companyId,
        long? createdAtMs = null,
        int iterations = BackupKdfIterations)
    {
        if (string.IsNullOrEmpty(password) || password.Length < BackupMinPasswordLen)
            throw new ArgumentException($"Le mot de passe de sauvegarde doit contenir au moins {BackupMinPasswordLen} caractères.");

        var createdAt = createdAtMs ?? Formatters.NowMs();
        var salt = RandomNumberGenerator.GetBytes(BackupSaltBytes);
        var iv = RandomNumberGenerator.GetBytes(GcmIvBytes);
        var pwdBytes = Encoding.UTF8.GetBytes(password);
        byte[]? key = null;
        try
        {
            key = Rfc2898DeriveBytes.Pbkdf2(pwdBytes, salt, iterations, HashAlgorithmName.SHA256, KeyBytes);
            var plainBytes = Encoding.UTF8.GetBytes(plainJson);
            var cipherBytes = new byte[plainBytes.Length];
            var tag = new byte[GcmTagBytes];
            using var aes = new AesGcm(key, GcmTagBytes);
            aes.Encrypt(iv, plainBytes, cipherBytes, tag, BuildBackupAad(companyId, createdAt));

            // Format compatible Android Java AES/GCM : ciphertext || tag(16 octets)
            var combined = new byte[cipherBytes.Length + tag.Length];
            Buffer.BlockCopy(cipherBytes, 0, combined, 0, cipherBytes.Length);
            Buffer.BlockCopy(tag, 0, combined, cipherBytes.Length, tag.Length);

            var envelope = new JsonObject
            {
                ["format"] = BackupEnvelopeFormat,
                ["schemaVersion"] = BackupSchemaVersion,
                ["kdf"] = BackupKdfAlgo,
                ["iterations"] = iterations,
                ["saltB64"] = Convert.ToBase64String(salt),
                ["cipher"] = "AES-256-GCM",
                ["ivB64"] = Convert.ToBase64String(iv),
                ["tagBits"] = GcmTagBytes * 8,
                ["companyId"] = companyId,
                ["createdAt"] = createdAt,
                ["ciphertextB64"] = Convert.ToBase64String(combined)
            };
            return Encoding.UTF8.GetBytes(envelope.ToJsonString());
        }
        finally
        {
            CryptographicOperations.ZeroMemory(pwdBytes);
            if (key is not null) CryptographicOperations.ZeroMemory(key);
        }
    }

    public static DecryptedBackupEnvelope DecryptPortableBackup(byte[] envelopeBytes, string password)
    {
        if (envelopeBytes.Length == 0) throw new ArgumentException("Fichier de sauvegarde vide.");
        if (envelopeBytes.Length > MaxBackupEnvelopeBytes) throw new ArgumentException("Fichier de sauvegarde trop volumineux (> 64 Mo).");
        if (string.IsNullOrEmpty(password)) throw new ArgumentException("Veuillez saisir le mot de passe de déchiffrement.");

        var rawText = Encoding.UTF8.GetString(envelopeBytes);
        if (rawText.StartsWith("AESGCM:", StringComparison.Ordinal))
            throw new InvalidOperationException("Ancien format lié à Android Keystore (non portable).");

        using var doc = JsonDocument.Parse(rawText);
        var root = doc.RootElement;
        var format = root.GetProperty("format").GetString();
        if (format != BackupEnvelopeFormat) throw new InvalidDataException("Format de sauvegarde incompatible ou non reconnu.");
        var schemaVersion = root.GetProperty("schemaVersion").GetInt32();
        if (schemaVersion != BackupSchemaVersion) throw new InvalidDataException($"Version de schéma non supportée ({schemaVersion}).");
        var kdf = root.GetProperty("kdf").GetString();
        if (kdf != BackupKdfAlgo) throw new InvalidDataException($"Algorithme KDF non supporté ({kdf}).");
        var iterations = root.GetProperty("iterations").GetInt32();
        if (iterations is < 100_000 or > 1_000_000) throw new InvalidDataException("Nombre d'itérations PBKDF2 invalide.");
        var cipherName = root.GetProperty("cipher").GetString();
        if (cipherName != "AES-256-GCM") throw new InvalidDataException("Algorithme de chiffrement non supporté.");
        var tagBits = root.GetProperty("tagBits").GetInt32();
        if (tagBits != GcmTagBytes * 8) throw new InvalidDataException("Taille de balise d'authentification invalide.");

        var companyId = root.GetProperty("companyId").GetString() ?? "";
        var createdAt = root.GetProperty("createdAt").GetInt64();
        if (string.IsNullOrWhiteSpace(companyId) || createdAt <= 0)
            throw new InvalidDataException("Métadonnées d'en-tête de sauvegarde corrompues.");

        var salt = Convert.FromBase64String(root.GetProperty("saltB64").GetString() ?? "");
        var iv = Convert.FromBase64String(root.GetProperty("ivB64").GetString() ?? "");
        var combined = Convert.FromBase64String(root.GetProperty("ciphertextB64").GetString() ?? "");
        if (salt.Length < 16 || iv.Length != GcmIvBytes || combined.Length <= GcmTagBytes)
            throw new InvalidDataException("Sauvegarde tronquée ou corrompue.");

        var cipherLen = combined.Length - GcmTagBytes;
        var cipherBytes = combined[..cipherLen];
        var tag = combined[cipherLen..];
        var pwdBytes = Encoding.UTF8.GetBytes(password);
        byte[]? key = null;
        try
        {
            key = Rfc2898DeriveBytes.Pbkdf2(pwdBytes, salt, iterations, HashAlgorithmName.SHA256, KeyBytes);
            var plainBytes = new byte[cipherLen];
            using var aes = new AesGcm(key, GcmTagBytes);
            aes.Decrypt(iv, cipherBytes, tag, plainBytes, BuildBackupAad(companyId, createdAt));
            return new DecryptedBackupEnvelope(
                Encoding.UTF8.GetString(plainBytes),
                companyId,
                createdAt,
                schemaVersion,
                kdf!,
                iterations,
                cipherName!
            );
        }
        catch (CryptographicException ex)
        {
            throw new CryptographicException("Mot de passe incorrect ou sauvegarde falsifiée (échec d'authentification AES-256-GCM).", ex);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(pwdBytes);
            if (key is not null) CryptographicOperations.ZeroMemory(key);
        }
    }

    public static FileValidationResult ValidateAttachment(string fileName, long sizeBytes, Stream stream)
    {
        if (sizeBytes > MaxAttachmentBytes)
            return new FileValidationResult(false, "UNKNOWN", "Fichier trop volumineux (max 15 Mo).");

        var header = new byte[16];
        var read = stream.Read(header, 0, header.Length);
        if (read <= 0)
            return new FileValidationResult(false, "UNKNOWN", "Fichier vide ou illisible.");

        var lower = fileName.ToLowerInvariant();
        var isExe = read >= 2 && header[0] == 0x4D && header[1] == 0x5A;
        var isElf = read >= 4 && header[0] == 0x7F && header[1] == 0x45 && header[2] == 0x4C && header[3] == 0x46;
        if (isExe || isElf || lower.EndsWith(".exe") || lower.EndsWith(".dll") || lower.EndsWith(".bat")
            || lower.EndsWith(".ps1") || lower.EndsWith(".apk") || lower.EndsWith(".dex") || lower.EndsWith(".sh"))
        {
            return new FileValidationResult(false, "BLOCKED", "Format exécutable interdit pour des raisons de sécurité.");
        }

        if (read >= 4 && header[0] == 0x25 && header[1] == 0x50 && header[2] == 0x44 && header[3] == 0x46)
            return new FileValidationResult(true, "PDF");
        if (read >= 8 && header[0] == 0x89 && header[1] == 0x50 && header[2] == 0x4E && header[3] == 0x47)
            return new FileValidationResult(true, "PNG");
        if (read >= 3 && header[0] == 0xFF && header[1] == 0xD8 && header[2] == 0xFF)
            return new FileValidationResult(true, "JPEG");
        if (read >= 4 && header[0] == 0x50 && header[1] == 0x4B && header[2] == 0x03 && header[3] == 0x04)
            return new FileValidationResult(true, "OFFICE");
        if (lower.EndsWith(".txt") || lower.EndsWith(".csv"))
            return new FileValidationResult(true, "TEXTE");

        return new FileValidationResult(false, "UNKNOWN", "Type non autorisé. Utilisez PDF, PNG, JPEG, DOCX/XLSX, TXT ou CSV.");
    }

    public static bool IsSafeHttpsUrl(string url)
    {
        var trimmed = (url ?? "").Trim();
        return trimmed.StartsWith("https://", StringComparison.OrdinalIgnoreCase)
            || trimmed.StartsWith("http://192.168.", StringComparison.OrdinalIgnoreCase)
            || trimmed.StartsWith("http://10.", StringComparison.OrdinalIgnoreCase)
            || trimmed.StartsWith("http://127.0.0.1", StringComparison.OrdinalIgnoreCase)
            || trimmed.StartsWith("http://localhost", StringComparison.OrdinalIgnoreCase);
    }
}
