# REVÊTEMENT — Rapport de vérification des phases 1 à 5

Dernière vérification : **21 décembre 2026**  
Dépôt : `lunderclub9-gif/app2`  
Branche de correction en cours : `fix/revetement-release-and-sqlite-security`  
PR : [#21](https://github.com/lunderclub9-gif/app2/pull/21)

## Résumé exécutif

Le code Windows et Android est constructible par CI. Le correctif de branding REVÊTEMENT et la mise à jour SQLite sont en cours de validation sur PR #21. Les tests Windows ont réussi sur un commit de cette branche : **7/7, 0 échec, 0 ignoré**, build avec **0 avertissement et 0 erreur**, et création de `Revetement-Setup-1.0.0.exe`.

La CI Android de PR #21 a également réussi sur un commit précédent de cette même branche : tests unitaires/Robolectric, lint debug/release/vitalRelease, APK debug/release et vérification cryptographique des APK. Les builds PR utilisent volontairement une clé éphémère : ces APK ne sont **pas** les APK définitifs à installer pour le test propriétaire. Une étape ajoutée depuis publiera le nombre exact de tests Android et les rapports JUnit; cette exécution plus récente est encore en cours.

**Aucune phase ne doit être déclarée entièrement terminée avant la vérification de la base Supabase hébergée et les essais réels Windows/Android.**

## 1. Git et CI

- `main` n'a pas été modifiée directement.
- PR #21 est ouverte et mergeable; elle n'est pas fusionnée.
- PR #1, #2 et #15 ont été fermées comme redondantes ou obsolètes; aucune n'a été fusionnée par cette opération.
- Le workflow de publication GitHub Release a été sauté sur les builds PR, comme prévu.
- Le dépôt n'a pas reçu de nouvelle release publique.

### Correctifs de PR #21

- Marque visible REVÊTEMENT dans les métadonnées Windows, la fenêtre d'alerte mono-instance et l'installateur.
- Nouveau nom de fichier d'installation : `Revetement-Setup-1.0.0.exe`.
- Les identifiants internes, l'AppId Inno Setup, le dossier de données `CompanyGuard`, l'assembly name et l'Android applicationId restent inchangés pour préserver la compatibilité des installations existantes.
- `Microsoft.Data.Sqlite` passe de 9.0.4 à 10.0.12. Le build Windows de validation affiche 0 avertissement et 0 erreur, au lieu du signalement SQLite précédent.
- Le workflow Android vérifie, lors d'un build non-PR, la SHA-256 du certificat de l'APK release contre le certificat permanent du propriétaire.
- Les artefacts de validation sont conservés sept jours.
- Le workflow publie désormais les rapports JUnit Android et le nombre exact de tests; la dernière exécution de cette nouvelle étape reste à terminer.

### Résultats CI observés

| Contrôle | Résultat prouvé |
|---|---|
| Windows Release build | Réussi, 0 avertissement, 0 erreur |
| Windows xUnit | 7 réussis, 0 échec, 0 ignoré |
| Publication Windows self-contained | Réussie |
| Inno Setup | Installateur REVÊTEMENT généré et taille/hash vérifiés |
| Android unit/Robolectric | Réussi sur le build PR précédent |
| Android lintDebug / lintRelease / lintVitalRelease | Réussi sur le build PR précédent |
| APK debug + release | Générés et signature APK validée sur le build PR précédent |
| Certificat Android permanent | Pas encore vérifié sur un build non-PR après merge |
| Signature Authenticode Windows | Non configurée; l'installateur reste non signé et peut déclencher SmartScreen |
| GitHub Release | Non publiée |

Les APK produits sur un build PR sont signés par une clé éphémère. Ne pas les utiliser comme installation finale ni comme mise à jour d'un APK signé par la clé permanente.

## 2. État réel de Supabase Cloud

Projet : `frmgxhcvtnugbbeubmck`, région `eu-west-1`, PostgreSQL 17.12.0.010, statut `ACTIVE_HEALTHY`.

Audit effectué en lecture seule; aucune migration ni modification de données n'a été appliquée.

### Historique et objets

- `public.schema_migrations` contient les cinq migrations initiales 001–005.
- Le registre Supabase CLI ne montre que `20261221201412 protect_schema_migrations`.
- Le dépôt contient les migrations 001–009; l'historique de production n'est donc pas réconcilié.
- RLS est activée sur `public.schema_migrations`; les privilèges observés sont limités à `postgres` et `service_role`. L'ancien constat indiquant RLS désactivée et accès `authenticated` en écriture n'est plus exact.
- Certaines colonnes d'approbation et de révocation d'appareils existent déjà, mais les RPC de production sont en retard par rapport au code.

### Blocages de sécurité et synchronisation confirmés

1. `claim_pairing_token` en production marque toujours le nouvel appareil `APPROUVÉ`; elle n'applique pas `companies.require_device_approval`.
2. `sync_push` en production vérifie l'appareil seulement lorsque `p_device_id` n'est pas NULL; l'appel NULL contourne encore cette vérification.
3. `sync_pull` en production expose encore une signature à cinq paramètres, tandis que le client Android envoie six paramètres dont `p_device_id`.
4. Six helpers restent sans `search_path` fixe : `safe_uuid`, `current_user_id`, `epoch_ms`, `normalize_entity_type`, `compute_invoice_totals`, `touch_business_record`.
5. L'audit signale 22 fonctions `SECURITY DEFINER` exécutables par `authenticated`; elles doivent être examinées individuellement, sans révocation globale aveugle.
6. Deux avertissements de performance RLS sur les politiques de profil restent à traiter.
7. La protection contre les mots de passe compromis est désactivée; ne pas demander de mise à niveau payante pour ce point.

Les détails et l'ordre de réconciliation sont documentés dans [SUPABASE_RECONCILIATION_PLAN.md](SUPABASE_RECONCILIATION_PLAN.md).

**Blocage de production :** aucune preuve de restauration complète d'une sauvegarde de production PostgreSQL 17 n'est disponible. Les migrations 006–009 ne doivent pas être appliquées à la base hébergée avant cette preuve et l'autorisation finale du propriétaire.

## 3. Statut réel des phases

| Phase | Statut | Preuve | Ce qui reste |
|---|---|---|---|
| 1. Architecture Windows/Android + Supabase | Code et CI validés; opérationnel non clôturé | Deux clients compilent et ciblent le même projet Cloud | Connexion réelle sur les deux appareils et validation des réseaux distincts |
| 2. Fonctions applicatives | Implémentation et tests CI partiellement validés | Windows 7/7; Android tests et lint réussis sur PR précédent | Essai réel de chaque écran, bouton, permission, document, facture, rappel, sauvegarde et restauration |
| 3. Auth, base et sécurité | **OUVERTE — blocage production** | Tables/colonnes présentes, RLS et grants partiellement vérifiés | Réconcilier les migrations, corriger les RPC de production et épingler les six helpers après preuve de restauration |
| 4. Synchronisation multi-appareils | **OUVERTE — blocage production** | Tests CI locaux/PGlite réussis; code de contrôle appareil présent | Appliquer et vérifier les fonctions serveur, puis tester le flux Windows↔Android réel |
| 5. Acceptation propriétaire | **EN ATTENTE** | Guide de test préparé | Le propriétaire installe les versions officielles et renvoie les résultats sur PC et téléphone |

## 4. Conditions avant publication

1. Terminer CI sur le dernier commit de PR #21, y compris le nombre exact de tests Android.
2. Obtenir l'approbation du propriétaire avant de fusionner PR #21.
3. Après fusion, lancer le workflow sur `main` et vérifier que l'APK release correspond exactement à l'empreinte SHA-256 du certificat permanent.
4. Vérifier les fichiers et SHA-256 des artefacts Windows/Android.
5. Ne pas publier de release publique avant l'autorisation explicite du propriétaire.
6. Prouver une restauration de sauvegarde PostgreSQL 17 sur une instance isolée; ensuite seulement, demander l'autorisation finale d'appliquer les migrations 006–009 en production.
7. Le propriétaire réalise les essais réels selon le guide de phase 5.

**Conclusion :** le packaging REVÊTEMENT est presque prêt côté code, mais la sécurité/synchronisation de la base hébergée et l'acceptation réelle restent des bloqueurs. La version n'est pas encore déclarée finale.
