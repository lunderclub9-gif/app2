# Guide d'installation manuelle du serveur central (plus tard)

**Aucun serveur n'est installé ni démarré pendant le développement.**

## Architecture recommandée (gratuite et auto-hébergeable)
- **Supabase auto-hébergé** (PostgreSQL + Auth + Storage + Realtime)
- **Reverse proxy HTTPS/TLS** (Caddy avec certificat Let's Encrypt) **OU** VPN privé **WireGuard** (recommandé pour éviter d'ouvrir PostgreSQL au public).
- Ne jamais exposer le port `5432` (PostgreSQL) sur Internet.
- Ne jamais embarquer la clé `service_role` dans l'APK Android ni dans l'application Windows.

## Étapes ultérieures sur votre serveur dédié / VPS Linux
1. Installer Docker Engine & Docker Compose, cloner le dépôt officiel `supabase/supabase` (`docker/`).
2. Configurer `.env` (`JWT_SECRET`, `ANON_KEY`, `SERVICE_ROLE_KEY`, `POSTGRES_PASSWORD`, `SITE_URL`).
3. Démarrer la pile Supabase et vérifier `GET https://<votre-domaine>/auth/v1/health`.
4. Exécuter dans l'ordre dans SQL Editor :
   - `docs/DATABASE_SCHEMA.sql`
   - `docs/RLS_POLICIES.sql`
   - `docs/STORAGE_POLICIES.sql`
   - `docs/REALTIME_CONFIGURATION.sql`
5. Configurer Caddy ou WireGuard + HTTPS strict.
6. Dans Android **Paramètres & Sync**, saisir l'URL HTTPS et appuyer sur **Tester connexion**.
