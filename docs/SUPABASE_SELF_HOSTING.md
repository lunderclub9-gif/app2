# COMPANY GUARD V2 — Déploiement Auto-Hébergé (Mini-PC Intel N100 / 4 Go RAM & Serveur)

## Choix recommandé selon la RAM

- **Intel N100 / 4 Go RAM** : exécutez l'API légère **`server/`** (Node.js 22 + SQLite WAL, **< 80 Mo RAM**, zéro dépendance externe) derrière Caddy HTTPS ou un tunnel WireGuard (`supabase/wireguard.conf.example`).
- **Serveur >= 8 Go RAM** : utilisez le bundle complet `supabase/docker-compose.yml` (`--profile full` pour inclure `storage` et `realtime`).

## Démarrage rapide (API légère)

1. Copiez `server/.env.example` vers `server/.env` et renseignez un `JWT_SECRET` aléatoire (`openssl rand -base64 32`).
2. Lancez `node server/src/index.mjs` (ou via Docker `server/Dockerfile`).
3. Appelez `POST /api/auth/setup-owner` une seule fois pour créer votre société et le compte propriétaire.

## Démarrage Supabase minimal

1. Copiez `supabase/.env.example` vers `supabase/.env` et remplacez **tous** les secrets.
2. Lancez `docker compose -f supabase/docker-compose.yml up -d`.
3. Planifiez `BACKUP_PASSPHRASE="..." ./supabase/scripts/backup.sh` quotidiennement.
