# COMPANY GUARD V2

Écosystème professionnel de gestion d'entreprise **hors ligne d'abord** en français (**Bleu Gardien**, devise **DZD**) pour **Android**, **Windows 11**, **API serveur Node.js 22** et **Supabase auto-hébergé**.

## Architecture du dépôt
- `app/` — Application native Android (Kotlin, Jetpack Compose, Material 3, Room SQLite, sauvegardes portables `COMPANY_GUARD_ENC_V3`).
- `windows/` — Application desktop Windows 11 (WPF, .NET 10, SQLite WAL, installateur Inno Setup 6).
- `server/` — API centrale légère Node.js 22 + `node:sqlite` WAL (zéro dépendance externe, OpenAPI 3.1, tests `node --test`).
- `supabase/` — Bundle auto-hébergé Docker Compose, Caddyfile HTTPS, WireGuard, migrations SQL et scripts de sauvegarde chiffrés.
- `.github/workflows/` — Pipelines CI/CD pour Android, Windows, API Serveur et Sécurité Supabase.
- `docs/CLIENT_INSTALLATION.md` — Guide indépendant d'installation cliente (Windows 11 & Android) et de configuration manuelle **Connexion serveur**.
- `docs/SERVER_DEPLOYMENT.md` — Guide indépendant de déploiement du serveur privé Node.js 22 et de Supabase auto-hébergé.
- `docs/FINAL_PRODUCTION_REPORT.md` — Rapport final de production, preuves de test et vérifications terrain restantes.

> **Séparation stricte** : l'installateur Windows et l'APK Android n'embarquent, n'installent et ne démarrent **aucun serveur** (ni Docker, ni PostgreSQL, ni Supabase). Les deux clients fonctionnent intégralement hors ligne et se connectent manuellement à un serveur privé déployé séparément.

## Vérifications rapides
```bash
# Android (23/23 tests unitaires & Robolectric)
./gradlew :app:testDebugUnitTest --rerun-tasks

# Serveur API Node.js 22 (5/5 tests d'intégration)
node --test server/tests/api.test.mjs

# Scripts de sauvegarde Supabase
bash -n supabase/scripts/backup.sh && bash -n supabase/scripts/restore.sh
```

Consultez [`docs/CLIENT_INSTALLATION.md`](docs/CLIENT_INSTALLATION.md), [`docs/SERVER_DEPLOYMENT.md`](docs/SERVER_DEPLOYMENT.md) et [`docs/FINAL_PRODUCTION_REPORT.md`](docs/FINAL_PRODUCTION_REPORT.md).
