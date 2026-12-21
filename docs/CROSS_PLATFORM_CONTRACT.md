# Contrat inter-plateformes — COMPANY GUARD V2 (Android ↔ Windows ↔ Supabase)

## 1. Identité, Multi-tenant et Rôles
- **Identifiant entreprise (`company_id`)** : UUID v4 stable généré à la création locale (`LOCAL_ONLY`), conservé lors de la migration vers le serveur central (`CENTRAL_LINKED`) afin d'éviter toute duplication.
- **Identifiant utilisateur (`user_id`)** : UUID v4 local migrable vers `auth.users.id` (Supabase Auth). Ne jamais confondre un compte local hors ligne avec un compte central actif.
- **Rôles autorisés** : `PROPRIÉTAIRE`, `ADMIN`, `GESTIONNAIRE`, `LECTEUR`.
  - `PROPRIÉTAIRE` / `ADMIN` : gestion appareils, révocation, suppression définitive corbeille, restauration sauvegarde, paramètres serveur.
  - `GESTIONNAIRE` : création / modification / suppression réversible (corbeille) des données métiers.
  - `LECTEUR` : consultation seule.

## 2. Format des enregistrements et Synchronisation
- **Clé primaire** : UUID v4 (chaîne standard `xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx`).
- **Tombstones** : `is_deleted BOOLEAN`, `deleted_at TIMESTAMPTZ` (aucune suppression physique silencieuse).
- **Concurrence optimiste** : champ entier `version` incrémenté à chaque modification locale.
- **File durable `sync_outbox`** : chaque opération contient `idempotency_key` (UUID v4), `entity_type`, `entity_id`, `operation` (`CREATE|UPDATE|SOFT_DELETE|RESTORE|HARD_DELETE`), `payload_json`, `status`.
- **Résolution de conflits** : si `server.version > client.base_version`, l'opération est placée dans `sync_conflicts` pour résolution manuelle explicite (`GARDER_LOCAL` ou `GARDER_SERVEUR`).

## 3. Appareils et Appairage QR (optionnel)
- **Connexion sans QR** : e-mail + mot de passe identiques sur Windows et Android via Supabase Auth (fonctionne à distance partout dans le monde).
- **Jeton QR unique** : 24 octets aléatoires `SecureRandom` encodés Base64URL, expiration **5 minutes**, usage unique (`consumed_at`), stocké côté serveur uniquement sous forme de condensat **SHA-256** (`token_hash`). Aucun secret `service_role` n'est jamais inclus.

## 4. Endpoints API futurs
- `GET /auth/v1/health` (déjà testé réellement par Android via OkHttp et prévu côté Windows `SyncClientService`)
- `POST /auth/v1/token?grant_type=password` (connexion centrale JWT)
- `POST /rest/v1/rpc/claim_pairing_token` (consommation atomique QR 5 min — définie dans `DATABASE_SCHEMA.sql`)
- `POST /rest/v1/rpc/revoke_pairing_token` (révocation admin — définie dans `DATABASE_SCHEMA.sql`)
- `POST /rest/v1/rpc/record_sync_operation` (ingestion idempotente outbox — définie dans `DATABASE_SCHEMA.sql`)
- `GET /rest/v1/<table>?company_id=eq.<uuid>&updated_at=gt.<checkpoint>` (récupération incrémentale)

## 5. Sauvegarde portable inter-plateformes (`COMPANY_GUARD_ENC_V3`)
- Voir la spécification complète dans `docs/BACKUP_FORMAT.md`.
- PBKDF2-HMAC-SHA256 (210 000 itérations, sel aléatoire 32 octets) + AES-256-GCM (IV 12 octets, tag 128 bits) + AAD `COMPANY_GUARD_V3|<companyId>|<createdAt>`.
- Identique octet par octet entre Android (`BackupManager.kt`) et Windows (`BackupService.cs`).

## 6. Écarts détectés & corrigés
- `docs/DATABASE_SCHEMA.sql` complété avec `doc_attachments`, `tasks`, `appointments`, `stock_movements`, `sync_operations` et les RPC atomiques `claim_pairing_token`, `revoke_pairing_token`, `record_sync_operation`.
- `docs/RLS_POLICIES.sql` complété pour couvrir les 16 tables avec contrôle de rôle (`PROPRIÉTAIRE`/`ADMIN`/`GESTIONNAIRE`/`LECTEUR`).
- Sauvegarde Android migrée vers `COMPANY_GUARD_ENC_V3` portable (indépendante d'Android Keystore) avec pièces jointes et restauration atomique.
- Bug de double appel `HashPassword` lors du rehash legacy corrigé dans Windows `DatabaseService.cs`.

