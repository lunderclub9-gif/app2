# COMPANY GUARD V2 — État du projet & Architecture

## Portée de cette livraison (environnement Android)
Cet environnement de compilation produit **l'application Android native complète (Kotlin + Jetpack Compose + Room)** ainsi que les **plans SQL/RLS pour le futur serveur Supabase auto-hébergé**.
L'application Windows desktop (.NET/WPF) et son installateur ne peuvent pas être compilés ni testés dans ce conteneur Linux Android ; ils restent à développer sur un poste Windows 11.

## Modules Android implémentés
- **Design Bleu Gardien** : thème sombre par défaut + thème clair optionnel, polices locales (`Plus Jakarta Sans`, `Inter`, `JetBrains Mono`), icône adaptative personnalisée.
- **Authentification locale sécurisée** : hachage `PBKDF2WithHmacSHA256` salé (100 000 itérations), session chiffrée via Android Keystore (`AES/GCM/NoPadding`), séparation claire entre espace local et futur compte central.
- **Base Room hors ligne (WAL)** : UUID stables, `version`, `isDeleted` (tombstones), file `sync_outbox` idempotente, `sync_conflicts`, `audit_logs`, `backup_records`.
- **Modules métiers** : Tableau de bord (graphiques Canvas), Employés, Flotte & Équipements, Contrats & Documents (import SAF zéro-permission + contrôle octets magiques + SHA-256), Tâches & Agenda (détection conflits horaires), Stock & Inventaire (mouvements atomiques), Facturation (`BigDecimal` HT/TVA/TTC, devise `DZD` par défaut, export PDF), Recherche globale, Rappels & Notifications locales, Corbeille réversible, Paramètres & Sync (test HTTPS `/auth/v1/health`, jeton QR à usage unique 5 min, sauvegardes chiffrées vérifiées SHA-256, export CSV).

## Accès distant mondial (configuration ultérieure)
Option recommandée : **Supabase auto-hébergé** derrière un reverse proxy **HTTPS/TLS (Caddy ou Nginx)** ou réseau privé **WireGuard**. Ne jamais exposer PostgreSQL directement sur Internet ni embarquer `service_role` dans l'APK.

## Non testé / à configurer manuellement
- Déploiement manuel de Supabase / PostgreSQL / Caddy / WireGuard.
- Synchronisation distante réelle entre appareils depuis deux réseaux distincts.
- Scan caméra QR en direct côté Windows (la génération de jeton unique 5 min côté Android est opérationnelle).
- Compilation et installateur Windows 11 (.NET WPF).
