# Supabase — Phase 1 (schéma PostgreSQL, RLS, Storage, synchronisation)

Ce dossier contient la nouvelle base PostgreSQL de COMPANY GUARD, prévue pour un projet
Supabase d'essai (plan Free). Le serveur Node.js et les bases SQLite locales ne sont pas modifiés.

## Contenu

| Chemin | Rôle |
|---|---|
| `migrations/20261221000100_core_schema.sql` | Tables, contraintes, index, trigger de version |
| `migrations/20261221000200_rbac_helpers.sql` | Fonctions RBAC et calcul exact des factures |
| `migrations/20261221000300_rls_policies.sql` | Row Level Security sur toutes les tables |
| `migrations/20261221000400_storage_policies.sql` | Bucket privé `company-documents` + politiques Storage |
| `migrations/20261221000500_rpc_functions.sql` | RPC : entreprises, invitations, rôles, appareils, QR, documents, `sync_push`, `sync_pull` |
| `tests/` | Tests PostgreSQL réels (PGlite / WASM), isolation de deux entreprises, RBAC, Storage, synchronisation |
| `config.toml` | Configuration Supabase CLI (local / liaison projet d'essai) |

## Lancer les tests (sans Docker)

```bash
cd supabase/tests
npm ci        # première fois (installe @electric-sql/pglite, un PostgreSQL 16 en WASM)
npm test      # 17 tests : migrations, RLS, RBAC, Storage, synchronisation
```

## Appliquer sur un projet Supabase Free d'essai

Voir le guide complet : [`docs/SUPABASE_PHASE1.md`](../docs/SUPABASE_PHASE1.md).

```bash
supabase login
supabase link --project-ref <VOTRE_PROJECT_REF>
supabase db push
```

Ne jamais committer `.env`, `supabase/.env` ni de clé `service_role`.
