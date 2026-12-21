# COMPANY GUARD V2 — Référence API

La spécification formelle OpenAPI 3.1 se trouve dans `server/openapi.yaml`.

## Endpoints principaux

| Méthode | Chemin | Auth | Rôle |
|---|---|---|---|
| `GET` | `/api/health`, `/auth/v1/health`, `/api/ready` | Public | Santé & disponibilité base SQLite WAL |
| `POST` | `/api/auth/setup-owner` | Public (1 fois) | Création initiale propriétaire & entreprise |
| `POST` | `/api/auth/login` | Public | Connexion (retourne `accessToken`, `refreshToken`, `deviceId`) |
| `POST` | `/api/auth/refresh` | Public | Rotation du refresh token |
| `POST` | `/api/auth/logout` | Bearer | Révocation immédiate de la session |
| `GET` | `/api/auth/me` | Bearer | Profil, entreprise et appareil |
| `POST` | `/api/pairing/create` | Bearer (`PROPRIÉTAIRE`/`ADMIN`) | Jeton QR unique (5 min) |
| `POST` | `/api/pairing/claim` | Jeton QR | Consommation atomique unique |
| `POST` | `/api/pairing/revoke` | Bearer (`PROPRIÉTAIRE`/`ADMIN`) | Révocation jeton |
| `GET` | `/api/devices` | Bearer | Appareils de la société |
| `POST` | `/api/devices/:id/revoke` | Bearer (`PROPRIÉTAIRE`/`ADMIN`) | Révocation appareil & sessions |
| `POST` | `/api/sync/push` | Bearer (écriture) | Push idempotent (`APPLIED`, `DUPLICATE`, `CONFLICT`, `REJECTED`) |
| `GET` | `/api/sync/pull?companyId=...&since=...` | Bearer | Changements incrémentaux |
| `GET/POST/PUT/DELETE` | `/api/records/:entityType` | Bearer | CRUD métier + recalcul facture serveur |
| `POST` | `/api/documents/upload` | Bearer (écriture) | Upload vérifié (magic bytes, SHA-256, 15 Mo) |
| `GET` | `/api/documents/:id/download` | Bearer | Téléchargement sécurisé (`X-SHA256`) |
| `GET` | `/api/audit` | Bearer | Journal d'audit de la société |
