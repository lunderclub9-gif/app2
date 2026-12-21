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


## Téléchargements

Les versions publiées sont disponibles dans [GitHub Releases](https://github.com/lunderclub9-gif/app2/releases/latest).

- [Installateur Windows 11 (.exe)](https://github.com/lunderclub9-gif/app2/releases/latest/download/CompanyGuard-Setup-1.0.0.exe)
- [Application Android (.apk)](https://github.com/lunderclub9-gif/app2/releases/latest/download/company-guard-android.apk)
- [Sommes de contrôle SHA-256](https://github.com/lunderclub9-gif/app2/releases/latest)

Une nouvelle release est automatiquement créée après chaque push sur `main` qui modifie le code de l'application, du serveur, de Supabase ou les workflows. La publication n'a lieu que si les deux builds (Windows et Android) réussissent. Les liens `releases/latest/download/...` restent stables et pointent vers les fichiers du dernier release publié.

**Signature Android :** configurez le secret GitHub `ANDROID_DEBUG_KEYSTORE_BASE64` avec le keystore Android encodé en Base64 pour conserver la même signature entre les versions. Sans ce secret, le pipeline produit un APK de test signé temporairement ; l'installation initiale fonctionne, mais une mise à jour par-dessus une version précédente peut exiger sa désinstallation.
