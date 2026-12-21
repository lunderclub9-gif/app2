# REVÊTEMENT — Rapport d’implémentation et de vérification des phases 1 à 4

Date du rapport : 21 décembre 2026  
Branche : `feature/revetement-mvp-completion`  
Base : `origin/feature/revetement-mvp-release-candidate`, puis intégration locale de `origin/main` par le commit de merge `84a5adf`  
Dépôt : `lunderclub9-gif/app2`

## Résumé honnête

La branche unifie les clients Windows et Android autour du contrat Supabase Cloud déjà présent, renforce la documentation vers cette architecture et conserve les bases SQLite/Room uniquement comme cache et file hors ligne. Les tests serveur et les tests Supabase locaux sont passants.

Les quatre phases ne peuvent pas être déclarées complètement terminées dans cet environnement : le projet Supabase hébergé n’est pas accessible sans secret PostgreSQL autorisé, le SDK Android est absent, et aucun environnement Windows réel n’est disponible. Les tests PGlite et les tests Node ne constituent pas une preuve de déploiement cloud ou de synchronisation entre appareils physiques.

## A. Dépôt et changements

### Branche et règles Git

- `main` n’a pas été modifiée.
- Aucune branche n’a été supprimée.
- Aucun push, merge de PR ou release n’a été effectué.
- Branche de travail : `feature/revetement-mvp-completion`.
- Base fonctionnelle choisie : `feature/revetement-mvp-release-candidate`, car elle contient les derniers correctifs de synchronisation, d’idempotence, de sécurité et de déploiement Supabase non présents dans l’état courant de `main`.
- `origin/main` a été intégré localement sans écraser l’historique.

### Fichiers modifiés dans cette session

- `README.md` : architecture Supabase Cloud, rôle non autoritatif de SQLite/Room, commandes de test et liens de vérification.
- `docs/CLIENT_INSTALLATION.md` : guide Windows/Android aligné sur Supabase Cloud, suppression de la présentation du serveur local comme chemin normal.
- `docs/REVETEMENT_PHASE_REPORT.md` : présent rapport.
- `docs/PHASE_FIVE_TEST_GUIDE.md` : guide français de test propriétaire.

Les commits antérieurs de la branche candidate restent conservés; leur inventaire complet est disponible avec `git log --oneline origin/main..HEAD`.

## B. Statut des phases

| Phase | Statut | Motif vérifiable |
|---|---|---|
| 1. Architecture unifiée | **Partiellement complétée** | Les clients contiennent une configuration et un contrat Supabase communs, avec cache local séparé. La documentation a été corrigée. La vérification de toutes les variables de déploiement et de l’absence de chemins obligatoires historiques nécessite encore une revue Windows/Android et le projet hébergé. |
| 2. Fonctions applicatives | **Implémentée mais non entièrement testée** | Les écrans, repositories, services et tests existent pour les modules principaux. La couverture réelle Windows, les appareils physiques, les états d’erreur complets et chaque parcours UI n’ont pas pu être exécutés ici. |
| 3. Base, authentification et sécurité | **Bloquée pour la partie hébergée** | Les migrations/RLS/Storage passent dans PGlite, mais aucune preuve actuelle d’application au projet Supabase Cloud ne peut être produite sans accès PostgreSQL autorisé et sauvegarde vérifiable. |
| 4. Synchronisation inter-appareils | **Partiellement complétée** | Les RPC, outbox, idempotence, conflits, tombstones et scénario local deux appareils sont testés. La synchronisation Windows↔Android sur deux réseaux et avec appareils réels reste à démontrer. |

## C. Tests effectivement exécutés

| Test | Résultat | Preuve |
|---|---|---|
| API Node.js `node --test server/tests/api.test.mjs` | **5/5 PASS** | Authentification, refresh/logout, appairage, sync push/pull, isolation, calcul facture, documents et chiffrement portable. |
| Supabase local `npm --prefix supabase/tests ci` | **PASS** | Dépendance verrouillée installée; 0 vulnérabilité signalée par npm. |
| Supabase local `npm --prefix supabase/tests test` | **20/20 PASS** | Migrations idempotentes, schéma, RLS, rôles, Storage, invitations, tombstones, sync, isolation et scénario deux appareils simulé. |
| Scripts `bash -n supabase/scripts/backup.sh restore.sh` | **PASS** | Syntaxe shell valide. |
| `git diff --check` | **PASS** | Aucun espace d’erreur détecté. |
| Android `./gradlew :app:testDebugUnitTest` | **BLOQUÉ** | Le Gradle wrapper est disponible, mais aucun Android SDK n’est installé et aucun `local.properties`/`ANDROID_HOME` n’est configuré. Aucun résultat Android ne doit être déclaré. |
| Windows build/tests/installer | **BLOQUÉ** | `dotnet`, Inno Setup et environnement WPF Windows absents du sandbox Linux. |
| Supabase Cloud | **BLOQUÉ** | Aucun secret `SUPABASE_DB_URL` ou accès PostgreSQL autorisé n’est présent dans l’environnement. Aucun déploiement ou changement hébergé n’a été tenté. |
| Appareils physiques et réseaux différents | **NON EXÉCUTÉ** | Aucun PC Windows, émulateur Android, appareil Android ou réseau de test contrôlé dans cet environnement. |

## D. Matrice fonctionnelle

| Module | Présence dans le code | État de vérification |
|---|---|---|
| Authentification/session | Android et Windows + Supabase Auth | **Implémenté, localement testé côté Node/PGlite; cloud et appareils non testés** |
| Tableau de bord | Android et Windows | **Implémenté, UI réelle non exécutée ici** |
| Entreprise/paramètres | Android et Windows | **Implémenté, permissions cloud non vérifiées en hébergé** |
| Employés/utilisateurs/RBAC | Android, Windows, RPC/RLS | **Tests PGlite PASS; parcours UI et cloud réel non testés** |
| Véhicules/équipements | Android et Windows | **Implémenté, non entièrement testé** |
| Contrats/rappels | Android et Windows | **Implémenté, non entièrement testé** |
| Documents/Storage | Clients, RPC et bucket privé | **Tests locaux de politiques PASS; upload/download cloud réel bloqué** |
| Rendez-vous/tâches | Android et Windows | **Implémenté, non entièrement testé** |
| Notifications | Rappels et synchronisation présents | **Partiellement vérifié** |
| Factures HT/TVA/TTC | Clients + recalcul serveur/RPC | **Calcul exact testé localement; UI Windows/Android et cloud non testés** |
| Stock/inventaire | Android et Windows | **Implémenté, non entièrement testé** |
| Recherche/filtres | Présents dans les écrans/repositories | **Revue statique; pas de matrice UI complète** |
| Corbeille/restauration | Tombstones/RPC et écrans | **Tests Supabase locaux PASS; parcours physiques non testés** |
| Sauvegarde/restauration | Services Windows/Android | **Tests de logique présents; restauration Windows réelle non exécutée** |
| Synchronisation/conflits | Outbox, pull/push, Worker, service cloud | **Scénario PGlite PASS; inter-appareils réels bloqué** |

## E. Sécurité et base de données

### Vérifié localement

- Migrations appliquées deux fois dans PGlite sans erreur.
- RLS activée et tests négatifs d’isolation entre entreprises passants.
- Rôles lecteur, gestionnaire, administrateur et propriétaire testés.
- Storage privé et contrôle d’appartenance testés.
- Idempotence du push et détection de conflit testées.
- Calcul monétaire exact et validation de facture testés.
- Aucun secret d’administration n’a été imprimé ou ajouté aux fichiers modifiés.

### Non vérifié ou bloqué

- État réel des tables, RPC, index et politiques du projet Supabase hébergé.
- Création et intégrité d’une sauvegarde PostgreSQL réelle.
- Restauration dans une instance de staging.
- Auth réelle avec confirmation e-mail, refresh, révocation et deux entreprises.
- Storage réel avec deux comptes et téléchargement non autorisé.

Aucune migration hébergée, opération destructive ou modification de données de production n’a été effectuée.

## F. Synchronisation

| Scénario | Résultat |
|---|---|
| Création Windows → Android | **Simulé et PASS dans le scénario PGlite; réel non démontré** |
| Création Android → Windows | **Simulé et PASS dans le scénario PGlite; réel non démontré** |
| Modification dans les deux directions | **Simulé et PASS; réel non démontré** |
| Factures et documents | **Logique locale testée; cloud réel non exécuté** |
| Réseaux différents | **Non testé** |
| Hors ligne, redémarrage, reconnexion | **Logique de file testée localement; appareils réels non testés** |
| Conflit et résolution | **Détection/idempotence/tombstones testés localement; UX réelle non testée** |
| Requêtes interrompues/token expiré | **Partiellement couvert par code; test physique non exécuté** |

## G. Blocages restants et actions précises

1. Configurer un Android SDK et exécuter les tests Gradle, lint, APK debug/release et vérification de signature.
2. Exécuter sur Windows 11 `dotnet restore`, `dotnet build`, `dotnet test`, `dotnet publish` et le build Inno Setup; vérifier le lancement de `CompanyGuard.exe` après installation.
3. Fournir au job de déploiement un secret PostgreSQL Supabase via le gestionnaire de secrets, créer une sauvegarde vérifiable dans un environnement de staging, puis seulement appliquer les migrations idempotentes.
4. Exécuter `node supabase/tools/deploy.mjs --verify` avant/après migration et conserver les sorties sans secrets.
5. Tester deux comptes, deux entreprises, Windows et Android sur des réseaux distincts.
6. Réaliser les scénarios hors ligne, reconnexion, conflit, document et restauration du guide de phase 5.

Aucun de ces points ne doit être marqué comme réussi sur la seule base d’un test local PGlite ou d’une compilation.
