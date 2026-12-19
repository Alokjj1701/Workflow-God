#!/usr/bin/env bash
# Loads the 500 made-up people in test-data/test-users.csv into a running server, marked as test users.
#   ADMIN_PASSWORD=... scripts/load-test-users.sh                 (server at http://localhost:8080, admin id "admin")
#   WG_URL=https://wg.example.com ADMIN_USER=ops ADMIN_PASSWORD=... scripts/load-test-users.sh
# Every test user signs in with TEST_PASSWORD (default Test-User-2027). Running it twice is safe:
# people already there are updated, not duplicated. Remove them all with "Delete test users" on the Users screen.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
URL="${WG_URL:-http://localhost:8080}"
ADMIN_USER="${ADMIN_USER:-admin}"
TEST_PASSWORD="${TEST_PASSWORD:-Test-User-2027}"
if [ -z "${ADMIN_PASSWORD:-}" ]; then
  read -r -s -p "Password for $ADMIN_USER: " ADMIN_PASSWORD; echo
fi
LOGIN=$(python3 -c 'import json,sys; print(json.dumps({"login": sys.argv[1], "password": sys.argv[2]}))' "$ADMIN_USER" "$ADMIN_PASSWORD")
TOKEN=$(curl -fsS -X POST "$URL/api/auth/login" -H 'Content-Type: application/json' -d "$LOGIN" \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])')
curl -fsS -X POST "$URL/api/admin/users/import" -H "Authorization: Bearer $TOKEN" \
  -F "file=@$ROOT/test-data/test-users.csv" -F "defaultPassword=$TEST_PASSWORD" -F "test=true" \
  | python3 -c 'import json,sys; r=json.load(sys.stdin); print("Created %(created)d, updated %(updated)d, unchanged %(unchanged)d." % r); [print("  " + p) for p in r["problems"]]'
