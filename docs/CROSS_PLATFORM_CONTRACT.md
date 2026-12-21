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
- `GET /auth/v1/health` (déjà testé réellement par Android via OkHttp)
- `POST /auth/v1/token?grant_type=password` (connexion centrale JWT)
- `POST /rest/v1/rpc/claim_pairing_token` (consommation atomique QR 5 min)
- `POST /rest/v1/sync_operations` (ingestion idempotente outbox)
- `GET /rest/v1/<table>?company_id=eq.<uuid>&updated_at=gt.<checkpoint>` (récupération incrémentale)

## 5. Écarts détectés & corrigés pendant l'audit
- `docs/DATABASE_SCHEMA.sql` ne contenait pas encore `doc_attachments`, `tasks`, `appointments`, `stock_movements`, `sync_operations` → **corrigé en v2**.
- `backup` Android ne sauvegardait que des résumés partiels sans fonction de restauration → **corrigé** (sauvegarde complète + prévisualisation + restauration atomique transactionnelle).
- Vérification d'intégrité SHA-256 documentaire absente de l'UI → **corrigé**.
- État d'expiration/révocation du jeton QR non affiché → **corrigé**.
