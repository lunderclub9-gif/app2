# COMPANY GUARD V2 — Architecture du serveur local

## Décision V1
Le serveur local utilise **ASP.NET Core / .NET 10 LTS + SQLite**. Aucun Docker, Supabase, abonnement, service cloud ou serveur PostgreSQL n'est requis pour le fonctionnement local.

Le PC Windows héberge le serveur et le fichier SQLite. Android conserve sa base Room locale et communiquera avec le serveur par une API versionnée. Le serveur écoute sur 127.0.0.1 par défaut : l'accès LAN ne sera activé qu'après configuration explicite du pare-feu et du réseau.

## Données et stockage
- Base : `server/data/company-guard.db` (créée au premier démarrage, non versionnée).
- Pièces jointes : `server/data/attachments/` (à relier à l'API documents dans une phase ultérieure).
- SQLite WAL, clés étrangères activées, synchronisation FULL.
- Schéma initial versionné dans `schema_migrations`.
- Aucun enregistrement métier d'exemple n'est inséré.

## API initiale
- `GET /health/live` : processus vivant.
- `GET /health/ready` : vérifie l'accès réel à SQLite.
- `GET /api/v1/setup/status` : indique si un propriétaire existe.
- `POST /api/v1/setup/owner` : création unique du propriétaire (mot de passe 12 caractères minimum, PBKDF2-HMAC-SHA256 600 000 itérations).
- `POST /api/v1/auth/login` : vérification du mot de passe et création d'un jeton opaque aléatoire, dont le SHA-256 seul est stocké côté serveur.

## Limites de cette première tranche
Cette tranche initialise le serveur et sa base, mais **n'est pas encore une version de production ni un backend complet**. Les API authentifiées, renouvellement/révocation des sessions, limitation de tentatives, gestion des rôles côté serveur, CRUD métiers, upload/download sécurisé, pairing, synchronisation idempotente et résolution des conflits restent مراحل تنفيذ واختبار لاحقة. Ne pas ouvrir le port sur الإنترنت ni activer LAN avant leur achèvement.

## Lancement développeur
Depuis le dossier `server` :
```powershell
dotnet restore
dotnet run
```
Le port local par défaut est `5080`. Vérifier :
```powershell
Invoke-RestMethod http://127.0.0.1:5080/health/ready
Invoke-RestMethod http://127.0.0.1:5080/api/v1/setup/status
```

## Sécurité de déploiement
Ne jamais publier la base SQLite, les fichiers d'attachement, les mots de passe, les jetons ou les sauvegardes dans Git. Le serveur reste lié à localhost par défaut. Toute activation LAN doit ajouter TLS, authentification obligatoire sur toutes les routes privées, pare-feu limité au réseau de confiance, révocation des appareils et tests d'autorisation avant exposition.
