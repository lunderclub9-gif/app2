#!/usr/bin/env bash
set -euo pipefail

# Restauration chiffrée PostgreSQL COMPANY GUARD
# Usage : BACKUP_PASSPHRASE="..." ./supabase/scripts/restore.sh chemin/archive.sql.gz.enc

ENC_DUMP="${1:-}"
if [[ -z "$ENC_DUMP" || ! -f "$ENC_DUMP" ]]; then
  echo "Usage: BACKUP_PASSPHRASE='...' $0 <archive.sql.gz.enc>" >&2
  exit 1
fi

if [[ -z "${BACKUP_PASSPHRASE:-}" ]]; then
  echo "ERREUR: définissez BACKUP_PASSPHRASE avant d'exécuter restore.sh" >&2
  exit 1
fi

if [[ -f "${ENC_DUMP}.sha256" ]]; then
  echo "[1/3] Vérification intégrité SHA-256..."
  sha256sum -c "${ENC_DUMP}.sha256"
fi

TMP_SQL="$(mktemp /tmp/cg_restore_XXXXXX.sql.gz)"
trap 'rm -f "$TMP_SQL"' EXIT

echo "[2/3] Déchiffrement..."
openssl enc -d -aes-256-cbc -pbkdf2 -iter 210000 \
  -in "$ENC_DUMP" -out "$TMP_SQL" -pass env:BACKUP_PASSPHRASE

echo "[3/3] Restauration PostgreSQL..."
gunzip -c "$TMP_SQL" | docker compose -f supabase/docker-compose.yml exec -T db psql -U postgres postgres
echo "Restauration terminée."
