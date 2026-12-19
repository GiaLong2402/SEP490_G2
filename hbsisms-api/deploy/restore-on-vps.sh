#!/usr/bin/env bash
# Chạy trên VPS sau khi Postgres Docker đã up và đã có file hbsisms.dump cùng thư mục.
#   chmod +x restore-on-vps.sh
#   ./restore-on-vps.sh
set -euo pipefail

DUMP="${1:-./hbsisms.dump}"
USER_NAME="${POSTGRES_USER:-hbsisms}"
DB_NAME="${POSTGRES_DB:-hbsisms}"

if [[ ! -f "$DUMP" ]]; then
  echo "Missing dump: $DUMP" >&2
  exit 1
fi

if ! docker ps --format '{{.Names}}' | grep -qx hbsisms-postgres; then
  echo "Container hbsisms-postgres is not running. Start docker compose first." >&2
  exit 1
fi

echo "Copy dump into container..."
docker cp "$DUMP" hbsisms-postgres:/tmp/hbsisms.dump

echo "Restoring into $DB_NAME (may show harmless already-exists notices)..."
docker exec -e PGPASSWORD="${POSTGRES_PASSWORD:?set POSTGRES_PASSWORD}" \
  hbsisms-postgres \
  pg_restore -U "$USER_NAME" -d "$DB_NAME" --no-owner --no-acl --clean --if-exists /tmp/hbsisms.dump \
  || true

docker exec hbsisms-postgres rm -f /tmp/hbsisms.dump
echo "Done. Point API DB_URL to jdbc:postgresql://127.0.0.1:5432/${DB_NAME} and restart hbsisms-api."
