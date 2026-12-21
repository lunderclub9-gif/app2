# Guide d'installation manuelle du serveur central (plus tard)

**Aucun serveur, conteneur Docker, base PostgreSQL ou instance Supabase n'est installé ni démarré dans ce dépôt.**

## 1. Architecture recommandée (gratuite et auto-hébergeable)
- **Supabase auto-hébergé** (PostgreSQL + Auth + Storage + Realtime)
- **Reverse proxy HTTPS/TLS** (Caddy avec certificat Let's Encrypt automatique) **OU** VPN privé **WireGuard** (fortement recommandé pour ne rien exposer publiquement).
- Ne **jamais** exposer le port `5432` (PostgreSQL) sur Internet.
- Ne **jamais** intégrer la clé `service_role` ni le `POSTGRES_PASSWORD` dans l'APK Android, dans l'exécutable Windows ou dans Git.

## 2. Étapes sur votre VPS / serveur Linux dédié
1. Installer Docker Engine & Docker Compose (`docker compose version`), puis cloner `supabase/supabase` (`docker/`).
2. Générer des secrets forts et configurer `.env` (`JWT_SECRET`, `ANON_KEY`, `SERVICE_ROLE_KEY`, `POSTGRES_PASSWORD`, `SITE_URL`, `API_EXTERNAL_URL=https://sync.votre-domaine.tld`).
3. Démarrer la pile Supabase (`docker compose up -d`) et vérifier `GET https://sync.votre-domaine.tld/auth/v1/health`.
4. Dans Supabase Studio → **SQL Editor**, exécuter dans cet ordre exact :
   1. `docs/DATABASE_SCHEMA.sql` (tables + index + RPC atomiques `claim_pairing_token`, `revoke_pairing_token`, `record_sync_operation`)
   2. `docs/RLS_POLICIES.sql` (isolation multi-tenant + RBAC sur les 16 tables)
   3. `docs/STORAGE_POLICIES.sql` (bucket privé `company-documents`, limite 15 Mo)
   4. `docs/REALTIME_CONFIGURATION.sql` (publication temps réel)
5. Configurer Caddy (HTTPS TLS strict, redirection HTTP→HTTPS) ou WireGuard.
6. Créer les comptes utilisateurs dans Supabase Auth et les associer dans `public.company_members` (avec le `company_id` UUID local existant pour préserver les données hors ligne sans duplication).
7. Dans Android et Windows **Paramètres & Sync**, saisir l'URL HTTPS et lancer **Tester connexion**.
8. Tester la synchronisation avec un compte `LECTEUR` (doit échouer en écriture RLS) et un compte `GESTIONNAIRE`/`ADMIN`, ainsi que l'expiration (5 min), la révocation et la réutilisation d'un jeton QR via `claim_pairing_token`.

## 3. Sauvegardes serveur recommandées
- `pg_dump` quotidien chiffré + sauvegarde du volume Storage `company-documents` hors serveur.
- Conserver également des sauvegardes portables `.cgbak` (`COMPANY_GUARD_ENC_V3`) exportées depuis Android ou Windows.
