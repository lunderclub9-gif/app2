# COMPANY GUARD — Intégration Supabase (Windows + Android) et mise en service

## 1. Configuration centralisée (aucune saisie utilisateur)

| Plateforme | Fichier | Contenu |
|---|---|---|
| Windows | `windows/CompanyGuard.Desktop/Config/SupabaseConfig.cs` | `ProjectUrl`, `PublishableKey`, `DocumentsBucket` |
| Android | `app/src/main/java/com/example/config/CloudConfig.kt` | `projectUrl`, `publishableKey`, `documentsBucket` |

- Projet : `https://frmgxhcvtnugbbeubmck.supabase.co`
- Clé embarquée : **publishable key uniquement** (`sb_publishable_…`). Aucune clé `service_role`, aucun mot de passe base de données, aucun secret n'est présent dans les clients ni dans Git.
- Les deux applications utilisent le même projet et le même contrat RPC (`supabase/migrations/20261221000500_rpc_functions.sql`).
- Pour migrer de serveur plus tard : remplacer l'URL et la clé publishable dans ces deux fichiers, puis publier une nouvelle version.

## 2. Ce qui est automatique dans les applications

- À l'inscription ou à la connexion locale, l'application se connecte silencieusement à Supabase Auth avec le même e-mail / mot de passe (aucun écran serveur).
- L'entreprise locale est associée à un espace cloud (`get_my_workspaces`, sinon `create_company`) et l'appareil est enregistré (`register_device`, identifiant stable conservé localement).
- Les jetons sont conservés chiffrés : DPAPI (Windows, portée utilisateur) et Android Keystore AES-GCM (Android). Ils ne sont jamais écrits en clair.
- Synchronisation bidirectionnelle :
  1. envoi de la file locale `sync_outbox` (`sync_push`, idempotence par `idempotencyKey`, détection de conflits) ;
  2. réception incrémentale paginée (`sync_pull`, curseur composite) et **application réelle** dans SQLite/Room (`ApplyRemoteChange` / `applyRemoteChange`) pour Employés, Véhicules, Équipements, Contrats, Documents, Tâches, Rendez-vous, Stock, Factures ;
  3. documents : téléversement Storage + `register_document`, téléchargement des pièces manquantes avec vérification SHA-256.
- Une modification locale non résolue (outbox `EN_ATTENTE`, `ÉCHEC`, `CONFLIT`) n'est jamais écrasée par le pull.
- Déclenchement : après connexion, retour du réseau (Windows `NetworkAvailabilityChanged`), toutes les 2 minutes, et bouton « Synchroniser maintenant ».
- Messages utilisateur simples : `Synchronisation en cours…`, `Synchronisation terminée…`, `Connexion perdue. Mode hors ligne actif…`, `MODE HORS LIGNE`, `SYNCHRONISÉ`.
- Les écrans de configuration manuelle (URL, port, ID société, e-mail/mot de passe serveur) ont été retirés de `MainWindow.xaml` (Windows) et `SettingsSyncScreen.kt` (Android). Le code serveur Node.js et `SyncClientService.cs` / `loginToRemoteServer` sont conservés pour compatibilité mais ne sont plus exposés à l'utilisateur.

## 3. État du projet hébergé

Commande : `node supabase/tools/deploy.mjs --verify`

Le dépôt conserve un relevé historique du dernier contrôle hébergé, mais ce contrôle n’a pas été rejoué dans la présente session :

```
OK   Auth /health — HTTP 200
OK   Auth /settings — email=true, mailer_autoconfirm=false, disable_signup=false
FAIL Table profiles … schema_migrations — absentes lors du contrôle historique
FAIL RPC get_my_workspaces … sync_pull — absentes lors du contrôle historique
```

**Conclusion actuelle : l’état hébergé reste à vérifier.** Les migrations ont été validées localement dans PGlite, mais aucune migration hébergée ni synchronisation réelle entre appareils n’a été exécutée dans cette session. Ne pas présenter PGlite comme une preuve de déploiement cloud.

## 4. Action administrateur requise pour activer le cloud

1. Récupérer la chaîne de connexion PostgreSQL du projet (Supabase Dashboard → projet → Connect / Database Settings → Connection string, avec le mot de passe base de données).
2. L'enregistrer comme **secret de projet** `SUPABASE_DB_URL` (ne jamais la mettre dans un fichier, un commit ou le chat). La valeur n'est jamais affichée par l'outil.
3. Exécuter :

   ```bash
   npm --prefix supabase/tools install
   npm --prefix supabase/tools run deploy     # applique les 5 migrations dans l'ordre, en transactions, historique schema_migrations
   npm --prefix supabase/tools run verify     # doit afficher 13/13 tables (12 tables public + schema_migrations) et 8/8 RPC clients (28 fonctions au total)
   ```

4. Inscription : la confirmation e-mail est actuellement **activée** (`mailer_autoconfirm=false`). Pour la période d'essai, soit désactiver « Confirm email » (Authentication → Sign In / Providers → Email), soit configurer un SMTP. Sans cela, toute nouvelle inscription cloud est bloquée jusqu'à confirmation.
5. Optionnel : `set_device_approval` / exigence d'approbation des appareils (`update_company_settings … p_require_device_approval=true`) ; par défaut les appareils sont approuvés automatiquement.

## 5. Tests automatisés disponibles

- `cd supabase/tests && npm test` — **20/20 tests PGlite réussis** : schéma, RLS, rôles, Storage, appairage, push/pull, tombstones, idempotence des migrations, et **scénario 2 appareils simulé** (`two-device-scenario.test.mjs`) couvrant : création Windows → réception Android, modification Android → Windows, hors ligne des deux côtés → reconvergence sans doublon ni perte, idempotence, tombstones, conflit de version, isolation entre entreprises, révocation d'appareil, pagination par curseur sans perte.
- `node --test server/tests/api.test.mjs` — serveur Node.js (5 tests).
- `dotnet build windows/CompanyGuard.sln -c Release -p:EnableWindowsTargeting=true` — compilation Windows (0 erreur).
- `node supabase/tools/deploy.mjs --verify` — vérification en lecture seule du projet hébergé.

## 6. Limites connues et travail restant

- **Vérification/migration hébergée bloquée** (aucun secret `SUPABASE_DB_URL` disponible dans cette session) → pas de test réel cloud.
- **Non testé sur appareil réel** : aucune interface Windows n'a été ouverte (build Linux sans runtime WPF), aucune compilation Android n'a été possible (pas de JDK/Android SDK ici). Le code Kotlin/Compose a été relu statiquement uniquement.
- **Installateur Windows et APK** non générés dans cet environnement (nécessite Windows/Inno Setup et JDK + Android SDK ; les workflows `.github/workflows/build-windows.yml` et `android-ci.yml` existent).
- **Invitations** : les RPC `create_invitation` / `redeem_invitation` sont prêtes et testées côté serveur, mais aucun écran Windows/Android ne permet encore de générer ou saisir un code d'invitation. Un membre invité qui se connecte avec le même e-mail rejoint l'espace cloud existant.
- **Chiffrement SQLite local (SQLCipher)** non implémenté ; seules les sauvegardes portables et les jetons cloud sont chiffrés.
- **Documents** : le téléversement/téléchargement binaires est implémenté côté code client mais n'a pas été exécuté contre le projet hébergé.
- Résolution de conflit : le client garde la version locale et enregistre le conflit ; « Garder serveur » ne force pas encore un re-téléchargement immédiat de l'enregistrement.
