#!/usr/bin/env bash
set -euo pipefail

# Sauvegarde chiffrée PostgreSQL + volume API COMPANY GUARD
# Usage : BACKUP_PASSPHRASE="..." ./supabase/scripts/backup.sh [dossier_sortie]

OUT_DIR="${1:-./backups}"
TS="$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "$OUT_DIR"

if [[ -z "${BACKUP_PASSPHRASE:-}" ]]; then
  echo "ERREUR: définissez BACKUP_PASSPHRASE avant d'exécuter backup.sh" >&2
  exit 1
fi

RAW_DUMP="$OUT_DIR/cg_pg_${TS}.sql.gz"
ENC_DUMP="${RAW_DUMP}.enc"

echo "[1/3] Export PostgreSQL..."
docker compose -f supabase/docker-compose.yml exec -T db pg_dump -U postgres postgres | gzip -9 > "$RAW_DUMP"

echo "[2/3] Chiffrement AES-256-CBC (PBKDF2 210000 itér.)..."
openssl enc -aes-256-cbc -salt -pbkdf2 -iter 210000 \
  -in "$RAW_DUMP" -out "$ENC_DUMP" -pass env:BACKUP_PASSPHRASE
rm -f "$RAW_DUMP"

echo "[3/3] Calcul empreinte SHA-256..."
sha256sum "$ENC_DUMP" > "${ENC_DUMP}.sha256"
echo "Sauvegarde terminée : $ENC_DUMP"
