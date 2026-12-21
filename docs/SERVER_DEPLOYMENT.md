# COMPANY GUARD V2 — Guide de déploiement du serveur privé et de Supabase auto-hébergé

Ce guide concerne **exclusivement** l'administrateur système chargé de déployer l'infrastructure serveur centrale (séparée des postes Windows et téléphones Android).

> **Principe d'indépendance stricte** : le serveur n'est **jamais** inclus dans l'installateur Windows ni dans l'APK Android. Vous le déployez sur votre propre VPS, serveur dédié ou mini-PC Linux d'entreprise, puis vous saisissez manuellement son URL HTTPS dans les applications clientes (voir [`docs/CLIENT_INSTALLATION.md`](CLIENT_INSTALLATION.md)).

---

## 1. Choix de l'architecture serveur

Le dépôt fournit deux options indépendantes et complémentaires :

| Option | Répertoire | Adapté à | Empreinte |
|---|---|---|---|
| **API légère Node.js 22 + SQLite WAL** | `server/` | Mini-PC (ex. Intel N100 / 4 Go RAM), PME, déploiement simple zéro dépendance | Très faible |
| **Supabase auto-hébergé (PostgreSQL + Auth + RLS)** | `supabase/` | Infrastructure multi-services, PostgreSQL dédié, montée en charge | Moyenne |

**Règle de sécurité absolue** : n'exposez **jamais** PostgreSQL (port `5432`) ni la clé Supabase `service_role` aux applications clientes ou sur Internet.

---

## 2. Option A — Déployer l'API légère Node.js 22 (`server/`)

### Prérequis serveur
- Linux (Ubuntu 24.04 LTS recommandé) avec **Node.js 22+** (ou Docker).
- Un nom de domaine pointant vers le serveur (ex. `api.votre-domaine.tld`) ou un réseau VPN/WireGuard privé.
- Un reverse proxy HTTPS (Caddy, Nginx ou Traefik) avec certificat TLS valide.

### Variables d'environnement (`server/.env`)
Copiez `server/.env.example` vers `server/.env` (ne committez **jamais** `.env`) et renseignez :
- `PORT` : port d'écoute interne (ex. `3000`).
- `HOST` : `127.0.0.1` derrière un reverse proxy local (évitez d'exposer le port HTTP brut).
- `DB_PATH` : chemin persistant du fichier SQLite WAL (ex. `/var/lib/company-guard/company-guard.db`).
- `UPLOAD_DIR` : répertoire persistant des pièces jointes chiffrées/validées.
- `JWT_SECRET` : secret aléatoire fort (`openssl rand -base64 48`).
- `ALLOWED_ORIGINS` : origines autorisées séparées par des virgules.

### Démarrage
En natif avec Node.js 22 :
```bash
node --test server/tests/api.test.mjs   # Vérification préalable
node server/src/index.mjs               # Exécution (supervisée par systemd)
```
Ou via Docker (`server/Dockerfile`) en montant des volumes persistants pour `DB_PATH` et `UPLOAD_DIR`.

### Vérification de santé
```bash
curl -fsS https://api.votre-domaine.tld/api/health
curl -fsS https://api.votre-domaine.tld/api/ready
```

### Initialisation unique du compte propriétaire
Créez **une seule fois** le compte propriétaire (refusé en `409 Conflict` une fois initialisé) :
```bash
curl -X POST https://api.votre-domaine.tld/api/auth/setup-owner \
  -H "Content-Type: application/json" \
  -d '{
    "companyName": "Nom de votre société",
    "ownerName": "Nom du propriétaire",
    "email": "admin@votre-domaine.tld",
    "password": "MotDePasseRobuste8+Caracteres",
    "deviceName": "Serveur-Init",
    "platform": "SERVER"
  }'
```
Notez l'identifiant `companyId` retourné si vous souhaitez le communiquer aux clients comme **ID société / espace**.

---

## 3. Option B — Déployer Supabase auto-hébergé (`supabase/`)

### Prérequis serveur
- Linux avec **Docker** et **Docker Compose**.
- Accès SSH sécurisé par clé, pare-feu (`ufw`) autorisant uniquement `22` (ou VPN), `80` et `443`.

### Configuration
1. Copiez `supabase/.env.example` vers `supabase/.env` et remplacez **tous** les secrets (`POSTGRES_PASSWORD`, `JWT_SECRET`, `ANON_KEY`, `SERVICE_ROLE_KEY`, etc.).
2. Configurez votre domaine dans `supabase/Caddyfile` pour l'activation automatique du TLS/HTTPS.
3. (Recommandé pour un serveur privé interne) Configurez WireGuard à partir de `supabase/wireguard.conf.example`.
4. Lancez la pile :
   ```bash
   docker compose -f supabase/docker-compose.yml up -d
   ```
5. Appliquez les migrations SQL dans l'ordre (`supabase/migrations/001_*.sql`, `002_*.sql`, `003_*.sql`) afin de créer le schéma et les politiques **RLS** (Row-Level Security) par `company_id`.
6. Vérifiez la santé :
   ```bash
   curl -fsS https://api.votre-domaine.tld/auth/v1/health
   ```

> **Important** : ce conteneur de build ne contient pas Docker ni `psql`. Les étapes `docker compose` et migrations PostgreSQL doivent être exécutées sur votre serveur hôte cible.

---

## 4. Durcissement sécurité recommandé

- **HTTPS obligatoire** : forcez TLS 1.2+ via Caddy/Nginx ; ne publiez jamais HTTP en clair sur Internet.
- **Pare-feu minimal** : fermez `5432` (PostgreSQL), `3000` (API interne) et tout port d'administration vers l'extérieur.
- **Mots de passe & rotation** : minimum 8 caractères (recommandé 14+ pour les administrateurs) et rotation périodique des secrets si soupçon de compromission.
- **Révocation d'appareils** : utilisez `POST /api/devices/:id/revoke` immédiatement en cas de perte ou vol d'un téléphone/PC.
- **Appairage QR** : les jetons générés par `POST /api/pairing/create` expirent en **5 minutes** et sont à **usage unique**.

---

## 5. Sauvegardes et restauration côté serveur

Pour l'option Supabase :
- `supabase/scripts/backup.sh` — crée une sauvegarde chiffrée (syntaxe validée via `bash -n`).
- `supabase/scripts/restore.sh` — restaure une sauvegarde chiffrée.

Pour l'option API Node.js 22 :
- Planifiez une copie atomique régulière du fichier SQLite (`sqlite3 ... ".backup ..."`) et du répertoire `UPLOAD_DIR`, puis chiffrez l'archive hors site.

**Testez périodiquement une restauration complète** sur un environnement de préproduction isolé.

---

## 6. Informations à transmettre aux utilisateurs des clients

Une fois le serveur opérationnel, transmettez **uniquement** :
1. L'**URL HTTPS** publique ou VPN (ex. `https://api.votre-domaine.tld`).
2. Le **port** si non standard.
3. L'**ID société / espace** (optionnel).
4. L'**e-mail** et le **mot de passe** individuel de l'utilisateur.

Ne transmettez **jamais** `SERVICE_ROLE_KEY`, `JWT_SECRET`, `POSTGRES_PASSWORD` ni aucun fichier `.env`.

---

## 7. Mises à jour indépendantes du serveur

- Les mises à jour de `server/` ou `supabase/` se font indépendamment des clients Windows/Android.
- Effectuez systématiquement une sauvegarde chiffrée avant toute mise à jour ou migration SQL.
- Tant que le contrat d'API (`/api/health`, `/api/auth/login`, `/api/sync/push`, `/api/sync/pull`) reste compatible, les clients se reconnectent sans réinstallation ni perte de données locales.
