# COMPANY GUARD V2 — Guide d'installation des applications clientes (Windows 11 & Android)

Ce guide couvre **uniquement** l'installation, l'utilisation hors ligne et la connexion manuelle des applications clientes (**Windows 11** et **Android**).

> **Principe d'indépendance stricte** : les applications clientes n'installent, ne démarrent et n'embarquent **aucun serveur**, **aucun Docker**, **aucun PostgreSQL** et **aucune instance Supabase**. Elles fonctionnent intégralement hors ligne dès la première ouverture.
>
> Pour déployer votre serveur privé séparé, consultez [`docs/SERVER_DEPLOYMENT.md`](SERVER_DEPLOYMENT.md).

---

## 1. Installation sur Windows 11

### Prérequis
- Windows 11 (64 bits) ou Windows 10 récent (64 bits).
- Aucun serveur local, Docker ou base de données externe requis.
- Environ 200 Mo d'espace disque libre (+ espace pour vos documents locaux).

### Étapes
1. Récupérez l'installateur `CompanyGuard-Setup-1.0.0.exe` (produit par le workflow GitHub Actions `build-windows.yml` ou compilé sur une machine de build Windows).
2. Lancez l'installateur et suivez l'assistant. Il déploie uniquement `CompanyGuard.exe` et ses dépendances applicatives clientes.
3. Ouvrez **COMPANY GUARD V2**.
4. Au premier lancement, créez votre espace local **administrateur / propriétaire** (mot de passe de **8 caractères minimum**). La base SQLite locale est initialisée **100 % vierge** (aucune donnée de démonstration).

### Emplacement des données locales Windows
- Base SQLite locale : `%LOCALAPPDATA%\CompanyGuard\data\` (mode WAL, `Pooling=false`).
- Pièces jointes et sauvegardes exportées : dossiers gérés dans `%LOCALAPPDATA%\CompanyGuard\`.
- Verrouillage automatique de session : **10 minutes d'inactivité**.

---

## 2. Installation sur Android

### Prérequis
- Téléphone ou tablette Android compatible (API conforme au `minSdk` du projet).
- Aucun serveur requis pour utiliser l'application.

### Étapes
1. Transférez ou téléchargez l'APK signé (`company-guard-release.apk`).
   - En production Google Play / entreprise, utilisez impérativement un APK signé avec votre **keystore permanent**.
2. Vérifiez si nécessaire l'empreinte SHA-256 de l'APK avant installation (`sha256sum company-guard-release.apk`).
3. Autorisez l'installation depuis la source choisie si Android le demande, puis installez l'application.
4. Au premier lancement, créez votre compte local **propriétaire** (mot de passe de **8 caractères minimum**). La base Room SQLite locale démarre **vierge** et reste persistante après redémarrage hors ligne.

---

## 3. Utilisation hors ligne d'abord

Dès l'installation (sans aucune configuration serveur), les deux applications permettent :
- Gestion complète : employés, véhicules, équipements, contrats, documents (pièces jointes locales avec SHA-256), tâches, rendez-vous, stocks, factures (`DZD`, HT/Remise/TVA/TTC exacts), recherche globale, rappels et corbeille.
- Création, modification et suppression hors ligne : toutes les écritures sont persistées localement et inscrites dans la file `sync_outbox`.
- Sauvegarde et restauration portables chiffrées (`COMPANY_GUARD_ENC_V3`, PBKDF2 210 000 itérations + AES-256-GCM + mot de passe utilisateur), transférables d'un appareil à l'autre ou après réinstallation.
- **Aucune dépendance** au réseau pour démarrer ou travailler au quotidien.

---

## 4. Connexion manuelle à votre serveur privé (optionnelle)

Lorsque votre administrateur a déployé votre serveur privé (voir `docs/SERVER_DEPLOYMENT.md`), il vous communique :
- L'**URL HTTPS du serveur** (ex. `https://api.votre-domaine.tld` — aucune URL codée en dur dans l'app).
- Le **port** (optionnel, si non standard ; ex. `8443` ou `3000` sur LAN de confiance).
- L'**ID société / espace** (optionnel, vérifié côté serveur).
- Votre **adresse e-mail** et **mot de passe** de compte serveur.

### Procédure (identique sur Windows et Android)
1. Ouvrez **Paramètres → Connexion serveur** (onglet *Synchronisation & Paramètres*).
2. Saisissez :
   - **URL du serveur** (HTTPS exigé hors réseau local `localhost`/`10.*`/`192.168.*`).
   - **Port** (laisser vide si `443`/`80` standard ou déjà présent dans l'URL).
   - **ID société / espace** (si requis par votre organisation).
3. Cliquez sur **Tester** : l'application interroge `/api/health` (avec repli sur `/auth/v1/health`) et affiche le résultat sans modifier vos données.
4. Saisissez votre **e-mail** et votre **mot de passe** serveur (aucun collage manuel de jeton Bearer requis), puis cliquez sur **Connecter**.
   - L'authentification passe par `POST /api/auth/login`.
   - Le jeton d'accès reste strictement en mémoire durant la session (jamais de clé `service_role` sur le client).
5. Une fois le statut passé à **CONNECTÉ**, cliquez sur **Synchroniser maintenant** pour envoyer la file `sync_outbox` et récupérer les changements distants.
6. Pour revenir au mode hors ligne, cliquez sur **Déconnecter**.
   - **Sécurité des données** : la déconnexion ferme uniquement la session serveur ; **toutes vos données locales et les opérations en attente dans `sync_outbox` sont intégralement conservées**.

---

## 5. Mises à jour des applications clientes

- Mettre à jour l'application Windows (`CompanyGuard-Setup-*.exe`) ou l'APK Android met **uniquement** à jour le client.
- Les mises à jour clientes n'écrasent **jamais** le serveur ni la base de données centrale.
- Par précaution avant toute mise à jour majeure, exportez une sauvegarde locale chiffrée `.cgbak`.

---

## 6. Dépannage rapide

| Symptôme | Cause probable | Action |
|---|---|---|
| `URL refusée` / erreur HTTPS | URL en `http://` sur un domaine public | Utilisez `https://` (le `http://` est réservé au réseau local privé de confiance). |
| `Port invalide` | Valeur hors plage `1..65535` ou non numérique | Laissez vide ou saisissez un port entier entre `1` et `65535`. |
| Échec du bouton **Tester** | Serveur arrêté, pare-feu ou mauvais DNS/certificat | Vérifiez l'URL auprès de l'administrateur serveur et l'accès réseau. |
| `Identifiants refusés` (401) | E-mail ou mot de passe serveur erroné | Vérifiez le compte créé côté serveur (distinct du mot de passe local si différent). |
| Conflit de synchronisation | Enregistrement modifié sur deux appareils | Ouvrez la section **Conflits** et choisissez la version à conserver. |
