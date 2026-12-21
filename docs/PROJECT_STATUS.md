# COMPANY GUARD — Rapport d'état & Matrice de vérification

## 1. Android (Kotlin / Jetpack Compose / Room v2)
| Domaine | Implémenté | Test unitaire | Test Robolectric | Appareil physique | Bloqué / Non testé |
|---|---|---|---|---|---|
| Auth locale PBKDF2 210k + rehash legacy 100k | Oui | Oui | Oui | Non testé | — |
| Session locale chiffrée Keystore + TTL 24h | Oui | Oui | Oui | Non testé | — |
| CRUD complet (Employés, Flotte, Équipements, Contrats, Tâches, Agenda, Stock, Factures) | Oui | — | Oui | Non testé | — |
| Migration Room `v1 -> v2` + redémarrage hors ligne | Oui | — | Oui | Non testé | — |
| Stock atomique (concurrence) | Oui | — | Oui | Non testé | — |
| Facturation DZD HT/TVA/TTC (BigDecimal, arrondis) | Oui | Oui | — | Non testé | Impression PDF physique |
| Documents (SAF + octets magiques + SHA-256 + fichier manquant) | Oui | Oui | Oui | Non testé | Aperçu PDF natif système |
| Sauvegarde portable `COMPANY_GUARD_ENC_V3` + pièces jointes + restauration atomique | Oui | Oui | Oui | Non testé | — |
| Rejet sauvegarde : mauvais mdp / altérée / tronquée / AAD modifié / SHA-256 | Oui | Oui | Oui | Non testé | — |
| Jeton QR unique 5 min (expiration/usage unique/révocation/SHA-256) | Oui | Oui | Oui | Non testé | Scan caméra + RPC serveur réel |
| Contrôle d'accès par rôle (RBAC) | Oui | — | Oui | Non testé | — |
| Diagnostic HTTPS `/auth/v1/health` | Oui | Oui | — | Non testé | Serveur réel non déployé |
| Synchronisation distante Supabase | Contrats & RPC SQL prêts | — | — | Bloqué | Serveur non déployé |

Total tests Android exécutés (`./gradlew :app:testDebugUnitTest --rerun-tasks`) : **21 / 21 réussis, 0 échec, 0 ignoré**.

## 2. Windows Desktop V1 (.NET 10 LTS / WPF / MVVM / SQLite)
| Domaine | État |
|---|---|
| Code source complet (`windows/CompanyGuard.sln`) | **Implémenté** (non compilé sur Linux) |
| Tests unitaires xUnit (`CompanyGuard.Tests/CoreLogicTests.cs`) | **Écrits** (5 tests, non exécutés sur Linux) |
| Script d'installateur Inno Setup (`windows/installer/CompanyGuardSetup.iss`) | **Implémenté** (non compilé sur Linux) |
| Workflow CI Windows 11 (`.github/workflows/build-windows.yml`) | **Implémenté** (prêt pour exécution GitHub Actions `windows-latest`) |
| Exécutable / Installateur `.exe` dans `release/windows/` | **Bloqué** dans le conteneur Linux (absence de `dotnet`, `wine`, `iscc`) |
| Mesures RAM / CPU / démarrage Windows | **Non mesuré** (conteneur Linux) |

## 3. Infrastructure serveur future
- Schéma SQL + RPC atomiques (`DATABASE_SCHEMA.sql`), RLS complètes (`RLS_POLICIES.sql`), Storage (`STORAGE_POLICIES.sql`), Realtime (`REALTIME_CONFIGURATION.sql`), et format de sauvegarde portable (`BACKUP_FORMAT.md`) : **prêts**.
- Déploiement Supabase / Docker / PostgreSQL : **volontairement non effectué**.
