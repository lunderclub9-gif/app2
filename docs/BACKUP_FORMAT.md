# Format de sauvegarde portable chiffrée — `COMPANY_GUARD_ENC_V3`

Ce format garantit l'**interopérabilité octet par octet** entre :
- **Android** (`SecurityManager.kt` / `BackupManager.kt`)
- **Windows Desktop** (`SecurityService.cs` / `BackupService.cs`)

Les sauvegardes ne dépendent **jamais** d'une clé Android Keystore ou DPAPI non exportable : elles peuvent être restaurées après réinstallation ou sur un autre appareil à l'aide de la phrase secrète.

## 1. Enveloppe externe JSON (`.cgbak`)

```json
{
  "format": "COMPANY_GUARD_ENC_V3",
  "schemaVersion": 3,
  "kdf": "PBKDF2WithHmacSHA256",
  "iterations": 210000,
  "saltB64": "<32 octets aléatoires Base64>",
  "cipher": "AES-256-GCM",
  "ivB64": "<12 octets aléatoires Base64>",
  "tagBits": 128,
  "companyId": "<UUID v4>",
  "createdAt": 1766270000000,
  "ciphertextB64": "<ciphertext || tag_gcm_16_octets en Base64>"
}
```

- **Dérivation de clé (KDF)** : `PBKDF2WithHmacSHA256`, **210 000 itérations**, sel CSPRNG **32 octets**, clé dérivée **256 bits**.
- **Mot de passe minimal** : 8 caractères.
- **Taille maximale enveloppe** : 64 Mo.
- **Authentification AEAD** : `AES-256-GCM` avec balise 128 bits (`16 octets`) concaténée en fin de `ciphertextB64` (convention native Java `AES/GCM/NoPadding` ; assemblée/séparée explicitement sous .NET `AesGcm`).
- **Données associées authentifiées (AAD)** : UTF-8 strict de `COMPANY_GUARD_V3|<companyId>|<createdAt>`. Toute altération de `companyId` ou `createdAt` dans l'en-tête provoque l'échec immédiat du déchiffrement GCM.

## 2. Charge utile interne (`COMPANY_GUARD_BACKUP_PAYLOAD_V3`)
Après déchiffrement, le JSON contient :
- `company` (paramètres entreprise, devise, TVA, mode espace de travail)
- `userAccounts`, `devices` (sans activer `isCurrentDevice` lors de la restauration)
- `employees`, `vehicles`, `equipment`, `contracts` (enregistrements actifs + corbeille)
- `documents` (métadonnées + octets `contentB64` + `sha256Hash`)
- `tasks`, `appointments`, `stock`, `stockMovements`, `invoices`
- `reminderStates`, `syncOutbox`, `syncConflicts`, `auditLogs`

## 3. Intégrité vs Confidentialité / Authenticité
- **Empreinte SHA-256 du fichier `.cgbak`** : détecte une corruption accidentelle, une troncature disque ou un transfert incomplet **sans mot de passe**. Elle **ne chiffre pas** et ne prouve pas à elle seule l'absence de falsification volontaire si l'empreinte est également modifiée.
- **Chiffrement authentifié AES-256-GCM + AAD** : protège la **confidentialité** et l'**authenticité cryptographique** du contenu et des métadonnées d'en-tête grâce à la phrase secrète.

## 4. Restauration atomique en deux phases
1. Déchiffrement + validation de l'enveloppe et du format interne.
2. Extraction des pièces jointes vers un dossier temporaire et vérification SHA-256 de chaque fichier.
3. Transaction SQLite unique (`db.withTransaction` / `BeginTransaction`) : rollback complet en cas d'erreur sans détruire les données existantes.
4. Copie des pièces jointes vers le répertoire final uniquement **après** le commit SQLite réussi.

## 5. Rejets garantis
- Ancien format `AESGCM:` (lié à Android Keystore) → refusé explicitement.
- Fichier vide, > 64 Mo, tronqué, JSON corrompu, KDF/version/taille de tag inconnus, mot de passe erroné, AAD altéré, ou SHA-256 de pièce jointe invalide → refusé sans altération de la base locale.
