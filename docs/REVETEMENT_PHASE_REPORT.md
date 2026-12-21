# REVÊTEMENT — Rapport de vérification des phases 1 à 4

Date : 21 décembre 2026  
Branche : `feature/revetement-mvp-completion`  
Dépôt : `lunderclub9-gif/app2`

## Résumé exécutif

Les builds CI Windows et Android ainsi que les tests Supabase locaux sont réussis sur le commit de référence précédent. Une vérification en lecture seule du projet Supabase Cloud a maintenant été réalisée directement.

**Les phases 1 à 4 ne sont pas encore toutes clôturables.** Un écart de sécurité hébergé est confirmé : la base contient les cinq migrations initiales, mais pas la migration additive `20261221000600_security_hardening.sql`, déjà présente dans la branche. Le tableau `public.schema_migrations` a RLS désactivée et les utilisateurs `authenticated` disposent actuellement de SELECT/INSERT/UPDATE/DELETE sur ce tableau. La migration 006 corrige précisément ce problème, mais elle n'a pas été appliquée à la production.

Aucune migration hébergée n'a été appliquée pendant cette vérification. Aucun enregistrement métier n'a été modifié.

## 1. État Git et CI

- Branche de travail : `feature/revetement-mvp-completion`.
- `main` n'a pas été modifiée.
- Aucun merge de PR ni release n'a été effectué.
- Les workflows sur le commit `02d101423c6d6eeb38d194ed455504bcfedf5f24` ont réussi :
  - Windows : build Release, tests xUnit **7/7**, publish self-contained win-x64, compilation Inno Setup, vérification de l'installateur et upload de l'artefact.
  - Android : tests unitaires/Robolectric, `lintVitalRelease`, assemblage APK debug, SHA-256 et upload de l'artefact.
  - Supabase Phase 1 : validation syntaxe/sécurité et tests PostgreSQL PGlite/RLS/Storage/sync réussis.
  - Database & Supabase Security CI : réussi.
- L'APK CI est un APK **debug**, pas une preuve de signature de production ni un test sur téléphone réel.
- L'installateur a été compilé et téléversé par CI; son installation et son lancement sur un PC utilisateur restent à tester.

### Avertissements CI à traiter

- Windows NuGet signale `NU1903` sur `SQLitePCLRaw.lib.e_sqlite3 2.1.10`, advisory `GHSA-2m69-gcr7-jv3q` / CVE-2025-6965. Le build réussit, mais cette dépendance native doit être corrigée ou remplacée par une chaîne SQLite non vulnérable avant une livraison finale.
- Android compile avec un avertissement Kotlin : expression `when` non exhaustive dans `CloudSyncClient.kt` autour de la ligne 748. Le build n'échoue pas, mais le cas null/else doit être traité.
- Windows affiche aussi `NU1510` pour une référence explicite à `System.Security.Cryptography.ProtectedData` qui peut être retirée.

## 2. Vérification Supabase Cloud

Projet vérifié : `frmgxhcvtnugbbeubmck` (nom affiché `compny`), état `ACTIVE_HEALTHY`, PostgreSQL 17.

Résultats en lecture seule :

| Contrôle | Résultat |
|---|---|
| Tables publiques | 13 présentes |
| Fonctions publiques | 28 présentes |
| RLS sur les tables métier | Activée sur les 12 tables métier |
| `public.schema_migrations` | Présente, RLS désactivée |
| Historique personnalisé | 5 migrations initiales enregistrées |
| Bucket `company-documents` | Présent, privé, limite 15 MiB |
| Migrations Supabase CLI (`supabase_migrations`) | Aucune ligne; le dépôt utilise son propre suivi `public.schema_migrations` |

Les cinq migrations enregistrées sont `20261221000100` à `20261221000500`. La migration `20261221000600_security_hardening.sql` n'est pas encore enregistrée dans la base hébergée.

### Problème critique confirmé

Les privilèges actuellement présents sur `public.schema_migrations` sont :
- `anon` : pas de SELECT;
- `authenticated` : SELECT, INSERT, UPDATE et DELETE autorisés;
- RLS : désactivée.

Cela permet à un compte authentifié d'accéder à l'historique des migrations et de le modifier. La migration 006 active RLS et révoque les privilèges client; elle épingle également le `search_path` des six fonctions signalées et restreint les EXECUTE des RPC/helpers.

Le linter Supabase signale également :
- 22 fonctions SECURITY DEFINER exécutables par authenticated. La majorité sont des RPC métier prévues pour les clients; leurs contrôles d'appartenance/rôle et leur allowlist doivent être vérifiés, plutôt que de révoquer aveuglément ces RPC.
- 6 fonctions dont le `search_path` doit être épinglé; la migration 006 contient les corrections.
- Le contrôle de protection contre les mots de passe compromis est désactivé.
- Deux avertissements de performance RLS sur les politiques du profil.
- Des clés étrangères sans index couvrant et des index non utilisés (informations de performance, pas des blocages de synchronisation).

**La migration 006 n'a pas été appliquée.** Aucun backup complet restaurable n'a pu être créé ou vérifié via les outils disponibles. Pour cette raison, aucune modification du schéma hébergé n'a été effectuée.

## 3. Statut réel des phases

| Phase | Statut actuel | Ce qui est prouvé | Ce qui bloque la clôture |
|---|---|---|---|
| 1. Architecture unifiée | **Code/CI validés; clôture opérationnelle en attente** | Windows et Android ciblent le contrat cloud documenté; builds réussis. | Il reste à prouver une connexion réelle des deux clients au même projet et à confirmer l'absence de dépendance opérationnelle à l'ancien serveur. |
| 2. Fonctions applicatives | **Implémentation/build validés; non clôturée** | Les deux applications compilent; Windows 7/7 tests; tests Android et lint réussis. | Pas encore de test utilisateur exhaustif de chaque écran, bouton, permission, document, facture, notification, sauvegarde et restauration sur appareils réels. |
| 3. Base, authentification et sécurité | **OUVERTE — blocage critique Cloud** | 13 tables, 28 fonctions, 12 tables métier avec RLS, bucket privé; cinq migrations enregistrées. | Migration 006 absente du Cloud; `schema_migrations` actuellement accessible en écriture aux comptes authenticated; backup/restore réel non vérifié. |
| 4. Synchronisation multi-appareils | **Logique testée; validation réelle en attente** | Tests PGlite de conflits, idempotence, tombstones, Storage et scénarios deux appareils réussis; les clients arrêtent désormais le pull en cas de payload/attachment invalide. | Pas encore de cycle réel Windows↔Android sur comptes et réseaux distincts, ni de test hors ligne/reconnexion et upload/download de documents sur appareils physiques. |

## 4. Correctifs récents de synchronisation présents dans la branche

- Le client ne choisit plus silencieusement le premier espace de travail lorsqu'un lien existant est invalide ou lorsque plusieurs espaces existent.
- Un upload de document échoué après une réponse idempotente n'est plus marqué comme synchronisé.
- Les téléchargements de documents échoués ou dont le hash est invalide font échouer/partiellement échouer le pull; l'horodatage de synchronisation n'est pas avancé comme si tout avait réussi.
- Les changements distants mal formés ou incomplets arrêtent le pull au lieu d'être ignorés et de faire avancer le curseur.
- Un test de conflit entre deux appareils couvre la mise à jour concurrente, le rejet d'une version périmée et la propagation d'un tombstone.

## 5. Conditions de clôture

1. Créer et vérifier une sauvegarde complète restaurable du projet Cloud, sans exposer le mot de passe ni les données privées.
2. Appliquer la migration 006 via le chemin d'administration contrôlé, puis vérifier RLS/grants, le linter Supabase et les RPC client.
3. Corriger/mitiger la dépendance SQLite vulnérable Windows et l'avertissement Kotlin.
4. Relancer toute la CI sur le dernier commit.
5. Exécuter les tests de phase 5 : installation Windows, installation Android, connexion aux comptes de test, synchronisation bidirectionnelle, hors ligne, conflit, Storage, notifications et restauration.
6. Ne clôturer les phases 1 à 4 qu'après conservation des preuves de ces contrôles.

Aucune donnée métier de production n'a été modifiée et aucune migration hébergée n'a été appliquée pendant cette vérification.
