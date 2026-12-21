# REVÊTEMENT — MVP multi-appareils

Application professionnelle de gestion d’entreprise en français, avec fonctionnement hors ligne, pour **Windows WPF/.NET** et **Android Kotlin/Jetpack Compose**. Les deux clients partagent le même projet **Supabase Cloud** : Auth, PostgreSQL, RLS, Storage et RPC de synchronisation.

Le nom interne `CompanyGuard` est conservé dans les namespaces, l’applicationId, les identifiants de base et les chemins de compatibilité afin de préserver les données existantes. La marque visible de l’application est **REVÊTEMENT**.

## Architecture réelle

- `app/` — Client Android natif, Room/SQLite comme cache hors ligne et file `sync_outbox`, WorkManager pour les synchronisations différées.
- `windows/` — Client Windows WPF/.NET, SQLite/WAL comme cache hors ligne et file de synchronisation.
- `supabase/migrations/` — Schéma PostgreSQL partagé, fonctions RPC, RLS et politiques Storage.
- `supabase/tests/` — Tests locaux PGlite des migrations, rôles, isolation multi-entreprise, Storage et synchronisation.
- `server/` — API Node.js autonome conservée pour compatibilité, tests et déploiements historiques. Elle n’est pas requise pour l’utilisation normale du MVP cloud et ne constitue pas une seconde base métier utilisée par les clients cloud.
- `.github/workflows/` — CI Android, Windows, serveur de compatibilité et contrôles Supabase.
- `docs/` — Contrat inter-plateformes, installation, sécurité, sauvegardes et rapport de vérification.

## Règles de données

Supabase PostgreSQL est la source autoritative partagée. Les bases Room/SQLite locales servent uniquement de cache et de file hors ligne. Une modification locale est marquée, envoyée avec une clé d’idempotence, puis confirmée par le cloud; les conflits de version sont conservés et signalés au lieu d’être écrasés silencieusement.

Les applications utilisent le même projet Supabase, les mêmes tables, les mêmes relations d’entreprise, les mêmes RPC, les mêmes chemins Storage privés et les mêmes politiques RLS. Aucune clé `service_role`, aucun mot de passe PostgreSQL et aucune information d’accès administrateur ne sont embarqués dans les clients.

## Vérifications disponibles

```bash
# Serveur de compatibilité Node.js
node --test server/tests/api.test.mjs

# Tests Supabase locaux PGlite
npm --prefix supabase/tests ci
npm --prefix supabase/tests test

# Syntaxe des scripts de sauvegarde
bash -n supabase/scripts/backup.sh
bash -n supabase/scripts/restore.sh

# Android — nécessite un Android SDK configuré
./gradlew :app:testDebugUnitTest --no-daemon

# Windows — nécessite .NET SDK avec ciblage Windows, ou GitHub Actions
dotnet test windows/CompanyGuard.Tests/CompanyGuard.Tests.csproj -c Release
```

Les tests locaux ne remplacent pas la vérification du projet Supabase hébergé ni les essais sur un PC Windows et un appareil Android réels. Consultez le [rapport de phase](docs/REVETEMENT_PHASE_REPORT.md) et le [guide français de test propriétaire](docs/PHASE_FIVE_TEST_GUIDE.md).

## Installation et exploitation

- [Guide d’installation Windows et Android](docs/CLIENT_INSTALLATION.md)
- [Contrat inter-plateformes](docs/CROSS_PLATFORM_CONTRACT.md)
- [Intégration Supabase Cloud](docs/SUPABASE_INTEGRATION.md)
- [Plan de réconciliation sécurisé de la base hébergée](docs/SUPABASE_RECONCILIATION_PLAN.md)
- [Rapport de vérification des phases 1 à 4](docs/REVETEMENT_PHASE_REPORT.md)
- [Guide de test de phase 5](docs/PHASE_FIVE_TEST_GUIDE.md)

Les versions publiées restent disponibles dans [GitHub Releases](https://github.com/lunderclub9-gif/app2/releases/latest). Aucune release ni fusion de PR n’est effectuée par cette branche de travail.
