# Supabase Production — Audit et plan de réconciliation

Dernier audit en lecture seule : **21 décembre 2026**  
Projet : `compny` — région `eu-west-1` — PostgreSQL **17.12.0.010**  
Project ref : `frmgxhcvtnugbbeubmck`

## État du projet

- Supabase : `ACTIVE_HEALTHY`.
- La base de production répond aux requêtes en lecture seule.
- Aucun DDL ni migration n'a été appliqué pendant cet audit.

## Écart constaté entre le dépôt et la production

### Historique

- `public.schema_migrations` contient seulement les cinq migrations initiales :
  - `20261221000100_core_schema.sql`
  - `20261221000200_rbac_helpers.sql`
  - `20261221000300_rls_policies.sql`
  - `20261221000400_storage_policies.sql`
  - `20261221000500_rpc_functions.sql`
- Le registre Supabase CLI retourne uniquement `20261221201412 protect_schema_migrations`.
- Le dépôt contient neuf fichiers SQL (001 à 009). Les migrations 006 à 009 ne sont donc pas enregistrées de manière cohérente comme déployées, même si certains objets créés par ces migrations existent déjà dans la base.
- Il ne faut pas marquer une migration comme appliquée manuellement sans exécuter et vérifier son contenu.

### Objets présents mais comportement serveur incomplet

Les colonnes suivantes existent déjà en production :
- `companies.require_device_approval`
- `connected_devices.approval_status`
- `connected_devices.is_revoked`
- `pairing_tokens.consumed_at`
- `pairing_tokens.consumed_by_device_id`

Cependant, les définitions des RPC ne correspondent pas au dépôt :

1. **`claim_pairing_token`** : la fonction de production attribue toujours `APPROUVÉ`. Elle ne lit pas `companies.require_device_approval`. La migration 008 corrige ce comportement et renvoie `EN_ATTENTE` lorsque l'approbation est obligatoire.
2. **`sync_push`** : la fonction de production ne vérifie l'appareil que si `p_device_id IS NOT NULL`. Un appel sans identifiant peut donc contourner le contrôle. La migration 007 impose un identifiant et vérifie son propriétaire, son entreprise et son statut.
3. **`sync_pull`** : la production expose encore la signature à cinq paramètres. Le client Android envoie six paramètres, dont `p_device_id`. La migration 007 supprime l'ancienne surcharge et crée la signature à six paramètres avec contrôle d'appareil.
4. **Six fonctions auxiliaires** restent sans `search_path` fixe en production : `safe_uuid`, `current_user_id`, `epoch_ms`, `normalize_entity_type`, `compute_invoice_totals` et `touch_business_record`.

Ces écarts signifient que les tests CI verts sur PGlite ne prouvent pas que les RPC de production sont à jour.

## Autres alertes Supabase observées

- 22 fonctions `SECURITY DEFINER` sont exécutables par le rôle `authenticated`. Elles doivent être examinées individuellement : ne pas révoquer globalement ces droits, car plusieurs RPC sont nécessaires aux clients.
- Deux avertissements RLS initplan concernent les politiques `profiles_select_self` et `profiles_update_self`.
- La protection contre les mots de passe compromis est désactivée. Ne pas demander une mise à niveau payante pour ce point ; elle reste une amélioration facultative si le plan le permet.

## Plan sûr avant toute mise à jour de production

**Blocage actuel : aucune preuve de restauration complète d'une sauvegarde de production n'a été produite. Les migrations 006–009 ne doivent pas être appliquées à la base de production avant cette preuve et l'autorisation finale du propriétaire.**

1. Obtenir une sauvegarde logique avec un client PostgreSQL compatible **17.x** et la connexion DB conservée localement par le propriétaire. Ne jamais coller le mot de passe ou l'URL DB dans le chat ou dans GitHub.
2. Vérifier l'intégrité de l'archive, puis restaurer cette sauvegarde dans une instance PostgreSQL 17 isolée, sans toucher à la production.
3. Contrôler que la restauration démarre, que les tables et les données attendues sont présentes et que les requêtes de lecture essentielles fonctionnent.
4. Sur la base restaurée, appliquer et tester dans l'ordre :
   - 006 — durcissement des privilèges et helpers ;
   - 007 — contrôle obligatoire des appareils sur push/pull ;
   - 008 — approbation explicite lors de l'appairage ;
   - 009 — pinning final du `search_path`.
5. Rejouer les tests d'isolation multi-entreprise, appairage en attente, refus de push/pull avant approbation, succès après approbation, rejet d'un `device_id` NULL et idempotence.
6. Comparer les définitions SQL restaurées avec les migrations du dépôt et documenter précisément les différences.
7. Après preuve de restauration et autorisation finale, appliquer le même ordre en production pendant une fenêtre contrôlée, puis vérifier les signatures RPC, les statuts d'appareils et les journaux.
8. Ne déclarer le volet production terminé qu'après ces vérifications.

## Limites des scripts de sauvegarde actuels

`supabase/scripts/backup.sh` et `restore.sh` utilisent le conteneur PostgreSQL du Docker Compose local du dépôt. Ce chemin est destiné à l'environnement local et ne constitue pas, à lui seul, une sauvegarde/restauration prouvée de la base hébergée PostgreSQL 17. Ne pas utiliser un dump de production dans GitHub Actions ou un service tiers sans accord explicite.

## Résultat attendu avant publication finale

- RPC de production identiques aux signatures et règles du dépôt.
- Aucun appareil en attente ne peut envoyer ni recevoir des données.
- Les six fonctions auxiliaires ont un `search_path` fixe.
- Les tests de sécurité et migrations passent.
- Une restauration complète a été prouvée sur une base isolée.
- Les essais réels Windows et Android restent à effectuer par le propriétaire.
