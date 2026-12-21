# COMPANY GUARD V2 — Référentiel Sécurité & Durcissement

- **Hachage mots de passe** : PBKDF2-HMAC-SHA256, 210 000 itérations, sel aléatoire 16 octets, comparaison à temps constant (`timingSafeEqual`). Longueur minimale : **8 caractères**.
- **Sauvegardes portables (V3)** : `COMPANY_GUARD_ENC_V3` — PBKDF2-HMAC-SHA256 (210 000 itér.) + AES-256-GCM + AAD (`COMPANY_GUARD_ENC_V3|companyId|createdAt`), totalement indépendant du Keystore matériel Android. Vérification SHA-256 distincte de la confidentialité/authenticité AES-GCM.
- **Protection fichiers & pièces jointes** : vérification des octets magiques (PDF, PNG, JPEG, DOCX, XLSX, TXT, CSV), rejet HTML/SVG/exécutables, limite 15 Mo, empreinte SHA-256, sanitisation des identifiants et confinement canonique contre la traversée de répertoire.
- **Export CSV** : échappement RFC 4180 et neutralisation des préfixes de formule (`=`, `+`, `-`, `@`, `\t`, `\r`).
- **Appairage QR** : jeton aléatoire 24 octets, stocké haché SHA-256 côté serveur, expiration stricte 5 min, consommation transactionnelle atomique à usage unique, révocation immédiate des appareils et sessions.
- **Isolation & RBAC** : vérification `company_id` et du rôle (`PROPRIÉTAIRE`, `ADMIN`, `GESTIONNAIRE`, `LECTEUR`) sur chaque route API protégée ; recalcul serveur des totaux de facture.
- **Sessions** : JWT HS256 à courte durée (1 h) + refresh token rotatif (30 j) stocké haché ; verrouillage automatique après 10 min d'inactivité côté Windows.
- **Secrets** : aucune clé privée, aucun keystore `.jks` et aucun fichier `.env` réel dans Git.
