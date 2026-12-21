# COMPANY GUARD V2 — Rapport Final de Production

**Date** : 2026-12-21  
**Branche d'intégration** : `feature/company-guard-v2-production-complete` (la branche `main` @ `a529a42` est intacte, jamais modifiée).  
**Statut global honnête** : **IMPLEMENTATION COMPLETE — real-world verification still required.**

---

## 1. Synthèse exécutive

L'écosystème **COMPANY GUARD V2** (Android Kotlin/Compose, Windows 11 WPF/.NET 10, API serveur Node.js 22 + SQLite WAL, bundle Supabase auto-hébergé et workflows CI/CD GitHub Actions) a été audité, durci, débarrassé de toute donnée de démonstration en production et vérifié sur tout ce qui est exécutable dans cet environnement Linux isolé.

Aucune donnée fictive, aucun conflit simulé, aucun faux succès de synchronisation et aucun secret réel ne sont inclus dans le dépôt.

---

## 2. Vérifications réellement exécutées (preuves)

| Composant | Commande exécutée | Résultat exact |
|---|---|---|
| **Android — Tests unitaires & Robolectric** | `./gradlew :app:testDebugUnitTest --rerun-tasks` | **23/23 réussis** (0 échec, 0 erreur, 0 ignoré) |
| **Android — Lint release** | `./gradlew :app:lintVitalRelease --no-daemon` | **SUCCÈS** |
| **Android — Build & Signature APK Release** | `./gradlew :app:assembleRelease` + `apksigner verify --verbose` | **SUCCÈS** (`APK Signature Scheme v2: true`, 1 signataire, clé éphémère supprimée immédiatement) |
| **Serveur API Node.js 22 — Tests d'intégration** | `node --test server/tests/api.test.mjs` | **5/5 réussis** (0 échec, 0 ignoré, 2,12 s) |
| **Supabase — Validation scripts shell** | `bash -n supabase/scripts/backup.sh && bash -n supabase/scripts/restore.sh` | **SUCCÈS** (syntaxe valide) |
| **Windows — Validation XML XAML** | `xml.etree.ElementTree.parse(MainWindow.xaml)` | **SUCCÈS** (`XAML_WELL_FORMED`) |

### Artéfact Android vérifié
- **Fichier** : `release/android/company-guard-release.apk` (15 Mo, ignoré par Git)
- **Empreinte SHA-256** : `c0ea2023a68277d96af5bd38be65230a57f4ce7d240bbe473899d4c9e9d6e934` (enregistrée dans `release/android/company-guard-release.apk.sha256`)
- **Attention** : signé avec une **clé éphémère locale RSA 4096** (détruite après vérification). Pour la distribution Google Play / production durable, utilisez votre propre keystore permanent injecté via secrets CI.

---

## 3. Correctifs majeurs appliqués sur la branche

1. **Suppression totale des données de démonstration** (Android `AuthScreen.kt`, `CompanyGuardRepository.kt`, `MainViewModel.kt` ; Windows `DatabaseService.cs`, `MainViewModel.cs`, `MainWindow.xaml`). Tout nouvel espace entreprise démarre 100 % vierge.
2. **Sécurité renforcée** :
   - Mot de passe minimum porté à **8 caractères** sur Android, Windows et Serveur API.
   - Repli `PLAIN_TEST:` Android restreint strictement à l'environnement de test Robolectric (`Build.FINGERPRINT`).
   - Protection contre la traversée de chemin (sanitisation `docId` + confinement canonique) lors de la restauration de sauvegardes portables sur Android et Windows.
   - Neutralisation de l'injection de formules CSV (`=`, `+`, `-`, `@`, tabulation, retour chariot) et formatage de dates thread-safe sur Android (`Formatters.kt`).
   - Verrouillage automatique après **10 minutes d'inactivité** sur Windows.
3. **Corrections Windows Desktop & Installateur** :
   - `CompanyGuardSetup.iss` corrigé (`CompanyGuard.exe` au lieu de `CompanyGuard.Desktop.exe`).
   - `Pooling = false` sur `SqliteConnectionStringBuilder` (évite le verrouillage Windows du fichier SQLite).
   - Styles dynamiques `DataGrid` compatibles thème sombre Bleu Gardien (suppression de `Foreground="Black"`).
   - Suppression de la date codée en dur `25/12/2026`.
   - Validation explicite de toutes les saisies numériques (km, contrat, stock, HT, remise, TVA).
   - Ajout des actions manquantes : terminer tâche, supprimer RDV, approuver/révoquer appareil, résoudre conflits, créer utilisateur local, changer mot de passe, importer/exporter/prévisualiser `.cgbak`, synchroniser avec le serveur.
4. **Nouvelle API serveur réelle (`server/`)** — Node.js 22 + `node:sqlite` WAL (zéro dépendance externe, idéal pour mini-PC Intel N100 / 4 Go RAM) :
   - Bootstrap propriétaire unique (`POST /api/auth/setup-owner`), connexion, rafraîchissement rotatif et déconnexion avec révocation immédiate.
   - Isolation stricte multi-société et contrôle RBAC (`PROPRIÉTAIRE`, `ADMIN`, `GESTIONNAIRE`, `LECTEUR`).
   - Appairage QR atomique, aléatoire, expirant en 5 min, à usage unique et révocable.
   - Synchronisation `POST /api/sync/push` (idempotente + détection de conflits de version) et `GET /api/sync/pull`.
   - Recalcul serveur autoritatif HT/Remise/TVA/TTC en centimes `BigInt`.
   - Téléversement/téléchargement de documents vérifiés par octets magiques, SHA-256 et confinement de chemin.
   - Chiffrement portable `COMPANY_GUARD_ENC_V3` vérifié compatible (PBKDF2 210 000 itér. + AES-256-GCM + AAD).
5. **Bundle Supabase auto-hébergé (`supabase/`)** : `docker-compose.yml` (profil minimal + profil complet), `.env.example`, `Caddyfile` HTTPS, `wireguard.conf.example`, migrations SQL `001`–`003`, scripts chiffrés `backup.sh`/`restore.sh`.
6. **Workflows CI/CD (`.github/workflows/`)** : `build-windows.yml` durci + nouveaux `android-ci.yml`, `server-ci.yml`, `database-security-ci.yml`.
7. **Séparation stricte applications clientes / serveur privé** :
   - Les installateurs **Windows** et **Android** ne déploient, n'embarquent et ne démarrent **aucun serveur** (zéro Docker, zéro PostgreSQL, zéro Supabase, zéro clé `service_role`, zéro URL serveur codée en dur).
   - Section dédiée **Connexion serveur** ajoutée sur **Android** (`SettingsSyncScreen.kt`, `MainViewModel.kt`, `CompanyGuardRepository.kt`) et **Windows** (`MainWindow.xaml`, `MainWindow.xaml.cs`, `MainViewModel.cs`, `SyncClientService.cs`) : URL HTTPS, port optionnel (`1..65535`), ID société/espace, authentification e-mail/mot de passe (`POST /api/auth/login`), bouton **Tester** (`/api/health` avec repli `/auth/v1/health`), **Connecter / Déconnecter** (préserve toutes les données locales et `sync_outbox`), **Synchroniser maintenant**, dernière synchronisation et erreurs claires.
   - Correction de parité `server/src/app.mjs` : `/api/sync/push` renvoie désormais `idempotencyKey` aux côtés de `id` (vérifié dans `server/tests/api.test.mjs`).
   - Deux guides de déploiement strictement séparés : [`docs/CLIENT_INSTALLATION.md`](CLIENT_INSTALLATION.md) et [`docs/SERVER_DEPLOYMENT.md`](SERVER_DEPLOYMENT.md).

---

## 4. Limites réelles et vérifications terrain restantes (non exécutables ici)

- **Windows 11 / .NET 10 / Inno Setup 6** : non installés dans ce conteneur Linux → compilation `dotnet build`, exécution xUnit et création de `CompanyGuard-Setup-1.0.0.exe` doivent être exécutées via le workflow GitHub Actions `build-windows.yml` ou sur un PC Windows 11.
- **Docker / PostgreSQL / Supabase** : aucun démon Docker ni `psql` dans ce conteneur → test de démarrage `docker compose up` et validation RLS en conditions réelles à exécuter sur votre serveur hôte.
- **Appareil Android physique** : aucun émulateur ni `adb` accessible ici → tester l'installation APK, la caméra/fichiers, le redémarrage hors ligne et la restauration inter-appareils sur un téléphone réel.
- **Dépôt GitHub distant** : aucun `git remote` configuré dans cet environnement isolé → pousser la branche `feature/company-guard-v2-production-complete` vers votre dépôt et ouvrir une Pull Request vers `main`.
- **Clé de signature Play Store permanente** : à créer et sauvegarder hors dépôt (configurer les secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`).


---

## 5. Refonte UI/UX « Horizon Ardoise » & Formulaires intelligents

- Nouvelle identité visuelle **Horizon Ardoise** (sombre *Carbon-Slate* `#0D1117` / `#161C26` + `#4F8EF7`, clair *Architectural Daylight* `#F4F6FA` / `#FFFFFF` + `#1E5ED6`) et sélecteur persistant **3 modes** (`Clair` / `Sombre` / `Système`) sur Android et Windows.
- Système complet de **formulaires structurés modaux** (sections groupées, validation française inline, protection contre la perte de modifications non enregistrées, sélecteurs date/heure/dropdown/switch, lignes de facturation dynamiques avec calcul décimal exact `HT / Remise / TVA / TTC`, fiches détaillées complètes) sur **Android** et **Windows** (`AutoGenerateColumns="False"` avec colonnes françaises explicites).
- Vérifications mises à jour (voir [`docs/UI_REDESIGN_REPORT.md`](UI_REDESIGN_REPORT.md)) :
  - Tests unitaires & Robolectric Android : **29 / 29 réussis** (`0` échec, `0` ignoré).
  - Build release Android + `lintVitalRelease` : **réussi** (`APK Signature Scheme v2` vérifié).
  - SHA-256 APK release (`release/android/company-guard-release.apk`, 15 Mo) : `3727a48e8ea7aed55d34a0f94b9f1ff6fe7c7d609ef6f34148820d87979fbcf6`.
  - Validation syntaxique XAML Windows (`4 / 4` fichiers) : **réussie**.
  - Tests API serveur (`node --test server/tests/api.test.mjs`) : **5 / 5 réussis**.
